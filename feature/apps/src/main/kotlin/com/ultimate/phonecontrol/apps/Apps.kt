package com.ultimate.phonecontrol.apps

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

private enum class Filter(@param:androidx.annotation.StringRes val tId: Int) { USER(S.user), SYSTEM(S.system), UNUSED(S.unused), DISABLED(S.disabled), GAMES(S.games), REMOVED(S.removed);
    val t get() = tr(tId)
}
private enum class Sort(@param:androidx.annotation.StringRes val tId: Int) { NAME(S.name), SIZE(S.size), CACHE(S.cache), LAST(S.longest_unused), TIME(S.most_used);
    val t get() = tr(tId)
}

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
    var gone by remember { mutableIntStateOf(0) }
    val removed by produceState<List<RemovedApp>?>(null, tick, gone) { value = AppsRepo.removed() }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var bring by remember { mutableStateOf<RemovedApp?>(null) }
    bring?.let { a -> Confirm(tr(S.reinstall_app, a.label) + "?", tr(S.reinstall_note), tr(S.reinstall), onDismiss = { bring = null }) { scope.launch { out = AppsRepo.reinstall(a); gone++ } } }
    var filter by remember { mutableStateOf(Filter.USER) }
    var sort by remember { mutableStateOf(Sort.NAME) }
    var q by remember { mutableStateOf("") }
    val list = remember(apps, filter, sort, q) {
        apps.orEmpty().filter { r ->
            when (filter) { Filter.USER -> !r.system; Filter.SYSTEM -> r.system; Filter.UNUSED -> r.unused; Filter.DISABLED -> !r.enabled; Filter.GAMES -> r.game; Filter.REMOVED -> false } &&
                (q.isBlank() || r.label.contains(q, true) || r.pkg.contains(q, true))
        }.let { l -> when (sort) { Sort.NAME -> l; Sort.SIZE -> l.sortedByDescending { it.totalBytes }; Sort.CACHE -> l.sortedByDescending { it.cacheBytes }; Sort.LAST -> l.sortedBy { it.lastUsed ?: 0 }; Sort.TIME -> l.sortedByDescending { it.weekMs } } }
    }
    Page(tr(S.apps), back = false) {
        listOf(Access.USAGE).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr(S.search_by_name_or_package)) }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        item { Chips(Filter.entries, filter, { it.t }) { filter = it } }
        item { Chips(Sort.entries, sort, { it.t }) { sort = it } }
        if (filter == Filter.UNUSED) item { Chips(listOf(14, 30, 60, 90), days, { tr(S.days_2, it) }) { scope.launch { Core.prefs.set(Prefs.UNUSED_DAYS, it) } } }
        if (filter == Filter.SYSTEM || filter == Filter.REMOVED) item { NeonCard(glow = true) { RowItem(tr(S.unneeded_apps), tr(S.unneeded_apps_sub), Icons.Rounded.AutoDelete) { nav("debloat") } } }
        if (filter == Filter.REMOVED) {
            item { NeonCard { Body(tr(S.removed_note)) } }
            out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
            val l = removed?.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }
            if (l == null) item { Loading(tr(S.loading_apps)) }
            else if (l.isEmpty()) item { NeonCard { Body(tr(S.no_removed_apps)) } }
            else items(l, { it.pkg }) { a -> NeonCard { RowItem(a.label, a.pkg, Icons.Rounded.SettingsBackupRestore) { bring = a } } }
        } else if (apps == null) item { Loading(tr(S.loading_apps)) }
        else item { Body(tr(S.apps_2, list.size, list.sumOf { it.totalBytes }.asBytes())) }
        items(list, { it.pkg }) { r ->
            NeonCard(onClick = { nav("app/${r.pkg}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(r.pkg); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title(r.label + if (r.enabled) "" else tr(S.off_2))
                        Body(when (sort) {
                            Sort.CACHE -> tr(S.cache_2, r.cacheBytes.asBytes())
                            Sort.LAST -> r.lastUsed?.let { tr(S.last_used, DateFormat.getDateInstance().format(Date(it))) } ?: tr(S.no_known_usage)
                            Sort.TIME -> tr(S.in_7_days, r.weekMs.asDuration())
                            else -> r.totalBytes.asBytes()
                        })
                    }
                    if (r.protectedApp) Icon(Icons.Rounded.Shield, tr(S.protected_app), tint = Neon.dim)
                }
            }
        }
        item {
            NeonCard {
                RowItem(tr(S.default_launcher), tr(S.choose_the_home_app), Icons.Rounded.Home) { c.openSettings(Settings.ACTION_HOME_SETTINGS) }
                RowItem(tr(S.default_apps), tr(S.browser_phone_and_messages), Icons.Rounded.Apps) { c.openSettings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }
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
    val app by produceState<AppRow?>(null, tick, reload) { value = AppsRepo.load(setOf(pkg)).firstOrNull(); loaded = true }
    val perms = remember(tick) { AppsRepo.permissions(pkg) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var ask by remember { mutableStateOf<Pair<String, suspend () -> Outcome>?>(null) }
    ask?.let { (t, f) -> Confirm(t, tr(S.this_runs_a_system_command_through), tr(S.continue_), onDismiss = { ask = null }) { scope.launch { out = f(); reload++ } } }
    var remove by remember { mutableStateOf(false) }
    val r = app
    if (remove && r != null) Confirm(tr(S.remove_system_app, r.label) + "?", tr(S.remove_warning) + (Debloat.known[r.pkg]?.let { "\n\n" + tr(S.you_lose, it.lose) } ?: if (r.launchable) "" else "\n\n" + tr(S.remove_warning_hidden)), tr(S.remove), danger = true, onDismiss = { remove = false }) { scope.launch { out = AppsRepo.removeSystem(r); reload++ } }
    Page(r?.label ?: tr(S.app)) {
        if (r == null) { item { if (loaded) NeonCard { out?.let { OutcomeRow(it) }; Body(tr(S.this_app_is_no_longer_installed)); GhostButton(tr(S.back)) { back() } } else Loading(tr(S.loading)) }; return@Page }
        item {
            NeonCard {
                Row(verticalAlignment = Alignment.CenterVertically) { AppIcon(pkg, 56); Spacer(Modifier.width(14.dp)); Column { Title(r.label); Body(pkg); Body(tr(S.version_target_api, r.version, r.targetSdk)) } }
                Spacer(Modifier.height(8.dp))
                KeyValue(tr(S.kind), if (r.system) tr(S.system_app) else tr(S.user_app)); KeyValue(tr(S.app), r.appBytes.asBytes())
                KeyValue(tr(S.data), r.dataBytes.asBytes()); KeyValue(tr(S.of_which_cache), r.cacheBytes.asBytes())
                KeyValue(tr(S.usage_7_days), r.weekMs.asDuration()); KeyValue(tr(S.installed), DateFormat.getDateInstance().format(Date(r.installed)))
                KeyValue(tr(S.updated), DateFormat.getDateInstance().format(Date(r.updated)))
            }
        }
        if (r.system) item {
            val k = Debloat.known[pkg]
            NeonCard {
                Title(if (k == null) tr(S.unknown_part) else k.what)
                if (k != null) Body(tr(S.you_lose, k.lose))
                if (k?.risky == true) Text(tr(S.grp8), color = Neon.warn)
                if (k?.never == true) Text(tr(S.grp9), color = Neon.bad)
            }
        }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        item {
            NeonCard {
                if (r.launchable && pkg != c.packageName) RowItem(tr(S.open), icon = Icons.Rounded.PlayArrow) { AppsRepo.launch(pkg) }
                RowItem(tr(S.app_info), tr(S.cache_storage_battery_and_permissions), Icons.Rounded.Info) { AppsRepo.openInfo(pkg) }
                RowItem(tr(S.share_apk), tr(S.copy_of_the_base_file_apps), Icons.Rounded.Share) {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { runCatching { File(c.cacheDir, "shared").apply { mkdirs() }.resolve("$pkg.apk").also { File(r.apkPath).copyTo(it, true) } }.getOrNull() }
                        if (f == null) c.toast(tr(S.copying_failed)) else c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(c, "${c.packageName}.files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr(S.share_apk)))
                    }
                }
                if (r.protectedApp) Body(tr(S.this_is_an_essential_app_disabling))
                else {
                    RowItem(tr(S.force_stop_2), tr(S.requires_shizuku_or_root), Icons.Rounded.StopCircle) { ask = tr(S.stop, r.label) to { AppsRepo.forceStop(r) } }
                    RowItem(if (r.enabled) tr(S.disable_2) else tr(S.enable_2), tr(S.reversible_requires_shizuku_or_root), Icons.Rounded.PowerSettingsNew) { ask = "${if (r.enabled) tr(S.disable_2) else tr(S.enable_2)} ${r.label}?" to { AppsRepo.setEnabled(r, !r.enabled) } }
                    if (!r.system) RowItem(tr(S.uninstall), tr(S.android_asks_for_confirmation), Icons.Rounded.Delete, Neon.bad) { AppsRepo.uninstall(pkg) }
                    else if (r.removable) RowItem(tr(S.remove), tr(S.remove_hint), Icons.Rounded.Delete, Neon.bad) { remove = true }
                }
                RowItem(tr(S.precompile_2), tr(S.can_speed_up_launching_requires_shizuku), Icons.Rounded.RocketLaunch) { ask = tr(S.compile, r.label) to { AppsRepo.compile(r) } }
            }
        }
        item { Head(tr(S.permissions_of_allowed, perms.count { it.granted }, perms.size)) }
        item { NeonCard { if (perms.isEmpty()) Body(tr(S.this_app_requests_no_permissions)) else perms.forEach { p -> RowItem(p.label, listOfNotNull(if (p.granted) tr(S.allowed) else tr(S.not_allowed), "sensitive".takeIf { p.dangerous }).joinToString(", "), if (p.granted) Icons.Rounded.CheckCircle else Icons.Rounded.RemoveCircleOutline, if (p.granted && p.dangerous) Neon.warn else Neon.dim) } } }
    }
}
