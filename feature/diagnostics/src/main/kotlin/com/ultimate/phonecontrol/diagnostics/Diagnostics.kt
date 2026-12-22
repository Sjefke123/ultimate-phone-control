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
fun DiagnosticsScreen() {
    val c = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<List<CapResult>?>(null) }
    var p by remember { mutableStateOf<Float?>(null) }
    val snap by produceState<Snapshot?>(null) { value = DeviceInfo.snapshot() }
    val prof = DeviceProfiles.current
    Page("Diagnose") {
        item {
            NeonCard(glow = RedMagic.detected) {
                Title(if (RedMagic.detected) RedMagic.name else "${Build.MANUFACTURER} ${Build.MODEL}")
                KeyValue("Toestelprofiel", prof.name); KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"); KeyValue("Beveiligingspatch", Build.VERSION.SECURITY_PATCH)
                KeyValue("Build", Build.DISPLAY); KeyValue("Processor", DeviceInfo.soc); KeyValue("Architectuur", Build.SUPPORTED_ABIS.first())
                val m = c.resources.displayMetrics; KeyValue("Schermruimte", "${m.widthPixels} × ${m.heightPixels}, ${m.densityDpi} dpi"); KeyValue("Maximale Hz", "${SystemControl.maxRefresh} Hz")
                snap?.let { KeyValue("RAM", it.ramTotal.asBytes()); KeyValue("Opslag", it.diskTotal.asBytes()) }
            }
        }
        item { NeonCard { Title("Tips voor ${prof.name}"); prof.tips.forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) }
            prof.backgroundScreens.forEach { (pk, cl) -> GhostButton("Achtergrondbeheer openen", Modifier.fillMaxWidth()) { if (!c.openFirst(component(pk, cl))) AppsRepo.openInfo(c.packageName) } } } }
        item {
            NeonCard {
                Title("Compatibiliteitstest")
                Body("Test elke functie op jouw toestel. Instellingen worden gelezen en met dezelfde waarde teruggeschreven, dus er verandert niets.", Modifier.padding(vertical = 8.dp))
                NeonButton(if (p != null) "Testen ${(p!! * 100).toInt()}%" else "Alles testen", Modifier.fillMaxWidth(), p == null, Icons.Rounded.FactCheck) { p = 0f; scope.launch { try { res = Capabilities.scan { p = it } } finally { p = null } } }
            }
        }
        res?.let { l ->
            item { NeonCard { Cap.entries.forEach { k -> KeyValue(k.title, "${l.count { it.cap == k }}") }
                GhostButton("Resultaat delen", Modifier.fillMaxWidth()) {
                    val t = "${Build.BRAND} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" + l.joinToString("\n") { "[${it.cap.title}] ${it.group} / ${it.title}: ${it.detail}" }
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Delen"))
                } } }
            l.groupBy { it.group }.forEach { (g, items) ->
                item { Head(g) }
                item { NeonCard { items.forEach { r -> CapRow(r) { nav(if (r.needs == Access.SHELL || r.needs == Access.SECURE) "advanced" else "permissions") } } } }
            }
        }
    }
}

@Composable
private fun CapRow(r: CapResult, go: () -> Unit) {
    val (i, t) = when (r.cap) { Cap.WORKS -> Icons.Rounded.CheckCircle to LocalAccent.current.main; Cap.NEEDS_ACCESS -> Icons.Rounded.Lock to Neon.warn; Cap.BLOCKED -> Icons.Rounded.Cancel to Neon.bad; Cap.MISSING -> Icons.Rounded.RemoveCircleOutline to Neon.dim }
    RowItem(r.title, "${r.cap.title}. ${r.detail}", i, t, onClick = if (r.needs != null) go else null)
}

@Composable
fun HistoryScreen() {
    val rows by Core.db.dao().transactions().collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var out by remember { mutableStateOf<Outcome?>(null) }
    val f = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    Page("Wijzigingen") {
        item { NeonCard { Body("Elke systeemwijziging met oude en nieuwe waarde. Mislukte wijzigingen zet de app zelf terug.") } }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        if (rows.isEmpty()) item { NeonCard { Body("Nog geen wijzigingen.") } }
        items(rows, { it.id }) { t ->
            val k = Knob.entries.find { it.name == t.knob }
            val st = Status.entries.find { it.name == t.status } ?: Status.FAILED
            NeonCard {
                OutcomeRow(Outcome(k?.label ?: t.knob, st, t.detail))
                KeyValue("Van → naar", "${t.oldValue?.let { k?.format(it) } ?: "onbekend"} → ${k?.format(t.newValue) ?: t.newValue}")
                KeyValue("Bron", t.source); KeyValue("Toestemming", t.access); KeyValue("Tijd", f.format(Date(t.time)))
                if (t.reverted) Body("Teruggedraaid") else if (st == Status.DONE && t.oldValue != null) GhostButton("Terugdraaien") { scope.launch { out = PresetEngine.revert(t) } }
            }
        }
    }
}

