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
    val scope = Core.actions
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
    if (add) AlertDialog({ add = false }, containerColor = Color(0xFF0A100E), title = { Text("Add app as game", color = Neon.text) }, confirmButton = { TextButton({ add = false }) { Text("Close") } }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
            items(apps.orEmpty().filter { r -> r.launchable && r.pkg != c.packageName && games.none { it.pkg == r.pkg } }, { it.pkg }) { r -> RowItem(r.label) { scope.launch { Core.db.dao().put(GameEntry(r.pkg)) }; add = false } }
        }
    })
    Page("Gaming Hub", back = false, actions = { IconButton({ add = true }) { Icon(Icons.Rounded.Add, "Add game", tint = LocalAccent.current.main) } }) {
        live?.let { s ->
            item {
                NeonCard(glow = true) {
                    Title("Playing: ${label(s.pkg)}")
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween) {
                        Gauge(s.fps?.let { (it.fps * 100 / SystemControl.maxRefresh).coerceAtMost(100) }, "FPS", size = 80.dp, center = s.fps?.fps?.toString() ?: "n/a")
                        Gauge((s.tempC * 2).toInt().coerceIn(0, 100), "Temperature", size = 80.dp, center = "%.0f°".format(s.tempC), color = if (s.tempC >= 42) Neon.bad else Neon.warn)
                        Gauge(s.ramPct, "RAM", size = 80.dp, color = LocalAccent.current.second)
                    }
                    s.fps?.let { KeyValue("Frame time, average", "%.1f ms".format(it.avgMs)); KeyValue("Frame time, slowest 1%", "%.1f ms".format(it.p99Ms)); KeyValue("Stutters", "${it.jankPct}%") }
                        ?: Body(if (Shell.ready) "This game does not expose frame times." else "Fps and frame times of other apps require Shizuku or root.")
                    s.pingMs?.let { KeyValue("Network latency", "%.0f ms".format(it)) }
                    GhostButton("Stop session", Modifier.fillMaxWidth().padding(top = 8.dp)) { GameService.stop(c) }
                }
            }
        }
        listOf(Access.USAGE, Access.OVERLAY, Access.DND).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item {
            NeonCard {
                Toggle("Detect games automatically", "Applies the profile when you open a game, also after a restart. Shows a permanent notification; does nothing while the display is off.", watching, Access.USAGE.granted() || watching) { on ->
                    scope.launch { Core.prefs.set(Prefs.GAME_WATCH, on); if (on) GameService.watch(c) else GameService.stop(c) } }
                val hub = remember { DeviceProfiles.gameHub() }
                if (hub != null) RowItem("${DeviceProfiles.current.name} Game Space", "Open the official game app", Icons.Rounded.SportsEsports) { c.openFirst(hub) }
                else if (DeviceProfiles.current.gamePackages.isNotEmpty()) Body("The ${DeviceProfiles.current.name} game app cannot be opened separately. ${DeviceProfiles.current.tips.first()}")
                RowItem("Test input and latency", "Touch rate, frame times and network", Icons.Rounded.TouchApp) { nav("latency") }
                RowItem("Gaming presets", "Competitive, Ultimate and more", Icons.Rounded.Tune) { nav("presets/${if (RedMagic.detected) "REDMAGIC" else "PERFORMANCE"}") }
            }
        }
        item { Head("Games (${games.size})") }
        if (apps == null) item { Loading("Search for games") }
        else if (games.isEmpty()) item { NeonCard { Body("No games found. Add one yourself with the plus sign.") } }
        items(games, { it.pkg }) { g ->
            val e = entries.find { it.pkg == g.pkg } ?: GameEntry(g.pkg)
            NeonCard {
                val p by produceState("", e.presetId) { value = if (e.presetId.isEmpty()) "No preset" else PresetEngine.find(e.presetId)?.name ?: "No preset" }
                RowItem(g.label, "$p · ${g.weekMs.asDuration()} in 7 days", Icons.Rounded.SportsEsports, trailing = { IconButton({ edit = e }) { Icon(Icons.Rounded.Settings, "${g.label} profile", tint = Neon.dim) } })
                NeonButton("Play", Modifier.fillMaxWidth(), icon = Icons.Rounded.PlayArrow) { GameService.play(c, g.pkg); if (!AppsRepo.launch(g.pkg)) c.toast("This game cannot be opened") }
            }
        }
        if (sessions.isNotEmpty()) {
            item { Head("Sessions") }
            items(sessions.take(30), { it.id }) { s ->
                NeonCard {
                    Title(label(s.pkg)); Body("${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.start))}, ${s.durationMs.asDuration()}")
                    KeyValue("Average / lowest 1%", if (s.avgFps > 0) "${s.avgFps} / ${s.low1Fps} fps" else "Not measured")
                    if (s.p99Ms > 0) KeyValue("Frame time, slowest 1%", "%.1f ms".format(s.p99Ms))
                    KeyValue("Battery / max. temperature", "${s.batteryUsed}% / ${s.maxTempC} °C")
                    if (s.pingMs > 0) KeyValue("Network latency", "%.0f ms".format(s.pingMs))
                }
            }
        }
    }
}

