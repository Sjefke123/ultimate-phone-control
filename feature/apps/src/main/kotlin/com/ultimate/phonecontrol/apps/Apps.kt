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

private enum class Filter(val t: String) { USER("Gebruiker"), SYSTEM("Systeem"), UNUSED("Ongebruikt"), DISABLED("Uitgeschakeld"), GAMES("Games") }
private enum class Sort(val t: String) { NAME("Naam"), SIZE("Grootte"), CACHE("Cache"), LAST("Langst ongebruikt"), TIME("Meest gebruikt") }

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
    val scope = rememberCoroutineScope()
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
        item { AccessCard(Access.USAGE, tick) }
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Zoek op naam of pakket") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        item { Chips(Filter.entries, filter, { it.t }) { filter = it } }
        item { Chips(Sort.entries, sort, { it.t }) { sort = it } }
        if (filter == Filter.UNUSED) item { Chips(listOf(14, 30, 60, 90), days, { "$it dagen" }) { scope.launch { Core.prefs.set(Prefs.UNUSED_DAYS, it) } } }
        if (apps == null) item { Loading("Apps laden") }
        else item { Body("${list.size} apps, ${list.sumOf { it.totalBytes }.asBytes()}") }
        items(list, { it.pkg }) { r ->
            NeonCard(onClick = { nav("app/${r.pkg}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(r.pkg); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title(r.label + if (r.enabled) "" else " (uit)")
                        Body(when (sort) {
                            Sort.CACHE -> "Cache ${r.cacheBytes.asBytes()}"
                            Sort.LAST -> r.lastUsed?.let { "Laatst gebruikt ${DateFormat.getDateInstance().format(Date(it))}" } ?: "Geen gebruik bekend"
                            Sort.TIME -> "${r.weekMs.asDuration()} in 7 dagen"
                            else -> r.totalBytes.asBytes()
                        })
                    }
                    if (r.protectedApp) Icon(Icons.Rounded.Shield, "Beschermde app", tint = Neon.dim)
                }
            }
        }
        item {
            NeonCard {
                RowItem("Standaardlauncher", "Startscherm-app kiezen", Icons.Rounded.Home) { c.openSettings(Settings.ACTION_HOME_SETTINGS) }
                RowItem("Standaardapps", "Browser, telefoon en berichten", Icons.Rounded.Apps) { c.openSettings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }
            }
        }
    }
}

@Composable
fun AppDetailScreen(pkg: String) {
    val tick = rememberResumeTick()
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val back = LocalBack.current
    var reload by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    val app by produceState<AppRow?>(null, tick, reload) { value = AppsRepo.load().find { it.pkg == pkg }; loaded = true }
    val perms = remember(tick) { AppsRepo.permissions(pkg) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var ask by remember { mutableStateOf<Pair<String, suspend () -> Outcome>?>(null) }
    ask?.let { (t, f) -> Confirm(t, "Dit voert een systeemopdracht uit via Shizuku of root.", "Doorgaan", onDismiss = { ask = null }) { scope.launch { out = f(); reload++ } } }
    val r = app
    Page(r?.label ?: "App") {
        if (r == null) { item { if (loaded) NeonCard { Body("Deze app is niet meer geïnstalleerd."); GhostButton("Terug") { back() } } else Loading("Laden") }; return@Page }
        item {
            NeonCard {
                Row(verticalAlignment = Alignment.CenterVertically) { AppIcon(pkg, 56); Spacer(Modifier.width(14.dp)); Column { Title(r.label); Body(pkg); Body("Versie ${r.version}, doel-API ${r.targetSdk}") } }
                Spacer(Modifier.height(8.dp))
                KeyValue("Soort", if (r.system) "Systeemapp" else "Gebruikersapp"); KeyValue("App", r.appBytes.asBytes())
                KeyValue("Gegevens", r.dataBytes.asBytes()); KeyValue("Waarvan cache", r.cacheBytes.asBytes())
                KeyValue("Gebruik, 7 dagen", r.weekMs.asDuration()); KeyValue("Geïnstalleerd", DateFormat.getDateInstance().format(Date(r.installed)))
                KeyValue("Bijgewerkt", DateFormat.getDateInstance().format(Date(r.updated)))
            }
        }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        item {
            NeonCard {
                if (r.launchable && pkg != c.packageName) RowItem("Openen", icon = Icons.Rounded.PlayArrow) { AppsRepo.launch(pkg) }
                RowItem("App-info", "Cache, opslag, batterij en permissies", Icons.Rounded.Info) { AppsRepo.openInfo(pkg) }
                RowItem("APK delen", "Kopie van het basisbestand; apps met splits zijn daarmee niet compleet", Icons.Rounded.Share) {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { runCatching { File(c.cacheDir, "shared").apply { mkdirs() }.resolve("$pkg.apk").also { File(r.apkPath).copyTo(it, true) } }.getOrNull() }
                        if (f == null) c.toast("Kopiëren mislukt") else c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(c, "${c.packageName}.files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "APK delen"))
                    }
                }
                if (r.protectedApp) Body("Dit is een essentiële app. Uitschakelen, stoppen en verwijderen zijn hier geblokkeerd.")
                else {
                    RowItem("Geforceerd stoppen", "Vereist Shizuku of root", Icons.Rounded.StopCircle) { ask = "${r.label} stoppen?" to { AppsRepo.forceStop(r) } }
                    RowItem(if (r.enabled) "Uitschakelen" else "Inschakelen", "Omkeerbaar; vereist Shizuku of root", Icons.Rounded.PowerSettingsNew) { ask = "${r.label} ${if (r.enabled) "uitschakelen" else "inschakelen"}?" to { AppsRepo.setEnabled(r, !r.enabled) } }
                    if (!r.system) RowItem("Verwijderen", "Android vraagt om bevestiging", Icons.Rounded.Delete, Neon.bad) { AppsRepo.uninstall(pkg) }
                }
                RowItem("Vooraf compileren", "Kan opstarten versnellen; vereist Shizuku of root", Icons.Rounded.RocketLaunch) { ask = "${r.label} compileren?" to { AppsRepo.compile(r) } }
            }
        }
        item { Head("Permissies (${perms.count { it.granted }} van ${perms.size} toegestaan)") }
        item { NeonCard { if (perms.isEmpty()) Body("Deze app vraagt geen permissies.") else perms.forEach { p -> RowItem(p.label, listOfNotNull(if (p.granted) "Toegestaan" else "Niet toegestaan", "gevoelig".takeIf { p.dangerous }).joinToString(", "), if (p.granted) Icons.Rounded.CheckCircle else Icons.Rounded.RemoveCircleOutline, if (p.granted && p.dangerous) Neon.warn else Neon.dim) } } }
    }
}
