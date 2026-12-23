package com.ultimate.phonecontrol.diagnostics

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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date

@Composable
fun DiagnosticsScreen(gameActive: Boolean = false) {
    val c = LocalContext.current
    val nav = LocalNav.current
    val scope = Core.actions
    var res by remember { mutableStateOf<List<CapResult>?>(null) }
    var p by remember { mutableStateOf<Float?>(null) }
    val snap by produceState<Snapshot?>(null) { value = DeviceInfo.snapshot() }
    val prof = DeviceProfiles.current
    val tick = rememberResumeTick()
    val gameWanted by Core.prefs.flow(Prefs.GAME_WATCH).collectAsStateWithLifecycle(false)
    val health by produceState<List<CapResult>?>(null, tick, gameActive, gameWanted) { value = Capabilities.health(gameActive, gameWanted) }
    var errors by remember(tick) { mutableStateOf(Errors.list()) }
    fun go(r: CapResult) = nav(if (r.needs == Access.SHELL || r.needs == Access.SECURE) "advanced" else "permissions")
    Page(tr(S.diagnostics)) {
        val h = health
        if (h == null) item { Loading(tr(S.checking)) } else {
            val all = h + Access.entries.map { a -> CapResult(tr(S.permissions), a.title, if (a.granted()) Cap.WORKS else Cap.NEEDS_ACCESS, if (a.granted()) tr(S.granted) else a.why, a.takeIf { !it.granted() }) }
            item { NeonCard { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Cap.entries.forEach { k -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Title("${all.count { it.cap == k }}", color = capLook(k).second); Text(k.title, color = Neon.dim, style = MaterialTheme.typography.labelMedium) } } } } }
            all.groupBy { it.group }.forEach { (g, items) -> item { Head(g) }; item { NeonCard { items.forEach { r -> CapRow(r) { go(r) } } } } }
        }
        item { Head(tr(S.error_history)) }
        item {
            NeonCard {
                if (errors.isEmpty()) Body(tr(S.no_errors_recorded))
                else {
                    val f = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                    errors.take(10).forEach { RowItem(it.where, "${f.format(Date(it.time))}. ${it.message}", Icons.Rounded.ErrorOutline, Neon.bad) }
                    GhostButton(tr(S.clear_error_history), Modifier.fillMaxWidth()) { Errors.clear(); errors = emptyList() }
                }
            }
        }
        item { Head(tr(S.device)) }
        item {
            NeonCard(glow = RedMagic.detected) {
                Title(if (RedMagic.detected) RedMagic.name else "${Build.MANUFACTURER} ${Build.MODEL}")
                KeyValue(tr(S.device_profile), prof.name); KeyValue("Android", tr(S.api, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)); KeyValue(tr(S.security_patch), Build.VERSION.SECURITY_PATCH)
                KeyValue(tr(S.build), Build.DISPLAY); KeyValue(tr(S.processor), DeviceInfo.soc); KeyValue(tr(S.architecture), Build.SUPPORTED_ABIS.first())
                val m = c.resources.displayMetrics; KeyValue(tr(S.screen_area), tr(S.dpi, m.widthPixels, m.heightPixels, m.densityDpi)); KeyValue(tr(S.maximum_hz), tr(S.hz_2, SystemControl.maxRefresh))
                snap?.let { KeyValue("RAM", it.ramTotal.asBytes()); KeyValue(tr(S.storage), it.diskTotal.asBytes()) }
            }
        }
        item { NeonCard { Title(tr(S.tips_for, prof.name)); prof.tips.forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) }
            prof.backgroundScreens.forEach { (pk, cl) -> GhostButton(tr(S.open_background_management), Modifier.fillMaxWidth()) { if (!c.openFirst(component(pk, cl))) AppsRepo.openInfo(c.packageName) } } } }
        item {
            NeonCard {
                Title(tr(S.compatibility_test))
                Body(tr(S.tests_every_feature_on_your_device), Modifier.padding(vertical = 8.dp))
                NeonButton(if (p != null) tr(S.testing, (p!! * 100).toInt()) else tr(S.test_everything), Modifier.fillMaxWidth(), p == null, Icons.Rounded.FactCheck) { p = 0f; scope.launch { try { res = Capabilities.scan { p = it } } finally { p = null } } }
            }
        }
        res?.let { l ->
            item { NeonCard { Cap.entries.forEach { k -> KeyValue(k.title, "${l.count { it.cap == k }}") }
                GhostButton(tr(S.share_result), Modifier.fillMaxWidth()) {
                    val t = tr(S.android_2, Build.BRAND, Build.MODEL, Build.VERSION.RELEASE) + l.joinToString("\n") { "[${it.cap.title}] ${it.group} / ${it.title}: ${it.detail}" }
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), tr(S.share)))
                } } }
            l.groupBy { it.group }.forEach { (g, items) ->
                item { Head(g) }
                item { NeonCard { items.forEach { r -> CapRow(r) { go(r) } } } }
            }
        }
    }
}

