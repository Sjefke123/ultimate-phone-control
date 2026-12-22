package com.ultimate.phonecontrol.gaming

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
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun GamingScreen() {
    val c = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val tick = rememberResumeTick()
    val live by GameService.live.collectAsStateWithLifecycle()
    val watching by GameService.watching.collectAsStateWithLifecycle()
    val entries by Core.db.dao().games().collectAsStateWithLifecycle(emptyList())
    val sessions by Core.db.dao().sessions().collectAsStateWithLifecycle(emptyList())
    val apps by produceState<List<AppRow>?>(null, tick) { value = AppsRepo.load() }
    var edit by remember { mutableStateOf<GameEntry?>(null) }
    var add by remember { mutableStateOf(false) }
    val games = remember(apps, entries) { apps.orEmpty().filter { r -> val e = entries.find { it.pkg == r.pkg }; r.launchable && (if (e != null) !e.hidden else r.game) } }
    fun label(p: String) = apps?.find { it.pkg == p }?.label ?: p
    edit?.let { e -> GameDialog(label(e.pkg), e) { edit = null } }
    if (add) AlertDialog({ add = false }, containerColor = Color(0xFF0A100E), title = { Text("App toevoegen als game", color = Neon.text) }, confirmButton = { TextButton({ add = false }) { Text("Sluiten") } }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
            items(apps.orEmpty().filter { r -> r.launchable && r.pkg != c.packageName && games.none { it.pkg == r.pkg } }, { it.pkg }) { r -> RowItem(r.label) { scope.launch { Core.db.dao().put(GameEntry(r.pkg)) }; add = false } }
        }
    })
    Page("Gaming Hub", back = false, actions = { IconButton({ add = true }) { Icon(Icons.Rounded.Add, "Game toevoegen", tint = LocalAccent.current.main) } }) {
        live?.let { s ->
            item {
                NeonCard(glow = true) {
                    Title("Bezig: ${label(s.pkg)}")
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween) {
                        Gauge(s.fps?.let { (it.fps * 100 / SystemControl.maxRefresh).coerceAtMost(100) }, "FPS", size = 80.dp, center = s.fps?.fps?.toString() ?: "n.v.t.")
                        Gauge((s.tempC * 2).toInt().coerceIn(0, 100), "Temperatuur", size = 80.dp, center = "%.0f°".format(s.tempC), color = if (s.tempC >= 42) Neon.bad else Neon.warn)
                        Gauge(s.ramPct, "RAM", size = 80.dp, color = LocalAccent.current.second)
                    }
                    s.fps?.let { KeyValue("Beeldtijd, gemiddeld", "%.1f ms".format(it.avgMs)); KeyValue("Beeldtijd, traagste 1%", "%.1f ms".format(it.p99Ms)); KeyValue("Haperingen", "${it.jankPct}%") }
                        ?: Body(if (Shell.ready) "Deze game geeft geen beeldtijden vrij." else "Fps en beeldtijden van andere apps vereisen Shizuku of root.")
                    s.pingMs?.let { KeyValue("Netwerkvertraging", "%.0f ms".format(it)) }
                    GhostButton("Sessie stoppen", Modifier.fillMaxWidth().padding(top = 8.dp)) { GameService.stop(c) }
                }
            }
        }
        item { AccessCard(Access.USAGE, tick) }
        item { AccessCard(Access.OVERLAY, tick) }
        item { AccessCard(Access.DND, tick) }
        item {
            NeonCard {
                Toggle("Games automatisch herkennen", "Past het profiel toe zodra je een game opent. Toont een vaste melding en verbruikt iets batterij.", watching, Access.USAGE.granted() || watching) { if (it) GameService.watch(c) else GameService.stop(c) }
                val hub = remember { DeviceProfiles.gameHub() }
                if (hub != null) RowItem("Game Space van ${DeviceProfiles.current.name}", "Officiële game-app openen", Icons.Rounded.SportsEsports) { c.openFirst(hub) }
                else if (DeviceProfiles.current.gamePackages.isNotEmpty()) Body("De game-app van ${DeviceProfiles.current.name} is niet als aparte app te openen. ${DeviceProfiles.current.tips.first()}")
                RowItem("Invoer en vertraging testen", "Aanraaksnelheid, beeldtijden en netwerk", Icons.Rounded.TouchApp) { nav("latency") }
                RowItem("Gamingpresets", "Competitive, Ultimate en meer", Icons.Rounded.Tune) { nav("presets/${if (RedMagic.detected) "REDMAGIC" else "PERFORMANCE"}") }
            }
        }
        item { Head("Games (${games.size})") }
        if (apps == null) item { Loading("Games zoeken") }
        else if (games.isEmpty()) item { NeonCard { Body("Geen games gevonden. Voeg er zelf een toe met het plusteken.") } }
        items(games, { it.pkg }) { g ->
            val e = entries.find { it.pkg == g.pkg } ?: GameEntry(g.pkg)
            NeonCard {
                val p by produceState("", e.presetId) { value = if (e.presetId.isEmpty()) "Geen preset" else PresetEngine.find(e.presetId)?.name ?: "Geen preset" }
                RowItem(g.label, "$p · ${g.weekMs.asDuration()} in 7 dagen", Icons.Rounded.SportsEsports, trailing = { IconButton({ edit = e }) { Icon(Icons.Rounded.Settings, "Profiel van ${g.label}", tint = Neon.dim) } })
                NeonButton("Spelen", Modifier.fillMaxWidth(), icon = Icons.Rounded.PlayArrow) { GameService.play(c, g.pkg); if (!AppsRepo.launch(g.pkg)) c.toast("Deze game kan niet worden geopend") }
            }
        }
        if (sessions.isNotEmpty()) {
            item { Head("Sessies") }
            items(sessions.take(30), { it.id }) { s ->
                NeonCard {
                    Title(label(s.pkg)); Body("${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.start))}, ${s.durationMs.asDuration()}")
                    KeyValue("Gemiddeld / laagste 1%", if (s.avgFps > 0) "${s.avgFps} / ${s.low1Fps} fps" else "Niet gemeten")
                    if (s.p99Ms > 0) KeyValue("Beeldtijd, traagste 1%", "%.1f ms".format(s.p99Ms))
                    KeyValue("Batterij / max. temperatuur", "${s.batteryUsed}% / ${s.maxTempC} °C")
                    if (s.pingMs > 0) KeyValue("Netwerkvertraging", "%.0f ms".format(s.pingMs))
                }
            }
        }
    }
}

