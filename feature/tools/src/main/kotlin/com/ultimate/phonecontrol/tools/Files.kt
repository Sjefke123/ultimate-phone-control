package com.ultimate.phonecontrol.tools

import com.ultimate.phonecontrol.core.R.string as S
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun android.content.Context.view(f: File, share: Boolean = false) {
    val ok = runCatching {
        val u = FileProvider.getUriForFile(this, "$packageName.files", f)
        val m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        if (share) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(m).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr(S.share)))
        else startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, m).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.isSuccess
    if (!ok) toast(tr(S.no_app_found_for_this_file))
}

/** Free file name in a folder, so copying never overwrites anything. */
internal fun freeName(dir: File, name: String): File {
    var f = File(dir, name); var i = 1
    while (f.exists()) f = File(dir, "${name.substringBeforeLast('.', name)} (${i++})" + if ('.' in name) ".${name.substringAfterLast('.')}" else "")
    return f
}

@Composable
fun FilesScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = Core.actions
    val root = remember { Environment.getExternalStorageDirectory() }
    var path by remember { mutableStateOf(root.path) }
    var n by remember { mutableIntStateOf(0) }
    var clip by remember { mutableStateOf<Pair<File, Boolean>?>(null) }
    var menu by remember { mutableStateOf<File?>(null) }
    var del by remember { mutableStateOf<File?>(null) }
    var name by remember { mutableStateOf<Pair<File?, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val dir = File(path)
    val list by produceState<List<File>?>(null, path, n, tick) { value = withContext(Dispatchers.IO) { dir.listFiles()?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }) } }
    BackHandler(path != root.path) { path = dir.parent!! }
    fun work(msg: String, f: () -> Boolean) { busy = true; scope.launch { val ok = withContext(Dispatchers.IO) { runCatching(f).getOrDefault(false) }; busy = false; n++; if (!ok) c.toast(tr(S.failed_3, msg)) } }
    del?.let { f -> Confirm(tr(S.delete_2, f.name), if (f.isDirectory) tr(S.the_folder_and_everything_in_it) else tr(S.this_cannot_be_undone), tr(S.delete), true, { del = null }) { work(tr(S.delete)) { f.deleteRecursively() } } }
    name?.let { (f, t) -> AlertDialog({ name = null }, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(if (f == null) tr(S.new_folder) else tr(S.rename), color = Neon.text) }, text = { OutlinedTextField(t, { name = f to it }, singleLine = true) },
        confirmButton = { TextButton({ name = null; val to = File(dir, t.trim()); work(tr(S.save)) { !to.exists() && if (f == null) to.mkdir() else f.renameTo(to) } }, enabled = t.isNotBlank() && '/' !in t && t.trim() !in setOf(".", "..")) { Text(tr(S.save)) } }, dismissButton = { TextButton({ name = null }) { Text(tr(S.cancel)) } }) }
    Page(tr(S.files), actions = { IconButton({ name = null to "" }) { Icon(Icons.Rounded.CreateNewFolder, tr(S.new_folder), tint = Neon.text) } }) {
        listOf(Access.ALL_FILES).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item { Body(path.removePrefix(root.path).ifEmpty { tr(S.internal_storage) }) }
        clip?.let { (f, move) -> item { NeonCard(glow = true) { Body(tr(S.to_this_folder, if (move) tr(S.move) else tr(S.copy), f.name)); Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonButton(tr(S.paste), enabled = !busy) {
                clip = null
                // Pasting a folder into itself would never end.
                if ((dir.path + "/").startsWith(f.path + "/")) c.toast(tr(S.that_is_not_possible_in_the)) else work(tr(S.paste)) { val to = freeName(dir, f.name); if (move && f.renameTo(to)) true else f.copyRecursively(to) && (!move || f.deleteRecursively()) }
            }
            GhostButton(tr(S.cancel)) { clip = null } } } } }
        if (busy) item { Loading(tr(S.busy)) }
        if (path != root.path) item { NeonCard(onClick = { path = dir.parent!! }) { RowItem(tr(S.folder_up), icon = Icons.Rounded.ArrowUpward) } }
        if (list == null) item { Body(tr(S.this_folder_is_not_readable)) } else if (list!!.isEmpty()) item { Body(tr(S.this_folder_is_empty)) }
        items(list.orEmpty(), { it.path }) { f ->
            Column {
                RowItem(f.name, if (f.isDirectory) tr(S.folder) else "${f.length().asBytes()} · ${DateFormat.getDateInstance().format(Date(f.lastModified()))}", if (f.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description, if (f.isDirectory) LocalAccent.current.main else LocalAccent.current.second,
                    trailing = { Box { IconButton({ menu = f }) { Icon(Icons.Rounded.MoreVert, tr(S.options_for, f.name), tint = Neon.dim) }
                        DropdownMenu(menu == f, { menu = null }) {
                            @Composable fun m(t: String, a: () -> Unit) = DropdownMenuItem({ Text(t) }, { menu = null; a() })
                            if (!f.isDirectory) m(tr(S.share)) { c.view(f, true) }
                            m(tr(S.copy)) { clip = f to false }; m(tr(S.move)) { clip = f to true }; m(tr(S.rename)) { name = f to f.name }; m(tr(S.delete)) { del = f }
                        } } }) { if (f.isDirectory) path = f.path else c.view(f) }
            }
        }
    }
}