@Composable
private fun capLook(c: Cap) = when (c) {
    Cap.WORKS -> Icons.Rounded.CheckCircle to LocalAccent.current.main
    Cap.NEEDS_ACCESS -> Icons.Rounded.Lock to Neon.warn
    Cap.BLOCKED -> Icons.Rounded.Cancel to Neon.bad
    Cap.MISSING -> Icons.Rounded.RemoveCircleOutline to Neon.dim
}

@Composable
private fun CapRow(r: CapResult, go: () -> Unit) {
    val (i, t) = capLook(r.cap)
    RowItem(r.title, "${r.cap.title}. ${r.detail}", i, t, onClick = if (r.needs != null) go else null)
}

@Composable
fun HistoryScreen() {
    val rows by Core.db.dao().transactions().collectAsStateWithLifecycle(emptyList())
    val scope = Core.actions
    var out by remember { mutableStateOf<Outcome?>(null) }
    val f = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    Page(tr(S.changes)) {
        item { NeonCard { Body(tr(S.every_system_change_with_its_old)) } }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        if (rows.isEmpty()) item { NeonCard { Body(tr(S.no_changes_yet)) } }
        items(rows, { it.id }) { t ->
            val k = Knob.entries.find { it.name == t.knob }
            val st = Status.entries.find { it.name == t.status } ?: Status.FAILED
            NeonCard {
                OutcomeRow(Outcome(k?.label ?: t.knob, st, t.detail))
                if (k != null) KeyValue(tr(S.from_to), "${t.oldValue?.let { k?.format(it) } ?: "unknown"} → ${k?.format(t.newValue) ?: t.newValue}")
                KeyValue(tr(S.source), t.source); KeyValue(tr(S.permission), t.access); KeyValue(tr(S.time), f.format(Date(t.time)))
                if (t.reverted) Body(tr(S.reverted)) else if (k != null && st == Status.DONE && t.oldValue != null) GhostButton(tr(S.revert)) { scope.launch { out = PresetEngine.revert(t) } }
            }
        }
    }
}

@Composable
fun PermissionsScreen() {
    var tick by remember { mutableIntStateOf(0) }
    val resume = rememberResumeTick()
    val ask = rememberAccessRequest { tick++ }
    Page(tr(S.access_for_this_app)) {
        item { NeonCard { Body(tr(S.everything_is_optional_without_access_the)) } }
        if (Build.VERSION.SDK_INT >= 33) item {
            NeonCard {
                Title(tr(S.is_a_switch_greyed_out))
                Body(tr(S.android_sometimes_blocks_this_for_apps), Modifier.padding(vertical = 8.dp))
                val c = LocalContext.current
                GhostButton(tr(S.open_app_info)) { AppsRepo.openInfo(c.packageName) }
            }
        }
        items(Access.entries, { it.name }) { a ->
            val ok = remember(tick, resume) { a.granted() }
            NeonCard { RowItem(a.title, a.why, if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Lock, if (ok) LocalAccent.current.main else Neon.warn); if (ok) Body(tr(S.access_granted)) else GhostButton(if (a == Access.SHELL || a == Access.SECURE) tr(S.set_up) else tr(S.grant_access)) { ask(a) } }
        }
    }
}