@Composable
fun PermissionsScreen() {
    var tick by remember { mutableIntStateOf(0) }
    val resume = rememberResumeTick()
    val ask = rememberAccessRequest { tick++ }
    Page("Toegang van deze app") {
        item { NeonCard { Body("Alles is optioneel. Zonder toegang blijft de bijbehorende functie uit en legt de app uit waarom.") } }
        items(Access.entries, { it.name }) { a ->
            val ok = remember(tick, resume) { a.granted() }
            NeonCard { RowItem(a.title, a.why, if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Lock, if (ok) LocalAccent.current.main else Neon.warn); if (ok) Body("Toegang gegeven") else GhostButton(if (a == Access.SHELL || a == Access.SECURE) "Instellen" else "Toegang geven") { ask(a) } }
        }
    }
}

@Composable
fun AdvancedScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberResumeTick()
    LaunchedEffect(tick) { Shell.refresh() }
    val s by Shell.state.collectAsStateWithLifecycle()
    var root by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var out by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var secure by remember(tick) { mutableStateOf(c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS)) }
    val adb = "adb shell pm grant ${c.packageName} android.permission.WRITE_SECURE_SETTINGS"
    fun run(t: String, vararg cmd: String) { busy = true; title = t; scope.launch { val r = Shell.exec(*cmd); out = r.out.take(12_000).ifBlank { if (r.ok) "Gelukt, zonder uitvoer." else "Mislukt (code ${r.code})." }; busy = false } }
    if (root) Confirm("Root gebruiken?", "De app voert dan systeemopdrachten als root uit. Je rootbeheerder vraagt nog apart om toestemming.", "Root vragen", onDismiss = { root = false }) { scope.launch { if (!Shell.requestRoot()) c.toast("Root is geweigerd of niet aanwezig") } }
    Page("Geavanceerd") {
        item { NeonCard(glow = Shell.ready) { Title(s.label); Body("Alles hieronder is optioneel. Root is nooit verplicht.") } }
        item { Head("Shizuku, zonder root") }
        item {
            NeonCard {
                KeyValue("Geïnstalleerd", if (s.shizukuInstalled) "Ja" else "Nee"); KeyValue("Actief", if (s.shizukuRunning) "Ja" else "Nee"); KeyValue("Toestemming", if (s.shizukuGranted) "Gegeven" else "Nog niet")
                Body(when {
                    s.shizukuGranted -> "Klaar voor gebruik. Na een herstart moet je Shizuku opnieuw starten."
                    s.shizukuRunning -> "Shizuku draait. Geef deze app toestemming."
                    s.shizukuInstalled -> "Open Shizuku en kies Starten via draadloze foutopsporing."
                    else -> "1. Installeer Shizuku.\n2. Zet ontwikkelaarsopties en draadloze foutopsporing aan.\n3. Koppel en start Shizuku.\n4. Kom hier terug."
                }, Modifier.padding(vertical = 8.dp))
                if (!s.shizukuGranted) NeonButton(if (s.shizukuRunning) "Toestemming vragen" else if (s.shizukuInstalled) "Shizuku openen" else "Shizuku downloaden", Modifier.fillMaxWidth()) {
                    if (s.shizukuRunning) Shell.requestShizuku() else if (s.shizukuInstalled) AppsRepo.launch(Shell.SHIZUKU_PKG)
                    else c.openFirst(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${Shell.SHIZUKU_PKG}")), Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")))
                }
            }
        }
        item { Head("ADB, eenmalig") }
        item {
            NeonCard {
                KeyValue("Beveiligde instellingen", if (secure) "Toegestaan" else "Niet toegestaan")
                val dev = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                KeyValue("Ontwikkelaarsopties", if (dev) "Aan" else "Uit"); KeyValue("USB-foutopsporing", if (Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1) "Aan" else "Uit")
                if (!secure) {
                    Body("Geef deze toegang met één opdracht vanaf een computer. Ze blijft na een herstart bestaan.", Modifier.padding(vertical = 6.dp))
                    Text(adb, color = LocalAccent.current.main, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("Kopiëren") { c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("adb", adb)) }
                        if (Shell.ready) NeonButton("Nu geven") { scope.launch { val r = Shell.exec("pm", "grant", c.packageName, "android.permission.WRITE_SECURE_SETTINGS"); secure = c.has(android.Manifest.permission.WRITE_SECURE_SETTINGS); if (!secure) c.toast("Mislukt: ${r.out.take(120)}") } }
                    }
                }
                RowItem("Draadloze foutopsporing", "Te vinden in ontwikkelaarsopties, vanaf Android 11", Icons.Rounded.Wifi) { c.openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                if (!dev) Body("Ontwikkelaarsopties aanzetten: tik zeven keer op Buildnummer bij Over de telefoon.")
            }
        }
        item { Head("Root") }
        item { NeonCard { KeyValue("su gevonden", if (s.suFound) "Ja" else "Nee"); KeyValue("In gebruik", if (s.rootGranted) "Ja" else "Nee"); if (s.rootGranted) GhostButton("Root niet meer gebruiken") { scope.launch { Shell.dropRoot() } } else if (s.suFound) GhostButton("Root gebruiken") { root = true } } }
        item { Head("Systeemopdrachten") }
        item {
            NeonCard {
                if (!Shell.ready) Body("Beschikbaar zodra Shizuku of root actief is.") else {
                    RowItem("Zwaarste processen", icon = Icons.Rounded.Memory) { run("Processen", "top", "-b", "-n", "1", "-m", "20") }
                    RowItem("Geheugenoverzicht", icon = Icons.Rounded.Storage) { run("Geheugen", "dumpsys", "meminfo", "-c") }
                    RowItem("Temperaturen", icon = Icons.Rounded.Thermostat) { run("Temperaturen", "dumpsys", "thermalservice") }
                    RowItem("Batterijstatus", icon = Icons.Rounded.BatteryFull) { run("Batterij", "dumpsys", "battery") }
                    RowItem("Apps in achtergrond optimaliseren", "Kan minuten duren", Icons.Rounded.RocketLaunch) { run("Optimalisatie", "cmd", "package", "bg-dexopt-job") }
                    RowItem("Caches van alle apps opschonen", icon = Icons.Rounded.CleaningServices) { busy = true; title = "Caches"; scope.launch { out = Optimizer.trimCaches().detail; busy = false } }
                }
            }
        }
        if (busy) item { Loading("Uitvoeren") }
        out?.let { o -> item { NeonCard { Title(title); Text(o, Modifier.padding(top = 8.dp), color = Neon.dim, style = MaterialTheme.typography.labelMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) } } }
    }
}