@Composable
fun ScreenshotsScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = Core.actions
    var n by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<Set<File>>(emptySet()) }
    var ask by remember { mutableStateOf(false) }
    val root = remember { Environment.getExternalStorageDirectory() }
    val dirs = remember { listOf("Pictures/Screenshots", "DCIM/Screenshots", tr(S.screenshots)).map { File(root, it) } }
    val shots by produceState<Map<String, List<File>>?>(null, n, tick) {
        value = withContext(Dispatchers.IO) { val f = SimpleDateFormat("yyyy-MM", Locale.ROOT); dirs.flatMap { d -> d.walkTopDown().maxDepth(2).filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp") }.toList() }.sortedByDescending { it.lastModified() }.groupBy { f.format(Date(it.lastModified())) } }
    }
    if (ask) Confirm(tr(S.delete_screenshots, pick.size), tr(S.this_cannot_be_undone), tr(S.delete), true, { ask = false }) { val p = pick; pick = emptySet(); scope.launch { withContext(Dispatchers.IO) { val gone = p.filter { it.delete() }; android.media.MediaScannerConnection.scanFile(c, gone.map { it.path }.toTypedArray(), null, null) }; n++ } }
    Page(tr(S.screenshots)) {
        listOf(Access.ALL_FILES).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        val s = shots
        if (s == null) { item { Loading(tr(S.searching)) }; return@Page }
        if (s.isEmpty()) item { NeonCard { Body(tr(S.no_screenshots_found_in_the_default)) } }
        if (pick.isNotEmpty()) item { NeonButton(tr(S.delete_3, pick.size, pick.sumOf { it.length() }.asBytes()), Modifier.fillMaxWidth()) { ask = true } }
        s.forEach { (m, files) ->
            item {
                NeonCard {
                    Title("$m (${files.size})")
                    GhostButton(tr(S.sort_into_monthly_folders), Modifier.fillMaxWidth().padding(vertical = 8.dp), files.any { it.parentFile!!.name != m }) {
                        scope.launch { withContext(Dispatchers.IO) { val all = files.filter { it.parentFile!!.name != m }.flatMap { f -> val d = File(dirs.first { f.path.startsWith(it.path) }, m).apply { mkdirs() }; val to = freeName(d, f.name); if (f.renameTo(to)) listOf(f.path, to.path) else emptyList() }; android.media.MediaScannerConnection.scanFile(c, all.toTypedArray(), null, null) }; n++ }
                    }
                }
            }
            items(files.chunked(3), { it.first().path }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { f ->
                        val img by produceState<ImageBitmap?>(null, f.path) { value = withContext(Dispatchers.IO) { decodeSampled(f.path, 500) } }
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth().height(170.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(onClickLabel = tr(S.open)) { c.view(f) }) { img?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                Checkbox(f in pick, { pick = if (it) pick + f else pick - f }, Modifier.align(Alignment.TopEnd)) }
                            Text(f.name, color = Neon.dim, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