@Composable
fun AdvancedScreen() {
    val c = LocalContext.current
    val scope = Core.actions
    val tick = rememberResumeTick()
    LaunchedEffect(tick) { Shell.refresh() }
    val s by Shell.state.collectAsStateWithLifecycle()
    var root by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var title by remember { mutableStateOf("") }
    var out by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var secure by remember(tick) { mutableStateOf(c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS)) }
    val adb = "adb shell pm grant ${c.packageName} android.permission.WRITE_SECURE_SETTINGS"
    fun run(t: String, vararg cmd: String) { busy = true; title = t; scope.launch { val r = Shell.exec(*cmd); out = r.out.take(12_000).ifBlank { if (r.ok) tr(S.success_no_output) else tr(S.failed_code, r.code) }; busy = false } }
    confirm?.let { (t, act) -> Confirm(t, tr(S.runs_system_command), tr(S.continue_), onDismiss = { confirm = null }, onOk = act) }
    if (root) Confirm(tr(S.use_root), tr(S.the_app_will_then_run_system), tr(S.request_root), onDismiss = { root = false }) { scope.launch { if (!Shell.requestRoot()) c.toast(tr(S.root_was_denied_or_is_not)) } }
    Page(tr(S.advanced)) {
        item { NeonCard(glow = Shell.ready) { Title(s.label); Body(tr(S.everything_below_is_optional_root_is)) } }
        item { Head(tr(S.shizuku_no_root)) }
        item {
            NeonCard {
                KeyValue(tr(S.installed), if (s.shizukuInstalled) tr(S.yes) else tr(S.no)); KeyValue(tr(S.active_2), if (s.shizukuRunning) tr(S.yes) else tr(S.no)); KeyValue(tr(S.permission), if (s.shizukuGranted) tr(S.granted) else tr(S.not_yet))
                Body(when {
                    s.shizukuGranted -> tr(S.ready_to_use_after_a_reboot)
                    s.shizukuRunning -> tr(S.shizuku_is_running_give_this_app)
                    s.shizukuInstalled -> tr(S.open_shizuku_and_choose_start_via)
                    else -> tr(S.n_1_install_shizuku_2_turn_on)
                }, Modifier.padding(vertical = 8.dp))
                if (!s.shizukuGranted) NeonButton(if (s.shizukuRunning) tr(S.request_permission) else if (s.shizukuInstalled) tr(S.open_shizuku) else tr(S.download_shizuku), Modifier.fillMaxWidth()) {
                    if (s.shizukuRunning) Shell.requestShizuku() else if (s.shizukuInstalled) AppsRepo.launch(Shell.SHIZUKU_PKG)
                    else c.openFirst(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${Shell.SHIZUKU_PKG}")), Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")))
                }
            }
        }
        item { Head(tr(S.adb_one_time)) }
        item {
            NeonCard {
                KeyValue(tr(S.secure_settings), if (secure) tr(S.allowed) else tr(S.not_allowed))
                val dev = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                KeyValue(tr(S.developer_options), if (dev) tr(S.on) else tr(S.off)); KeyValue(tr(S.usb_debugging), if (Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1) tr(S.on) else tr(S.off))
                if (!secure) {
                    Body(tr(S.grant_this_access_with_one_command), Modifier.padding(vertical = 6.dp))
                    Text(adb, color = LocalAccent.current.main, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton(tr(S.copy)) { c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("adb", adb)) }
                        if (Shell.ready) NeonButton(tr(S.grant_now)) { scope.launch { val r = Shell.exec("pm", "grant", c.packageName, "android.permission.WRITE_SECURE_SETTINGS"); secure = c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS); if (!secure) c.toast(tr(S.failed_2, r.out.take(120))) } }
                    }
                }
                RowItem(tr(S.wireless_debugging), tr(S.found_in_developer_options_from_android), Icons.Rounded.Wifi) { c.openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                if (!dev) Body(tr(S.to_turn_on_developer_options_tap))
            }
        }
        item { Head(tr(S.root)) }
        item { NeonCard { KeyValue(tr(S.su_found), if (s.suFound) tr(S.yes) else tr(S.no)); KeyValue(tr(S.in_use), if (s.rootGranted) tr(S.yes) else tr(S.no)); if (s.rootGranted) GhostButton(tr(S.stop_using_root)) { scope.launch { Shell.dropRoot() } } else if (s.suFound) GhostButton(tr(S.use_root_2)) { root = true } } }
        item { Head(tr(S.system_commands)) }
        item {
            NeonCard {
                if (!Shell.ready) Body(tr(S.available_once_shizuku_or_root_is)) else {
                    RowItem(tr(S.heaviest_processes), icon = Icons.Rounded.Memory) { run(tr(S.processes), "top", "-b", "-n", "1", "-m", "20") }
                    RowItem(tr(S.memory_overview), icon = Icons.Rounded.Storage) { run(tr(S.memory), "dumpsys", "meminfo", "-c") }
                    RowItem(tr(S.temperatures), icon = Icons.Rounded.Thermostat) { run(tr(S.temperatures), "dumpsys", "thermalservice") }
                    RowItem(tr(S.battery_status), icon = Icons.Rounded.BatteryFull) { run(tr(S.battery), "dumpsys", "battery") }
                    RowItem(tr(S.optimize_apps_in_background), tr(S.can_take_minutes), Icons.Rounded.RocketLaunch) { confirm = tr(S.optimize_apps_in_background) to { run(tr(S.optimization), "cmd", "package", "bg-dexopt-job") } }
                    RowItem(tr(S.clear_caches_of_all_apps), icon = Icons.Rounded.CleaningServices) { confirm = tr(S.clear_caches_of_all_apps) to { busy = true; title = tr(S.caches); scope.launch { out = Optimizer.trimCaches().detail; busy = false }; Unit } }
                }
            }
        }
        if (busy) item { Loading(tr(S.run)) }
        out?.let { o -> item { NeonCard { Title(title); Text(o, Modifier.padding(top = 8.dp), color = Neon.dim, style = MaterialTheme.typography.labelMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) } } }
    }
}

