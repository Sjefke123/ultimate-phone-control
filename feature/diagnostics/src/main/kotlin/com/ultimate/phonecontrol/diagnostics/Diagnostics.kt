package com.ultimate.phonecontrol.diagnostics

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
    Page("Diagnostics") {
        val h = health
        if (h == null) item { Loading("Checking") } else {
            val all = h + Access.entries.map { a -> CapResult("Permissions", a.title, if (a.granted()) Cap.WORKS else Cap.NEEDS_ACCESS, if (a.granted()) "Granted" else a.why, a.takeIf { !it.granted() }) }
            item { NeonCard { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Cap.entries.forEach { k -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Title("${all.count { it.cap == k }}", color = capLook(k).second); Text(k.title, color = Neon.dim, style = MaterialTheme.typography.labelMedium) } } } } }
            all.groupBy { it.group }.forEach { (g, items) -> item { Head(g) }; item { NeonCard { items.forEach { r -> CapRow(r) { go(r) } } } } }
        }
        item { Head("Error history") }
        item {
            NeonCard {
                if (errors.isEmpty()) Body("No errors recorded.")
                else {
                    val f = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                    errors.take(10).forEach { RowItem(it.where, "${f.format(Date(it.time))}. ${it.message}", Icons.Rounded.ErrorOutline, Neon.bad) }
                    GhostButton("Clear error history", Modifier.fillMaxWidth()) { Errors.clear(); errors = emptyList() }
                }
            }
        }
        item { Head("Device") }
        item {
            NeonCard(glow = RedMagic.detected) {
                Title(if (RedMagic.detected) RedMagic.name else "${Build.MANUFACTURER} ${Build.MODEL}")
                KeyValue("Device profile", prof.name); KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"); KeyValue("Security patch", Build.VERSION.SECURITY_PATCH)
                KeyValue("Build", Build.DISPLAY); KeyValue("Processor", DeviceInfo.soc); KeyValue("Architecture", Build.SUPPORTED_ABIS.first())
                val m = c.resources.displayMetrics; KeyValue("Screen area", "${m.widthPixels} × ${m.heightPixels}, ${m.densityDpi} dpi"); KeyValue("Maximum Hz", "${SystemControl.maxRefresh} Hz")
                snap?.let { KeyValue("RAM", it.ramTotal.asBytes()); KeyValue("Storage", it.diskTotal.asBytes()) }
            }
        }
        item { NeonCard { Title("Tips for ${prof.name}"); prof.tips.forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) }
            prof.backgroundScreens.forEach { (pk, cl) -> GhostButton("Open background management", Modifier.fillMaxWidth()) { if (!c.openFirst(component(pk, cl))) AppsRepo.openInfo(c.packageName) } } } }
        item {
            NeonCard {
                Title("Compatibility test")
                Body("Tests every feature on your device. Settings are read and written back with the same value, so nothing changes.", Modifier.padding(vertical = 8.dp))
                NeonButton(if (p != null) "Testing ${(p!! * 100).toInt()}%" else "Test everything", Modifier.fillMaxWidth(), p == null, Icons.Rounded.FactCheck) { p = 0f; scope.launch { try { res = Capabilities.scan { p = it } } finally { p = null } } }
            }
        }
        res?.let { l ->
            item { NeonCard { Cap.entries.forEach { k -> KeyValue(k.title, "${l.count { it.cap == k }}") }
                GhostButton("Share result", Modifier.fillMaxWidth()) {
                    val t = "${Build.BRAND} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" + l.joinToString("\n") { "[${it.cap.title}] ${it.group} / ${it.title}: ${it.detail}" }
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Share"))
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
    Page("Changes") {
        item { NeonCard { Body("Every system change with its old and new value. The app itself reverts failed changes.") } }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        if (rows.isEmpty()) item { NeonCard { Body("No changes yet.") } }
        items(rows, { it.id }) { t ->
            val k = Knob.entries.find { it.name == t.knob }
            val st = Status.entries.find { it.name == t.status } ?: Status.FAILED
            NeonCard {
                OutcomeRow(Outcome(k?.label ?: t.knob, st, t.detail))
                if (k != null) KeyValue("From → to", "${t.oldValue?.let { k?.format(it) } ?: "unknown"} → ${k?.format(t.newValue) ?: t.newValue}")
                KeyValue("Source", t.source); KeyValue("Permission", t.access); KeyValue("Time", f.format(Date(t.time)))
                if (t.reverted) Body("Reverted") else if (k != null && st == Status.DONE && t.oldValue != null) GhostButton("Revert") { scope.launch { out = PresetEngine.revert(t) } }
            }
        }
    }
}

@Composable
fun PermissionsScreen() {
    var tick by remember { mutableIntStateOf(0) }
    val resume = rememberResumeTick()
    val ask = rememberAccessRequest { tick++ }
    Page("Access for this app") {
        item { NeonCard { Body("Everything is optional. Without access the related feature stays off and the app explains why.") } }
        if (Build.VERSION.SDK_INT >= 33) item {
            NeonCard {
                Title("Is a switch greyed out?")
                Body("Android sometimes blocks this for apps from outside the Play Store. Open App info, tap the three dots at the top right and choose Allow restricted settings.", Modifier.padding(vertical = 8.dp))
                val c = LocalContext.current
                GhostButton("Open App info") { AppsRepo.openInfo(c.packageName) }
            }
        }
        items(Access.entries, { it.name }) { a ->
            val ok = remember(tick, resume) { a.granted() }
            NeonCard { RowItem(a.title, a.why, if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Lock, if (ok) LocalAccent.current.main else Neon.warn); if (ok) Body("Access granted") else GhostButton(if (a == Access.SHELL || a == Access.SECURE) "Set up" else "Grant access") { ask(a) } }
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
    var title by remember { mutableStateOf("") }
    var out by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var secure by remember(tick) { mutableStateOf(c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS)) }
    val adb = "adb shell pm grant ${c.packageName} android.permission.WRITE_SECURE_SETTINGS"
    fun run(t: String, vararg cmd: String) { busy = true; title = t; scope.launch { val r = Shell.exec(*cmd); out = r.out.take(12_000).ifBlank { if (r.ok) "Success, no output." else "Failed (code ${r.code})." }; busy = false } }
    if (root) Confirm("Use root?", "The app will then run system commands as root. Your root manager asks for permission separately.", "Request root", onDismiss = { root = false }) { scope.launch { if (!Shell.requestRoot()) c.toast("Root was denied or is not present") } }
    Page("Advanced") {
        item { NeonCard(glow = Shell.ready) { Title(s.label); Body("Everything below is optional. Root is never required.") } }
        item { Head("Shizuku, no root") }
        item {
            NeonCard {
                KeyValue("Installed", if (s.shizukuInstalled) "Yes" else "No"); KeyValue("Active", if (s.shizukuRunning) "Yes" else "No"); KeyValue("Permission", if (s.shizukuGranted) "Granted" else "Not yet")
                Body(when {
                    s.shizukuGranted -> "Ready to use. After a reboot you need to start Shizuku again."
                    s.shizukuRunning -> "Shizuku is running. Give this app permission."
                    s.shizukuInstalled -> "Open Shizuku and choose Start via Wireless debugging."
                    else -> "1. Install Shizuku.\n2. Turn on Developer options and Wireless debugging.\n3. Pair and start Shizuku.\n4. Come back here."
                }, Modifier.padding(vertical = 8.dp))
                if (!s.shizukuGranted) NeonButton(if (s.shizukuRunning) "Request permission" else if (s.shizukuInstalled) "Open Shizuku" else "Download Shizuku", Modifier.fillMaxWidth()) {
                    if (s.shizukuRunning) Shell.requestShizuku() else if (s.shizukuInstalled) AppsRepo.launch(Shell.SHIZUKU_PKG)
                    else c.openFirst(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${Shell.SHIZUKU_PKG}")), Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")))
                }
            }
        }
        item { Head("ADB, one time") }
        item {
            NeonCard {
                KeyValue("Secure settings", if (secure) "Allowed" else "Not allowed")
                val dev = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                KeyValue("Developer options", if (dev) "On" else "Off"); KeyValue("USB debugging", if (Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1) "On" else "Off")
                if (!secure) {
                    Body("Grant this access with one command from a computer. It survives a reboot.", Modifier.padding(vertical = 6.dp))
                    Text(adb, color = LocalAccent.current.main, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("Copy") { c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("adb", adb)) }
                        if (Shell.ready) NeonButton("Grant now") { scope.launch { val r = Shell.exec("pm", "grant", c.packageName, "android.permission.WRITE_SECURE_SETTINGS"); secure = c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS); if (!secure) c.toast("Failed: ${r.out.take(120)}") } }
                    }
                }
                RowItem("Wireless debugging", "Found in Developer options, from Android 11", Icons.Rounded.Wifi) { c.openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                if (!dev) Body("To turn on Developer options, tap Build number seven times under About phone.")
            }
        }
        item { Head("Root") }
        item { NeonCard { KeyValue("su found", if (s.suFound) "Yes" else "No"); KeyValue("In use", if (s.rootGranted) "Yes" else "No"); if (s.rootGranted) GhostButton("Stop using root") { scope.launch { Shell.dropRoot() } } else if (s.suFound) GhostButton("Use root") { root = true } } }
        item { Head("System commands") }
        item {
            NeonCard {
                if (!Shell.ready) Body("Available once Shizuku or root is active.") else {
                    RowItem("Heaviest processes", icon = Icons.Rounded.Memory) { run("Processes", "top", "-b", "-n", "1", "-m", "20") }
                    RowItem("Memory overview", icon = Icons.Rounded.Storage) { run("Memory", "dumpsys", "meminfo", "-c") }
                    RowItem("Temperatures", icon = Icons.Rounded.Thermostat) { run("Temperatures", "dumpsys", "thermalservice") }
                    RowItem("Battery status", icon = Icons.Rounded.BatteryFull) { run("Battery", "dumpsys", "battery") }
                    RowItem("Optimize apps in background", "Can take minutes", Icons.Rounded.RocketLaunch) { run("Optimization", "cmd", "package", "bg-dexopt-job") }
                    RowItem("Clear caches of all apps", icon = Icons.Rounded.CleaningServices) { busy = true; title = "Caches"; scope.launch { out = Optimizer.trimCaches().detail; busy = false } }
                }
            }
        }
        if (busy) item { Loading("Run") }
        out?.let { o -> item { NeonCard { Title(title); Text(o, Modifier.padding(top = 8.dp), color = Neon.dim, style = MaterialTheme.typography.labelMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) } } }
    }
}

private val groups = listOf("Camera" to "android.permission.CAMERA", "Microphone" to "android.permission.RECORD_AUDIO", "Precise location" to "android.permission.ACCESS_FINE_LOCATION",
    "Background location" to "android.permission.ACCESS_BACKGROUND_LOCATION", "Contacts" to "android.permission.READ_CONTACTS", "Calendar" to "android.permission.READ_CALENDAR", "Read SMS" to "android.permission.READ_SMS",
    "Call history" to "android.permission.READ_CALL_LOG", "Phone state" to "android.permission.READ_PHONE_STATE", "Body sensors" to "android.permission.BODY_SENSORS")

/** Known class prefixes of analytics and advertising libraries. */
private val trackers = mapOf("com.google.android.gms.ads" to "Google Ads", "com.google.android.gms.measurement" to "Google Analytics", "com.google.firebase.analytics" to "Firebase Analytics", "com.google.firebase.crashlytics" to "Crashlytics",
    "com.facebook.ads" to "Meta Ads", "com.facebook.appevents" to "Meta Events", "com.appsflyer" to "AppsFlyer", "com.adjust.sdk" to "Adjust", "io.branch" to "Branch", "com.applovin" to "AppLovin", "com.unity3d.ads" to "Unity Ads", "com.unity3d.services" to "Unity Ads",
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
    Page("Privacy dashboard") {
        val d = data
        if (d == null) { item { Loading("Reading permissions and trackers") }; return@Page }
        item { Head("Who has access") }
        item { NeonCard { d.perms.forEach { (t, l) -> RowItem(t, "${l.size} apps", Icons.Rounded.Key, if (l.isEmpty()) Neon.dim else Neon.warn) { open = if (open == t) null else t }; if (open == t) l.forEach { (p, n) -> RowItem("   $n") { nav("app/$p") } } } } }
        item { Head("Built-in trackers") }
        item { NeonCard { Body("Found through known components in the app. Libraries without their own component are not visible here."); if (d.track.isEmpty()) Body("Nothing found."); d.track.forEach { (p, n, t) -> RowItem(n, t.joinToString(), Icons.Rounded.TrackChanges, Neon.bad) { nav("app/$p") } } } }
        item { NeonCard { RowItem("Android privacy settings", "Recent use of camera, microphone and location", Icons.Rounded.PrivacyTip) { c.openSettings("android.intent.action.REVIEW_PERMISSION_USAGE", Settings.ACTION_PRIVACY_SETTINGS) } } }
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
        Box(Modifier.fillMaxSize().background(colors[color]).clickable(onClickLabel = "Next color") { color = if (color == colors.lastIndex) -1 else color + 1 })
    }
    Page("Hardware test") {
        item {
            NeonCard {
                RowItem("Dead pixels", "Five solid colors; tap for the next one", Icons.Rounded.Palette) { color = 0 }
                RowItem("Touch and frame times", "Touch samples, fingers and frame time", Icons.Rounded.TouchApp) { nav("latency") }
                RowItem("Speaker", "Plays a one-second tone", Icons.Rounded.VolumeUp) { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80).apply { startTone(ToneGenerator.TONE_DTMF_5, 1000); android.os.Handler(c.mainLooper).postDelayed({ release() }, 1200) } } }
                RowItem("Vibration motor", "Vibrates for half a second", Icons.Rounded.Vibration) { @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java).let { if (it.hasVibrator()) it.vibrate(VibrationEffect.createOneShot(500, 200)) else c.toast("No vibration motor found") } }
            }
        }
        item { Head("Sensors, live") }
        item { NeonCard { if (values.isEmpty()) Body("Waiting for measurements.") else values.toSortedMap().forEach { (k, v) -> KeyValue(k, v) } } }
        item { Body("This device has ${remember { sm.getSensorList(Sensor.TYPE_ALL).size }} sensors.") }
    }
}