@Composable
private fun GameDialog(name: String, e0: GameEntry, close: () -> Unit) {
    val scope = Core.actions
    var e by remember { mutableStateOf(e0) }
    AlertDialog(close, containerColor = Color(0xFF0A100E), title = { Text(name, color = Neon.text) },
        confirmButton = { TextButton({ scope.launch { Core.db.dao().put(e) }; close() }) { Text("Save") } },
        dismissButton = { TextButton({ scope.launch { Core.db.dao().put(e.copy(hidden = true)) }; close() }) { Text("Not a game", color = Neon.bad) } },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item { Toggle("Show overlay", "Fps, temperature, battery and memory", e.overlay) { e = e.copy(overlay = it) } }
                item { Toggle("Measure network latency", "One short connection every 30 seconds. Turn off for offline games to save battery.", e.ping) { e = e.copy(ping = it) } }
                item { Choice("Brightness", listOf(-1, 25, 50, 75, 100), e.brightness, { "$it%" }) { e = e.copy(brightness = it) } }
                item { Choice("Screen timeout", listOf(-1, 120, 300, 600, 1800), e.timeoutSec, { "${it / 60} min" }) { e = e.copy(timeoutSec = it) } }
                item { Choice("Do Not Disturb", listOf(-1, 1, 0), e.dnd, { if (it == 1) "On" else "Off" }) { e = e.copy(dnd = it) } }
                item { Body("These settings go back as soon as the game closes, also after a crash or restart.", Modifier.padding(vertical = 8.dp)) }
                item { Title("Preset while playing") }
                item { RowItem("No preset", trailing = { RadioButton(e.presetId.isEmpty(), null) }) { e = e.copy(presetId = "") } }
                items(listOf(Presets.profiles[3]) + (if (RedMagic.detected) Presets.redmagic else emptyList<Preset>()) + Presets.performance, { it.id }) { p -> RowItem(p.name, trailing = { RadioButton(e.presetId == p.id, null) }) { e = e.copy(presetId = p.id) } }
            }
        })
}

@Composable
private fun Choice(title: String, options: List<Int>, value: Int, label: (Int) -> String, pick: (Int) -> Unit) = Column(Modifier.padding(vertical = 6.dp)) {
    Text(title, color = Neon.text)
    Chips(options, value, { if (it < 0) "From preset" else label(it) }, pick)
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
    Page("Input and latency") {
        item { Head("Touch") }
        item {
            NeonCard {
                Body("Move your finger quickly over the area. The app counts every touch sample Android delivers.")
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
                KeyValue("Touch samples per second", if (times.size < 20) "Not enough data yet" else "%.0f Hz".format(1000 / times.average()))
                KeyValue("From screen to app", if (delays.size < 5) "Not enough data yet" else "%.1f ms average".format(delays.average()))
                KeyValue("Fingers at once", "$maxFingers")
                Body("This is the software part. The latency of the panel itself can only be measured with a high-speed camera.")
            }
        }
        item { Head("Frame times") }
        item {
            NeonCard {
                Body("Measures for five seconds how evenly this screen shows frames.")
                if (frames.size > 10) {
                    LineChart(frames.toList(), Modifier.padding(top = 10.dp), min = 0f, max = maxOf(34f, frames.max()), desc = "Time per frame in milliseconds")
                    KeyValue("Average", "%.2f ms (%.0f Hz)".format(frames.average(), 1000 / frames.average()))
                    KeyValue("Slowest 1%", "%.1f ms".format(frames.sorted()[(frames.size * .99f).toInt().coerceAtMost(frames.size - 1)]))
                }
                NeonButton(if (measuring) "Busy" else "Measure frame times", Modifier.fillMaxWidth().padding(top = 10.dp), !measuring) {
                    measuring = true
                    scope.launch {
                        val buf = ArrayList<Float>(); var prev = 0L; val end = System.nanoTime() + 5_000_000_000
                        while (System.nanoTime() < end) withFrameNanos { t -> if (prev > 0) buf += (t - prev) / 1e6f; prev = t }
                        frames.clear(); frames += buf; measuring = false
                    }
                }
            }
        }
        item { Head("Network") }
        item {
            NeonCard {
                Body("Twenty connections to 1.1.1.1. A game server may be further away.")
                net?.let { KeyValue("Latency", "%.0f ms".format(it.avgMs)); KeyValue("Jitter", "%.1f ms".format(it.jitterMs)); KeyValue("Failed", "${it.lossPct}%") }
                NeonButton(if (netBusy) "Busy" else "Measure network", Modifier.fillMaxWidth().padding(top = 10.dp), !netBusy) {
                    netBusy = true
                    scope.launch { net = withContext(Dispatchers.IO) { NetProbe.stats(List(20) { NetProbe.rtt().also { delay(100) } }) } ?: NetStats(0f, 0f, 100, 20); netBusy = false }
                }
            }
        }
    }
}
