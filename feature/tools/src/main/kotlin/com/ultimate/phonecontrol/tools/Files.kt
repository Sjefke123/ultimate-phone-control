package com.ultimate.phonecontrol.tools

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
        if (share) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(m).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Delen"))
        else startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, m).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.isSuccess
    if (!ok) toast("Geen app gevonden voor dit bestand")
}

/** Vrije bestandsnaam in een map, zodat kopiëren nooit iets overschrijft. */
internal fun freeName(dir: File, name: String): File {
    var f = File(dir, name); var i = 1
    while (f.exists()) f = File(dir, "${name.substringBeforeLast('.', name)} (${i++})" + if ('.' in name) ".${name.substringAfterLast('.')}" else "")
    return f
}

@Composable
fun FilesScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = rememberCoroutineScope()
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
    fun work(msg: String, f: () -> Boolean) { busy = true; scope.launch { val ok = withContext(Dispatchers.IO) { runCatching(f).getOrDefault(false) }; busy = false; n++; if (!ok) c.toast("$msg is mislukt") } }
    del?.let { f -> Confirm("${f.name} verwijderen?", if (f.isDirectory) "De map en alles erin gaan definitief weg." else "Dit kan niet ongedaan worden gemaakt.", "Verwijderen", true, { del = null }) { work("Verwijderen") { f.deleteRecursively() } } }
    name?.let { (f, t) -> AlertDialog({ name = null }, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(if (f == null) "Nieuwe map" else "Naam wijzigen", color = Neon.text) }, text = { OutlinedTextField(t, { name = f to it }, singleLine = true) },
        confirmButton = { TextButton({ name = null; val to = File(dir, t.trim()); work("Opslaan") { !to.exists() && if (f == null) to.mkdir() else f.renameTo(to) } }, enabled = t.isNotBlank() && '/' !in t && t.trim() !in setOf(".", "..")) { Text("Opslaan") } }, dismissButton = { TextButton({ name = null }) { Text("Annuleren") } }) }
    Page("Bestanden", actions = { IconButton({ name = null to "" }) { Icon(Icons.Rounded.CreateNewFolder, "Nieuwe map", tint = Neon.text) } }) {
        item { AccessCard(Access.ALL_FILES, tick) }
        item { Body(path.removePrefix(root.path).ifEmpty { "Interne opslag" }) }
        clip?.let { (f, move) -> item { NeonCard(glow = true) { Body("${f.name} ${if (move) "verplaatsen" else "kopiëren"} naar deze map?"); Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonButton("Plakken", enabled = !busy) {
                clip = null
                // Een map in zichzelf plakken zou eindeloos doorgaan.
                if ((dir.path + "/").startsWith(f.path + "/")) c.toast("Dat kan niet in dezelfde map") else work("Plakken") { val to = freeName(dir, f.name); if (move && f.renameTo(to)) true else f.copyRecursively(to) && (!move || f.deleteRecursively()) }
            }
            GhostButton("Annuleren") { clip = null } } } } }
        if (busy) item { Loading("Bezig") }
        if (path != root.path) item { NeonCard(onClick = { path = dir.parent!! }) { RowItem("Map omhoog", icon = Icons.Rounded.ArrowUpward) } }
        if (list == null) item { Body("Deze map is niet leesbaar.") } else if (list!!.isEmpty()) item { Body("Deze map is leeg.") }
        items(list.orEmpty(), { it.path }) { f ->
            Column {
                RowItem(f.name, if (f.isDirectory) "Map" else "${f.length().asBytes()} · ${DateFormat.getDateInstance().format(Date(f.lastModified()))}", if (f.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description, if (f.isDirectory) LocalAccent.current.main else LocalAccent.current.second,
                    trailing = { Box { IconButton({ menu = f }) { Icon(Icons.Rounded.MoreVert, "Opties voor ${f.name}", tint = Neon.dim) }
                        DropdownMenu(menu == f, { menu = null }) {
                            @Composable fun m(t: String, a: () -> Unit) = DropdownMenuItem({ Text(t) }, { menu = null; a() })
                            if (!f.isDirectory) m("Delen") { c.view(f, true) }
                            m("Kopiëren") { clip = f to false }; m("Verplaatsen") { clip = f to true }; m("Naam wijzigen") { name = f to f.name }; m("Verwijderen") { del = f }
                        } } }) { if (f.isDirectory) path = f.path else c.view(f) }
            }
        }
    }
}

@Composable
fun ScreenshotsScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = rememberCoroutineScope()
    var n by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<Set<File>>(emptySet()) }
    var ask by remember { mutableStateOf(false) }
    val root = remember { Environment.getExternalStorageDirectory() }
    val dirs = remember { listOf("Pictures/Screenshots", "DCIM/Screenshots", "Screenshots").map { File(root, it) } }
    val shots by produceState<Map<String, List<File>>?>(null, n, tick) {
        value = withContext(Dispatchers.IO) { val f = SimpleDateFormat("yyyy-MM", Locale.ROOT); dirs.flatMap { d -> d.walkTopDown().maxDepth(2).filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp") }.toList() }.sortedByDescending { it.lastModified() }.groupBy { f.format(Date(it.lastModified())) } }
    }
    if (ask) Confirm("${pick.size} screenshots verwijderen?", "Dit kan niet ongedaan worden gemaakt.", "Verwijderen", true, { ask = false }) { val p = pick; pick = emptySet(); scope.launch { withContext(Dispatchers.IO) { val gone = p.filter { it.delete() }; android.media.MediaScannerConnection.scanFile(c, gone.map { it.path }.toTypedArray(), null, null) }; n++ } }
    Page("Screenshots") {
        item { AccessCard(Access.ALL_FILES, tick) }
        val s = shots
        if (s == null) { item { Loading("Zoeken") }; return@Page }
        if (s.isEmpty()) item { NeonCard { Body("Geen screenshots gevonden in de standaardmappen.") } }
        if (pick.isNotEmpty()) item { NeonButton("Verwijder ${pick.size} (${pick.sumOf { it.length() }.asBytes()})", Modifier.fillMaxWidth()) { ask = true } }
        s.forEach { (m, files) ->
            item {
                NeonCard {
                    Title("$m (${files.size})")
                    GhostButton("In map per maand zetten", Modifier.fillMaxWidth().padding(vertical = 8.dp), files.any { it.parentFile!!.name != m }) {
                        scope.launch { withContext(Dispatchers.IO) { val all = files.filter { it.parentFile!!.name != m }.flatMap { f -> val d = File(dirs.first { f.path.startsWith(it.path) }, m).apply { mkdirs() }; val to = freeName(d, f.name); if (f.renameTo(to)) listOf(f.path, to.path) else emptyList() }; android.media.MediaScannerConnection.scanFile(c, all.toTypedArray(), null, null) }; n++ }
                    }
                }
            }
            items(files.chunked(3), { it.first().path }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { f ->
                        val img by produceState<ImageBitmap?>(null, f.path) { value = withContext(Dispatchers.IO) { decodeSampled(f.path, 500) } }
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth().height(170.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(onClickLabel = "Openen") { c.view(f) }) { img?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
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