private val groups = listOf(tr(S.camera) to "android.permission.CAMERA", tr(S.microphone) to "android.permission.RECORD_AUDIO", tr(S.precise_location) to "android.permission.ACCESS_FINE_LOCATION",
    tr(S.background_location) to "android.permission.ACCESS_BACKGROUND_LOCATION", tr(S.contacts) to "android.permission.READ_CONTACTS", tr(S.calendar) to "android.permission.READ_CALENDAR", tr(S.read_sms) to "android.permission.READ_SMS",
    tr(S.call_history) to "android.permission.READ_CALL_LOG", tr(S.phone_state) to "android.permission.READ_PHONE_STATE", tr(S.body_sensors) to "android.permission.BODY_SENSORS")

/** Known class prefixes of analytics and advertising libraries. */
private val trackers = mapOf("com.google.android.gms.ads" to tr(S.google_ads), "com.google.android.gms.measurement" to tr(S.google_analytics), "com.google.firebase.analytics" to tr(S.firebase_analytics), "com.google.firebase.crashlytics" to "Crashlytics",
    "com.facebook.ads" to tr(S.meta_ads), "com.facebook.appevents" to tr(S.meta_events), "com.appsflyer" to "AppsFlyer", "com.adjust.sdk" to "Adjust", "io.branch" to "Branch", "com.applovin" to "AppLovin", "com.unity3d.ads" to tr(S.unity_ads), "com.unity3d.services" to tr(S.unity_ads),
    "com.ironsource" to "ironSource", "com.vungle" to "Vungle", "com.mixpanel" to "Mixpanel", "com.amplitude" to "Amplitude", "com.bytedance.sdk" to "Pangle", "com.inmobi" to "InMobi", "com.onesignal" to "OneSignal", "com.braze" to "Braze", "com.criteo" to "Criteo", "com.mbridge" to "Mintegral")

private data class Priv(val perms: Map<String, List<Pair<String, String>>>, val track: List<Triple<String, String, List<String>>>)

