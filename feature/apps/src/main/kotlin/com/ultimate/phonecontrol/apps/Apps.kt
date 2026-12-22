package com.ultimate.phonecontrol.apps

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
import kotlinx.coroutines.launch
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class Filter(val t: String) { USER("User"), SYSTEM("System"), UNUSED("Unused"), DISABLED("Disabled"), GAMES("Games") }
private enum class Sort(val t: String) { NAME("Name"), SIZE("Size"), CACHE("Cache"), LAST("Longest unused"), TIME("Most used") }

@Composable
fun AppIcon(pkg: String, size: Int = 40) {
    val c = LocalContext.current
    val img by produceState<ImageBitmap?>(null, pkg) { value = withContext(Dispatchers.IO) { runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
    Box(Modifier.size(size.dp)) { img?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

@Composable
fun AppsScreen() {
    val tick = rememberResumeTick()
    val nav = LocalNav.current
    val c = LocalContext.current
    val scope = Core.actions
    val days by Core.prefs.flow(Prefs.UNUSED_DAYS).collectAsStateWithLifecycle(30)
    val apps by produceState<List<AppRow>?>(null, tick, days) { value = AppsRepo.load() }
    var filter by remember { mutableStateOf(Filter.USER) }
    var sort by remember { mutableStateOf(Sort.NAME) }
    var q by remember { mutableStateOf("") }
    val list = remember(apps, filter, sort, q) {
        apps.orEmpty().filter { r ->
            when (filter) { Filter.USER -> !r.system; Filter.SYSTEM -> r.system; Filter.UNUSED -> r.unused; Filter.DISABLED -> !r.enabled; Filter.GAMES -> r.game } &&
                (q.isBlank() || r.label.contains(q, true) || r.pkg.contains(q, true))
        }.let { l -> when (sort) { Sort.NAME -> l; Sort.SIZE -> l.sortedByDescending { it.totalBytes }; Sort.CACHE -> l.sortedByDescending { it.cacheBytes }; Sort.LAST -> l.sortedBy { it.lastUsed ?: 0 }; Sort.TIME -> l.sortedByDescending { it.weekMs } } }
    }
    Page("Apps", back = false) {
        listOf(Access.USAGE).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search by name or package") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        item { Chips(Filter.entries, filter, { it.t }) { filter = it } }
        item { Chips(Sort.entries, sort, { it.t }) { sort = it } }
        if (filter == Filter.UNUSED) item { Chips(listOf(14, 30, 60, 90), days, { "$it days" }) { scope.launch { Core.prefs.set(Prefs.UNUSED_DAYS, it) } } }
        if (apps == null) item { Loading("Loading apps") }
        else item { Body("${list.size} apps, ${list.sumOf { it.totalBytes }.asBytes()}") }
        items(list, { it.pkg }) { r ->
            NeonCard(onClick = { nav("app/${r.pkg}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(r.pkg); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title(r.label + if (r.enabled) "" else " (off)")
                        Body(when (sort) {
                            Sort.CACHE -> "Cache ${r.cacheBytes.asBytes()}"
                            Sort.LAST -> r.lastUsed?.let { "Last used ${DateFormat.getDateInstance().format(Date(it))}" } ?: "No known usage"
                            Sort.TIME -> "${r.weekMs.asDuration()} in 7 days"
                            else -> r.totalBytes.asBytes()
                        })
                    }
                    if (r.protectedApp) Icon(Icons.Rounded.Shield, "Protected app", tint = Neon.dim)
                }
            }
        }
        item {
            NeonCard {
                RowItem("Default launcher", "Choose the home app", Icons.Rounded.Home) { c.openSettings(Settings.ACTION_HOME_SETTINGS) }
                RowItem("Default apps", "Browser, phone and messages", Icons.Rounded.Apps) { c.openSettings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }
            }
        }
    }
}

@Composable
fun AppDetailScreen(pkg: String) {
    val tick = rememberResumeTick()
    val c = LocalContext.current
    val scope = Core.actions
    val back = LocalBack.current
    var reload by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    val app by produceState<AppRow?>(null, tick, reload) { value = AppsRepo.load().find { it.pkg == pkg }; loaded = true }
    val perms = remember(tick) { AppsRepo.permissions(pkg) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var ask by remember { mutableStateOf<Pair<String, suspend () -> Outcome>?>(null) }
    ask?.let { (t, f) -> Confirm(t, "This runs a system command through Shizuku or root.", "Continue", onDismiss = { ask = null }) { scope.launch { out = f(); reload++ } } }
    val r = app
    Page(r?.label ?: "App") {
        if (r == null) { item { if (loaded) NeonCard { Body("This app is no longer installed."); GhostButton("Back") { back() } } else Loading("Loading") }; return@Page }
        item {
            NeonCard {
                Row(verticalAlignment = Alignment.CenterVertically) { AppIcon(pkg, 56); Spacer(Modifier.width(14.dp)); Column { Title(r.label); Body(pkg); Body("Version ${r.version}, target API ${r.targetSdk}") } }
                Spacer(Modifier.height(8.dp))
                KeyValue("Kind", if (r.system) "System app" else "User app"); KeyValue("App", r.appBytes.asBytes())
                KeyValue("Data", r.dataBytes.asBytes()); KeyValue("Of which cache", r.cacheBytes.asBytes())
                KeyValue("Usage, 7 days", r.weekMs.asDuration()); KeyValue("Installed", DateFormat.getDateInstance().format(Date(r.installed)))
                KeyValue("Updated", DateFormat.getDateInstance().format(Date(r.updated)))
            }
        }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        item {
            NeonCard {
                if (r.launchable && pkg != c.packageName) RowItem("Open", icon = Icons.Rounded.PlayArrow) { AppsRepo.launch(pkg) }
                RowItem("App info", "Cache, storage, battery and permissions", Icons.Rounded.Info) { AppsRepo.openInfo(pkg) }
                RowItem("Share APK", "Copy of the base file; apps with splits are not complete this way", Icons.Rounded.Share) {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { runCatching { File(c.cacheDir, "shared").apply { mkdirs() }.resolve("$pkg.apk").also { File(r.apkPath).copyTo(it, true) } }.getOrNull() }
                        if (f == null) c.toast("Copying failed") else c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(c, "${c.packageName}.files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share APK"))
                    }
                }
                if (r.protectedApp) Body("This is an essential app. Disabling, stopping and uninstalling are blocked here.")
                else {
                    RowItem("Force stop", "Requires Shizuku or root", Icons.Rounded.StopCircle) { ask = "Stop ${r.label}?" to { AppsRepo.forceStop(r) } }
                    RowItem(if (r.enabled) "Disable" else "Enable", "Reversible; requires Shizuku or root", Icons.Rounded.PowerSettingsNew) { ask = "${if (r.enabled) "Disable" else "Enable"} ${r.label}?" to { AppsRepo.setEnabled(r, !r.enabled) } }
                    if (!r.system) RowItem("Uninstall", "Android asks for confirmation", Icons.Rounded.Delete, Neon.bad) { AppsRepo.uninstall(pkg) }
                }
                RowItem("Precompile", "Can speed up launching; requires Shizuku or root", Icons.Rounded.RocketLaunch) { ask = "Compile ${r.label}?" to { AppsRepo.compile(r) } }
            }
        }
        item { Head("Permissions (${perms.count { it.granted }} of ${perms.size} allowed)") }
        item { NeonCard { if (perms.isEmpty()) Body("This app requests no permissions.") else perms.forEach { p -> RowItem(p.label, listOfNotNull(if (p.granted) "Allowed" else "Not allowed", "sensitive".takeIf { p.dangerous }).joinToString(", "), if (p.granted) Icons.Rounded.CheckCircle else Icons.Rounded.RemoveCircleOutline, if (p.granted && p.dangerous) Neon.warn else Neon.dim) } } }
    }
}