@Composable
private fun GameDialog(name: String, e0: GameEntry, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var e by remember { mutableStateOf(e0) }
    AlertDialog(close, containerColor = Color(0xFF0A100E), title = { Text(name, color = Neon.text) },
        confirmButton = { TextButton({ scope.launch { Core.db.dao().put(e) }; close() }) { Text("Opslaan") } },
        dismissButton = { TextButton({ scope.launch { Core.db.dao().put(e.copy(hidden = true)) }; close() }) { Text("Geen game", color = Neon.bad) } },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item { Toggle("Overlay tonen", "Fps, temperatuur, batterij en netwerk", e.overlay) { e = e.copy(overlay = it) } }
                item { RowItem("Geen preset", trailing = { RadioButton(e.presetId.isEmpty(), null) }) { e = e.copy(presetId = "") } }
                items((if (RedMagic.detected) Presets.redmagic else emptyList<Preset>()) + Presets.performance, { it.id }) { p -> RowItem(p.name, trailing = { RadioButton(e.presetId == p.id, null) }) { e = e.copy(presetId = p.id) } }
            }
        })
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LatencyScreen() {
    val scope = rememberCoroutineScope()
    val times = remember { mutableStateListOf<Float>() }
    val delays = remember { mutableStateListOf<Float>() }
    var points by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var maxFingers by remember { mutableIntStateOf(0) }
    var last by remember { mutableLongStateOf(0L) }
    val frames = remember { mutableStateListOf<Float>() }
    var measuring by remember { mutableStateOf(false) }
    var net by remember { mutableStateOf<NetStats?>(null) }
    var netBusy by remember { mutableStateOf(false) }
    val a = LocalAccent.current
    Page("Invoer en vertraging") {
        item { Head("Aanraking") }
        item {
            NeonCard {
                Body("Beweeg je vinger snel over het vlak. De app telt elk meetpunt dat Android doorgeeft.")
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(220.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF07100C)).pointerInteropFilter { e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) { last = 0; times.clear(); delays.clear() }
                    delays += (android.os.SystemClock.uptimeMillis() - e.eventTime).toFloat(); if (delays.size > 400) delays.removeAt(0)
                    if (e.actionMasked == MotionEvent.ACTION_MOVE) for (i in 0..e.historySize) {
                        val t = if (i < e.historySize) e.getHistoricalEventTime(i) else e.eventTime
                        if (last > 0 && t > last) { times += (t - last).toFloat(); if (times.size > 800) times.removeAt(0) }
                        last = t
                    }
                    points = if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) emptyList() else List(e.pointerCount) { Offset(e.getX(it), e.getY(it)) }
                    maxFingers = maxOf(maxFingers, e.pointerCount)
                    true
                }) { Canvas(Modifier.fillMaxSize()) { points.forEach { drawCircle(a.main.copy(alpha = .25f), 48.dp.toPx(), it); drawCircle(a.main, 10.dp.toPx(), it) } } }
                KeyValue("Meetpunten per seconde", if (times.size < 20) "Nog te weinig data" else "%.0f Hz".format(1000 / times.average()))
                KeyValue("Van scherm tot app", if (delays.size < 5) "Nog te weinig data" else "%.1f ms gemiddeld".format(delays.average()))
                KeyValue("Vingers tegelijk", "$maxFingers")
                Body("Dit is het softwaredeel. De vertraging van het paneel zelf is alleen met een hogesnelheidscamera te meten.")
            }
        }
        item { Head("Beeldtijden") }
        item {
            NeonCard {
                Body("Meet vijf seconden hoe gelijkmatig dit scherm beelden toont.")
                if (frames.size > 10) {
                    LineChart(frames.toList(), Modifier.padding(top = 10.dp), min = 0f, max = maxOf(34f, frames.max()), desc = "Tijd per beeld in milliseconden")
                    KeyValue("Gemiddeld", "%.2f ms (%.0f Hz)".format(frames.average(), 1000 / frames.average()))
                    KeyValue("Traagste 1%", "%.1f ms".format(frames.sorted()[(frames.size * .99f).toInt().coerceAtMost(frames.size - 1)]))
                }
                NeonButton(if (measuring) "Bezig" else "Beeldtijden meten", Modifier.fillMaxWidth().padding(top = 10.dp), !measuring) {
                    measuring = true
                    scope.launch {
                        val buf = ArrayList<Float>(); var prev = 0L; val end = System.nanoTime() + 5_000_000_000
                        while (System.nanoTime() < end) withFrameNanos { t -> if (prev > 0) buf += (t - prev) / 1e6f; prev = t }
                        frames.clear(); frames += buf; measuring = false
                    }
                }
            }
        }
        item { Head("Netwerk") }
        item {
            NeonCard {
                Body("Twintig verbindingen met 1.1.1.1. Een gameserver kan verder weg staan.")
                net?.let { KeyValue("Vertraging", "%.0f ms".format(it.avgMs)); KeyValue("Schommeling", "%.1f ms".format(it.jitterMs)); KeyValue("Mislukt", "${it.lossPct}%") }
                NeonButton(if (netBusy) "Bezig" else "Netwerk meten", Modifier.fillMaxWidth().padding(top = 10.dp), !netBusy) {
                    netBusy = true
                    scope.launch { net = withContext(Dispatchers.IO) { NetProbe.stats(List(20) { NetProbe.rtt().also { delay(100) } }) } ?: NetStats(0f, 0f, 100, 20); netBusy = false }
                }
            }
        }
    }
}