@Composable
fun PrivacyScreen() {
    val c = LocalContext.current
    val nav = LocalNav.current
    var open by remember { mutableStateOf<String?>(null) }
    val data by produceState<Priv?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val apps = AppsRepo.load().filter { !it.system }
            val perms = apps.associateWith { a -> AppsRepo.permissions(a.pkg).filter { it.granted }.map { it.name }.toSet() }
            val pm = c.packageManager
            val flags = android.content.pm.PackageManager.GET_ACTIVITIES or android.content.pm.PackageManager.GET_SERVICES or android.content.pm.PackageManager.GET_PROVIDERS or android.content.pm.PackageManager.GET_RECEIVERS
            Priv(groups.associate { (t, p) -> t to perms.filter { p in it.value }.keys.map { it.pkg to it.label } },
                apps.map { a ->
                    val i = runCatching { pm.getPackageInfo(a.pkg, flags) }.getOrNull()
                    val names = (i?.activities.orEmpty().map { it.name } + i?.services.orEmpty().map { it.name } + i?.providers.orEmpty().map { it.name } + i?.receivers.orEmpty().map { it.name })
                    Triple(a.pkg, a.label, trackers.filter { (p, _) -> names.any { it.startsWith(p) } }.values.distinct())
                }.filter { it.third.isNotEmpty() }.sortedByDescending { it.third.size })
        }
    }
    Page(tr(S.privacy_dashboard)) {
        val d = data
        if (d == null) { item { Loading(tr(S.reading_permissions_and_trackers)) }; return@Page }
        item { Head(tr(S.who_has_access)) }
        item { NeonCard { d.perms.forEach { (t, l) -> RowItem(t, tr(S.apps_3, l.size), Icons.Rounded.Key, if (l.isEmpty()) Neon.dim else Neon.warn) { open = if (open == t) null else t }; if (open == t) l.forEach { (p, n) -> RowItem("   $n") { nav("app/$p") } } } } }
        item { Head(tr(S.built_in_trackers)) }
        item { NeonCard { Body(tr(S.found_through_known_components_in_the)); if (d.track.isEmpty()) Body(tr(S.nothing_found)); d.track.forEach { (p, n, t) -> RowItem(n, t.joinToString(), Icons.Rounded.TrackChanges, Neon.bad) { nav("app/$p") } } } }
        item { NeonCard { RowItem(tr(S.android_privacy_settings), tr(S.recent_use_of_camera_microphone_and), Icons.Rounded.PrivacyTip) { c.openSettings("android.intent.action.REVIEW_PERMISSION_USAGE", Settings.ACTION_PRIVACY_SETTINGS) } } }
    }
}

@Composable
fun HardwareScreen() {
    val c = LocalContext.current
    val nav = LocalNav.current
    var color by remember { mutableIntStateOf(-1) }
    val sm = remember { c.getSystemService(SensorManager::class.java) }
    val values = remember { mutableStateMapOf<String, String>() }
    DisposableEffect(Unit) {
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { values[e.sensor.name] = e.values.take(3).joinToString { "%.1f".format(it) } }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY, Sensor.TYPE_PRESSURE).forEach { t -> sm.getDefaultSensor(t)?.let { sm.registerListener(l, it, 200_000) } }
        onDispose { sm.unregisterListener(l) }
    }
    val colors = listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black)
    if (color >= 0) Dialog({ color = -1 }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler { color = -1 }
        Box(Modifier.fillMaxSize().background(colors[color]).clickable(onClickLabel = tr(S.next_color)) { color = if (color == colors.lastIndex) -1 else color + 1 })
    }
    Page(tr(S.hardware_test)) {
        item {
            NeonCard {
                RowItem(tr(S.dead_pixels), tr(S.five_solid_colors_tap_for_the), Icons.Rounded.Palette) { color = 0 }
                RowItem(tr(S.touch_and_frame_times), tr(S.touch_samples_fingers_and_frame_time), Icons.Rounded.TouchApp) { nav("latency") }
                RowItem(tr(S.speaker), tr(S.plays_a_one_second_tone), Icons.Rounded.VolumeUp) { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80).apply { startTone(ToneGenerator.TONE_DTMF_5, 1000); android.os.Handler(c.mainLooper).postDelayed({ release() }, 1200) } } }
                RowItem(tr(S.vibration_motor), tr(S.vibrates_for_half_a_second), Icons.Rounded.Vibration) { @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java).let { if (it.hasVibrator()) it.vibrate(VibrationEffect.createOneShot(500, 200)) else c.toast(tr(S.no_vibration_motor_found)) } }
            }
        }
        item { Head(tr(S.sensors_live)) }
        item { NeonCard { if (values.isEmpty()) Body(tr(S.waiting_for_measurements)) else values.toSortedMap().forEach { (k, v) -> KeyValue(k, v) } } }
        item { Body(tr(S.this_device_has_sensors, remember { sm.getSensorList(Sensor.TYPE_ALL).size })) }
    }
}