private val groups = listOf("Camera" to "android.permission.CAMERA", "Microfoon" to "android.permission.RECORD_AUDIO", "Precieze locatie" to "android.permission.ACCESS_FINE_LOCATION",
    "Locatie op achtergrond" to "android.permission.ACCESS_BACKGROUND_LOCATION", "Contacten" to "android.permission.READ_CONTACTS", "Agenda" to "android.permission.READ_CALENDAR", "Sms lezen" to "android.permission.READ_SMS",
    "Oproepgeschiedenis" to "android.permission.READ_CALL_LOG", "Telefoonstatus" to "android.permission.READ_PHONE_STATE", "Lichaamssensoren" to "android.permission.BODY_SENSORS")

/** Bekende klasseprefixen van meet- en advertentiebibliotheken. */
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
    Page("Privacydashboard") {
        val d = data
        if (d == null) { item { Loading("Permissies en trackers lezen") }; return@Page }
        item { Head("Wie heeft toegang") }
        item { NeonCard { d.perms.forEach { (t, l) -> RowItem(t, "${l.size} apps", Icons.Rounded.Key, if (l.isEmpty()) Neon.dim else Neon.warn) { open = if (open == t) null else t }; if (open == t) l.forEach { (p, n) -> RowItem("   $n") { nav("app/$p") } } } } }
        item { Head("Ingebouwde trackers") }
        item { NeonCard { Body("Gevonden aan de hand van bekende onderdelen in de app. Bibliotheken zonder eigen onderdeel zie je hier niet."); if (d.track.isEmpty()) Body("Niets gevonden."); d.track.forEach { (p, n, t) -> RowItem(n, t.joinToString(), Icons.Rounded.TrackChanges, Neon.bad) { nav("app/$p") } } } }
        item { NeonCard { RowItem("Privacy-instellingen van Android", "Recent gebruik van camera, microfoon en locatie", Icons.Rounded.PrivacyTip) { c.openSettings("android.intent.action.REVIEW_PERMISSION_USAGE", Settings.ACTION_PRIVACY_SETTINGS) } } }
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
        Box(Modifier.fillMaxSize().background(colors[color]).clickable(onClickLabel = "Volgende kleur") { color = if (color == colors.lastIndex) -1 else color + 1 })
    }
    Page("Hardwaretest") {
        item {
            NeonCard {
                RowItem("Dode pixels", "Vijf effen kleuren; tik voor de volgende", Icons.Rounded.Palette) { color = 0 }
                RowItem("Aanraking en beeldtijden", "Meetpunten, vingers en frame-tijd", Icons.Rounded.TouchApp) { nav("latency") }
                RowItem("Luidspreker", "Speelt een toon van één seconde", Icons.Rounded.VolumeUp) { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80).apply { startTone(ToneGenerator.TONE_DTMF_5, 1000); android.os.Handler(c.mainLooper).postDelayed({ release() }, 1200) } } }
                RowItem("Trilmotor", "Trilt een halve seconde", Icons.Rounded.Vibration) { @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java).let { if (it.hasVibrator()) it.vibrate(VibrationEffect.createOneShot(500, 200)) else c.toast("Geen trilmotor gevonden") } }
            }
        }
        item { Head("Sensoren, live") }
        item { NeonCard { if (values.isEmpty()) Body("Wachten op metingen.") else values.toSortedMap().forEach { (k, v) -> KeyValue(k, v) } } }
        item { Body("Dit toestel heeft ${remember { sm.getSensorList(Sensor.TYPE_ALL).size }} sensoren.") }
    }
}
