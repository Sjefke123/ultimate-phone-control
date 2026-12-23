package com.ultimate.phonecontrol.cleaner

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private data class St(val scanning: Boolean = false, val deleting: Boolean = false, val count: Int = 0, val result: ScanResult? = null,
    val picked: Set<String> = emptySet(), val done: DeleteResult? = null, val error: String? = null)

private object Model {
    val st = MutableStateFlow(St())
    private var job: Job? = null
    fun scan(keepDone: DeleteResult? = null) {
        if (st.value.scanning) return
        st.value = St(scanning = true, done = keepDone)
        job = Core.scope.launch {
            try {
                val r = Cleaner().scan(Core.prefs.get(Prefs.LARGE_MB)) { n -> st.update { it.copy(count = n) } }
                st.value = St(result = r, picked = r.safeItems.map { it.file.path }.toSet(), done = keepDone)
            } catch (e: kotlinx.coroutines.CancellationException) { st.value = St(); throw e }
            catch (e: Exception) { st.value = St(error = e.message ?: "Scan failed") }
        }
    }
    fun stop() { job?.cancel() }
    fun delete(items: List<JunkItem>) {
        if (st.value.deleting) return
        st.update { it.copy(deleting = true) }
        Core.scope.launch {
            try { val d = Cleaner().delete(items); d.save("Cleaner"); st.update { it.copy(deleting = false) }; scan(d) }
            catch (e: Exception) { Errors.log("Cleaner", e); st.update { it.copy(deleting = false, error = e.message ?: "Deleting failed") } }
        }
    }
}

@Composable
fun CleanerScreen() {
    val tick = rememberResumeTick()
    val st by Model.st.collectAsStateWithLifecycle()
    val large by Core.prefs.flow(Prefs.LARGE_MB).collectAsStateWithLifecycle(100)
    val scope = Core.actions
    val c = LocalContext.current
    val a = LocalAccent.current
    val nav = LocalNav.current
    var open by remember { mutableStateOf<Junk?>(null) }
    var ask by remember { mutableStateOf(false) }
    val access = remember(tick) { Access.ALL_FILES.granted() }
    val all = remember(st.result) { st.result?.items?.values?.flatten()?.distinctBy { it.file.path }.orEmpty() }
    val chosen = remember(all, st.picked) { all.filter { it.file.path in st.picked } }
    fun flip(items: List<JunkItem>, on: Boolean) = Model.st.update { s -> val p = items.map { it.file.path }.toSet(); s.copy(picked = if (on) s.picked + p else s.picked - p) }

    if (ask) {
        val safe = st.result?.safeItems?.map { it.file.path }?.toSet().orEmpty()
        val personal = chosen.count { it.file.path !in safe }
        Confirm("Permanently delete ${chosen.size} items?", "This frees ${chosen.sumOf { it.size }.asBytes()} and cannot be undone." +
            if (personal > 0) "\n\n$personal of these may be personal files." else "", "Delete", true, { ask = false }, extra = {
            Spacer(Modifier.height(8.dp))
            chosen.sortedByDescending { it.size }.take(8).forEach { Text("${it.file.name} · ${if (it.dir) "empty folder" else it.size.asBytes()}", color = Neon.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
            if (chosen.size > 8) Body("and ${chosen.size - 8} more, shown in the list behind this window")
        }) { Model.delete(chosen) }
    }
    Page("Cleaner", back = false) {
        listOf(Access.ALL_FILES).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        st.done?.let { d ->
            item { NeonCard(glow = true) { Title("${d.bytes.asBytes()} freed"); Body("${d.deleted} items deleted" + if (d.failed.isEmpty()) "." else ", ${d.failed.size} skipped because they changed or are protected."); GhostButton("See exactly what was deleted", Modifier.fillMaxWidth().padding(top = 8.dp)) { nav("cleanups") } } }
        }
        st.error?.let { item { NeonCard { Body("Scan failed: $it", color = Neon.bad) } } }
        if (st.scanning || st.deleting) item {
            Loading(if (st.deleting) "Deleting" else "${st.count} files checked")
            if (st.scanning) TextButton({ Model.stop() }) { Text("Stop") }
        }
        val r = st.result
        if (r == null && !st.scanning) {
            item {
                NeonCard {
                    Title("Scanning storage")
                    Body("The scan looks for junk, duplicates, large files, old downloads, APKs and empty folders. You review everything before anything is deleted.", Modifier.padding(vertical = 8.dp))
                    NeonButton("Start scan", Modifier.fillMaxWidth(), access, Icons.Rounded.Search) { Model.scan() }
                }
            }
        }
        if (r != null) {
            item {
                val cs = listOf(a.main, a.second, a.third, Neon.warn, Neon.bad, Color(0xFF7FE0D0), Color(0xFF8A9A93))
                val total = r.byType.values.sum().coerceAtLeast(1)
                NeonCard {
                    Title("${r.files} files, ${r.byType.values.sum().asBytes()}")
                    Spacer(Modifier.height(10.dp))
                    StackedBar(r.byType.values.mapIndexed { i, v -> v.toFloat() / total to cs[i % cs.size] })
                    Spacer(Modifier.height(8.dp))
                    r.byType.entries.forEachIndexed { i, (k, v) -> Legend(k.title, v, cs[i % cs.size]) }
                    if (r.denied > 0) Body("${r.denied} folders were not readable.")
                }
            }
            if (r.items.isEmpty()) item { NeonCard { Body("Nothing found to clean up.") } }
            r.items.forEach { (junk, items) ->
                item(key = junk.name) {
                    val n = items.count { it.file.path in st.picked }
                    NeonCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(n == items.size, { flip(items, it) })
                            Column(Modifier.weight(1f).clickable { open = if (open == junk) null else junk }) {
                                Title("${junk.title} (${items.size})")
                                Body("${items.sumOf { it.size }.asBytes()}. ${junk.hint}.")
                            }
                            Icon(if (open == junk) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open == junk) "Collapse" else "Expand", tint = Neon.dim)
                        }
                    }
                }
                if (open == junk) items(items, { junk.name + it.file.path }) { FileRow(it, it.file.path in st.picked) { on -> flip(listOf(it), on) } }
            }
            item {
                NeonButton(if (chosen.isEmpty()) "Nothing selected" else "Delete ${chosen.size} items (${chosen.sumOf { it.size }.asBytes()})", Modifier.fillMaxWidth(), chosen.isNotEmpty() && !st.deleting, Icons.Rounded.Delete) { ask = true }
                Spacer(Modifier.height(8.dp))
                GhostButton("Scan again", Modifier.fillMaxWidth()) { Model.scan() }
            }
        }
        item { Head("Limit for large files") }
        item { Chips(listOf(50, 100, 250, 500, 1000), large, { "$it MB" }) { scope.launch { Core.prefs.set(Prefs.LARGE_MB, it) } } }
        item { Head("Free up more space") }
        item {
            NeonCard {
                RowItem("Caches of all apps", "Android clears them itself; requires Shizuku or root", Icons.Rounded.CleaningServices) {
                    scope.launch { val o = Optimizer.trimCaches(); if (o.status == Status.NEEDS_ACCESS) nav("advanced") else c.toast("${o.label}: ${o.detail}") }
                }
                RowItem("Cleanup reports", "Exactly what was deleted and when", Icons.Rounded.History) { nav("cleanups") }
                RowItem("Largest apps", "View storage per app", Icons.Rounded.Apps) { nav("apps") }
                RowItem("Storage according to Android", "Official storage screen", Icons.Rounded.Storage) { c.openSettings(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }
            }
        }
    }
}

/** Every cleanup with the full list of deleted files. */
@Composable
fun CleanupsScreen() {
    val rows by Core.db.dao().cleanups().collectAsStateWithLifecycle(null)
    var open by remember { mutableStateOf<Long?>(null) }
    var ask by remember { mutableStateOf(false) }
    val f = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    if (ask) Confirm("Clear all reports?", "Only the lists are deleted. This does not bring files back.", "Clear", true, { ask = false }) { Core.actions.launch { Core.db.dao().clearCleanups() } }
    Page("Cleanup reports") {
        val l = rows ?: return@Page
        if (l.isEmpty()) item { NeonCard { Body("No cleanups yet. After a cleanup you see here exactly which files were deleted.") } }
        l.forEach { r ->
            item(key = r.id) {
                NeonCard(onClick = { open = if (open == r.id) null else r.id }) {
                    Title("${r.bytes.asBytes()} freed"); Body("${f.format(Date(r.time))}. ${r.source}")
                    KeyValue("Deleted", "${r.deleted} items"); if (r.failed > 0) KeyValue("Skipped", "${r.failed}, changed or protected")
                }
            }
            if (open == r.id) {
                items(DeleteResult.items(r.json)) { (p, s, d) -> Column(Modifier.padding(horizontal = 12.dp)) { Text(p.substringAfterLast('/'), color = Neon.text); Text("${if (d) "Empty folder" else s.asBytes()} · ${p.substringBeforeLast('/')}", color = Neon.dim, style = MaterialTheme.typography.bodySmall) } }
                items(DeleteResult.failed(r.json)) { p -> Column(Modifier.padding(horizontal = 12.dp)) { Text(p.substringAfterLast('/'), color = Neon.warn); Text("Skipped · ${p.substringBeforeLast('/')}", color = Neon.dim, style = MaterialTheme.typography.bodySmall) } }
                if (r.deleted > DeleteResult.MAX) item { Body("Only the first ${DeleteResult.MAX} items are listed.") }
            }
        }
        if (l.isNotEmpty()) item { GhostButton("Clear all reports", Modifier.fillMaxWidth(), danger = true) { ask = true } }
    }
}

@Composable
private fun FileRow(it: JunkItem, on: Boolean, change: (Boolean) -> Unit) {
    val c = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { change(!on) }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(it.file.name, color = Neon.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(listOf(it.size.asBytes().takeIf { _ -> !it.dir }, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it.modified)), it.file.parent).filterNotNull().joinToString(" · "),
                color = Neon.dim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (it.note.isNotEmpty()) Text(it.note, color = Neon.warn, style = MaterialTheme.typography.bodySmall)
        }
        if (!it.dir) IconButton({ c.openFile(it.file) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open ${it.file.name}", tint = Neon.dim) }
    }
}

private fun android.content.Context.openFile(f: java.io.File) {
    val ok = runCatching {
        val u = FileProvider.getUriForFile(this, "$packageName.files", f)
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        openFirst(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.getOrDefault(false)
    if (!ok) toast("No app found to open this file")
}

@Composable
private fun Legend(name: String, bytes: Long, color: Color) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("●", color = color); Spacer(Modifier.width(8.dp)); Text(name, Modifier.weight(1f), color = Neon.dim); Text(bytes.asBytes(), color = Neon.text)
}
