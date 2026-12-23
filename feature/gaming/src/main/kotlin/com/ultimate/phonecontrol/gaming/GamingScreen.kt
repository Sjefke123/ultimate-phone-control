package com.ultimate.phonecontrol.gaming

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
    if (add) AlertDialog({ add = false }, containerColor = Color(0xFF0A100E), title = { Text(tr(S.add_app_as_game), color = Neon.text) }, confirmButton = { TextButton({ add = false }) { Text(tr(S.close)) } }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
            items(apps.orEmpty().filter { r -> r.launchable && r.pkg != c.packageName && games.none { it.pkg == r.pkg } }, { it.pkg }) { r -> RowItem(r.label) { scope.launch { Core.db.dao().put(GameEntry(r.pkg)) }; add = false } }
        }
    })
    Page(tr(S.gaming_hub), back = false, actions = { IconButton({ add = true }) { Icon(Icons.Rounded.Add, tr(S.add_game), tint = LocalAccent.current.main) } }) {
        live?.let { s ->
            item {
                NeonCard(glow = true) {
                    Title(tr(S.playing, label(s.pkg)))
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween) {
                        Gauge(s.fps?.let { (it.fps * 100 / SystemControl.maxRefresh).coerceAtMost(100) }, "FPS", size = 80.dp, center = s.fps?.fps?.toString() ?: "n/a")
                        Gauge((s.tempC * 2).toInt().coerceIn(0, 100), tr(S.temperature), size = 80.dp, center = "%.0f°".format(s.tempC), color = if (s.tempC >= 42) Neon.bad else Neon.warn)
                        Gauge(s.ramPct, "RAM", size = 80.dp, color = LocalAccent.current.second)
                    }
                    s.fps?.let { KeyValue(tr(S.frame_time_average), tr(S.ms, it.avgMs)); KeyValue(tr(S.frame_time_slowest_1), tr(S.ms, it.p99Ms)); KeyValue(tr(S.stutters), "${it.jankPct}%") }
                        ?: Body(if (Shell.ready) tr(S.this_game_does_not_expose_frame) else tr(S.fps_and_frame_times_of_other))
                    s.pingMs?.let { KeyValue(tr(S.network_latency), tr(S.ms_2, it)) }
                    GhostButton(tr(S.stop_session), Modifier.fillMaxWidth().padding(top = 8.dp)) { GameService.stop(c) }
                }
            }
        }
        listOf(Access.USAGE, Access.OVERLAY, Access.DND).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item {
            NeonCard {
                Toggle(tr(S.detect_games_automatically), tr(S.applies_the_profile_when_you_open), watching, Access.USAGE.granted() || watching) { on ->
                    scope.launch { Core.prefs.set(Prefs.GAME_WATCH, on); if (on) GameService.watch(c) else GameService.stop(c) } }
                val hub = remember { DeviceProfiles.gameHub() }
                if (hub != null) RowItem(tr(S.game_space, DeviceProfiles.current.name), tr(S.open_the_official_game_app), Icons.Rounded.SportsEsports) { c.openFirst(hub) }
                else if (DeviceProfiles.current.gamePackages.isNotEmpty()) Body(tr(S.the_game_app_cannot_be_opened, DeviceProfiles.current.name, DeviceProfiles.current.tips.first()))
                RowItem(tr(S.test_input_and_latency), tr(S.touch_rate_frame_times_and_network), Icons.Rounded.TouchApp) { nav("latency") }
                RowItem(tr(S.gaming_presets), tr(S.competitive_ultimate_and_more), Icons.Rounded.Tune) { nav("presets/${if (RedMagic.detected) "REDMAGIC" else "PERFORMANCE"}") }
            }
        }
        item { Head(tr(S.games_2, games.size)) }
        if (apps == null) item { Loading(tr(S.search_for_games)) }
        else if (games.isEmpty()) item { NeonCard { Body(tr(S.no_games_found_add_one_yourself)) } }
        items(games, { it.pkg }) { g ->
            val e = entries.find { it.pkg == g.pkg } ?: GameEntry(g.pkg)
            NeonCard {
                val p by produceState("", e.presetId) { value = if (e.presetId.isEmpty()) tr(S.no_preset) else PresetEngine.find(e.presetId)?.name ?: tr(S.no_preset) }
                RowItem(g.label, tr(S.in_7_days_2, p, g.weekMs.asDuration()), Icons.Rounded.SportsEsports, trailing = { IconButton({ edit = e }) { Icon(Icons.Rounded.Settings, tr(S.profile, g.label), tint = Neon.dim) } })
                NeonButton(tr(S.play), Modifier.fillMaxWidth(), icon = Icons.Rounded.PlayArrow) { GameService.play(c, g.pkg); if (!AppsRepo.launch(g.pkg)) c.toast(tr(S.this_game_cannot_be_opened)) }
            }
        }
        if (sessions.isNotEmpty()) {
            item { Head(tr(S.sessions)) }
            items(sessions.take(30), { it.id }) { s ->
                NeonCard {
                    Title(label(s.pkg)); Body("${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.start))}, ${s.durationMs.asDuration()}")
                    KeyValue(tr(S.average_lowest_1), if (s.avgFps > 0) tr(S.fps, s.avgFps, s.low1Fps) else tr(S.not_measured))
                    if (s.p99Ms > 0) KeyValue(tr(S.frame_time_slowest_1), tr(S.ms, s.p99Ms))
                    KeyValue(tr(S.battery_max_temperature), "${s.batteryUsed}% / ${s.maxTempC} °C")
                    if (s.pingMs > 0) KeyValue(tr(S.network_latency), tr(S.ms_2, s.pingMs))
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
        confirmButton = { TextButton({ scope.launch { Core.db.dao().put(e) }; close() }) { Text(tr(S.save)) } },
        dismissButton = { TextButton({ scope.launch { Core.db.dao().put(e.copy(hidden = true)) }; close() }) { Text(tr(S.not_a_game), color = Neon.bad) } },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item { Toggle(tr(S.show_overlay), tr(S.fps_temperature_battery_and_memory), e.overlay) { e = e.copy(overlay = it) } }
                item { Toggle(tr(S.measure_network_latency), tr(S.one_short_connection_every_30_seconds), e.ping) { e = e.copy(ping = it) } }
                item { Choice(tr(S.brightness), listOf(-1, 25, 50, 75, 100), e.brightness, { "$it%" }) { e = e.copy(brightness = it) } }
                item { Choice(tr(S.screen_timeout), listOf(-1, 120, 300, 600, 1800), e.timeoutSec, { tr(S.min, it / 60) }) { e = e.copy(timeoutSec = it) } }
                item { Choice(tr(S.do_not_disturb), listOf(-1, 1, 0), e.dnd, { if (it == 1) tr(S.on) else tr(S.off) }) { e = e.copy(dnd = it) } }
                item { Body(tr(S.these_settings_go_back_as_soon), Modifier.padding(vertical = 8.dp)) }
                item { Title(tr(S.preset_while_playing)) }
                item { RowItem(tr(S.no_preset), trailing = { RadioButton(e.presetId.isEmpty(), null) }) { e = e.copy(presetId = "") } }
                items(listOf(Presets.profiles[3]) + (if (RedMagic.detected) Presets.redmagic else emptyList<Preset>()) + Presets.performance, { it.id }) { p -> RowItem(p.name, trailing = { RadioButton(e.presetId == p.id, null) }) { e = e.copy(presetId = p.id) } }
            }
        })
}

@Composable
private fun Choice(title: String, options: List<Int>, value: Int, label: (Int) -> String, pick: (Int) -> Unit) = Column(Modifier.padding(vertical = 6.dp)) {
    Text(title, color = Neon.text)
    Chips(options, value, { if (it < 0) tr(S.from_preset) else label(it) }, pick)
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
    Page(tr(S.input_and_latency)) {
        item { Head(tr(S.touch)) }
        item {
            NeonCard {
                Body(tr(S.move_your_finger_quickly_over_the))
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
                KeyValue(tr(S.touch_samples_per_second), if (times.size < 20) tr(S.not_enough_data_yet) else tr(S.hz_3, 1000 / times.average()))
                KeyValue(tr(S.from_screen_to_app), if (delays.size < 5) tr(S.not_enough_data_yet) else tr(S.ms_average, delays.average()))
                KeyValue(tr(S.fingers_at_once), "$maxFingers")
                Body(tr(S.this_is_the_software_part_the))
            }
        }
        item { Head(tr(S.frame_times)) }
        item {
            NeonCard {
                Body(tr(S.measures_for_five_seconds_how_evenly))
                if (frames.size > 10) {
                    LineChart(frames.toList(), Modifier.padding(top = 10.dp), min = 0f, max = maxOf(34f, frames.max()), desc = tr(S.time_per_frame_in_milliseconds))
                    KeyValue(tr(S.average), tr(S.ms_hz, frames.average(), 1000 / frames.average()))
                    KeyValue(tr(S.slowest_1), tr(S.ms, frames.sorted()[(frames.size * .99f).toInt().coerceAtMost(frames.size - 1)]))
                }
                NeonButton(if (measuring) tr(S.busy) else tr(S.measure_frame_times), Modifier.fillMaxWidth().padding(top = 10.dp), !measuring) {
                    measuring = true
                    scope.launch {
                        val buf = ArrayList<Float>(); var prev = 0L; val end = System.nanoTime() + 5_000_000_000
                        while (System.nanoTime() < end) withFrameNanos { t -> if (prev > 0) buf += (t - prev) / 1e6f; prev = t }
                        frames.clear(); frames += buf; measuring = false
                    }
                }
            }
        }
        item { Head(tr(S.network)) }
        item {
            NeonCard {
                Body(tr(S.twenty_connections_to_1_1_1))
                net?.let { KeyValue(tr(S.latency), tr(S.ms_2, it.avgMs)); KeyValue(tr(S.jitter), tr(S.ms, it.jitterMs)); KeyValue(tr(S.failed), "${it.lossPct}%") }
                NeonButton(if (netBusy) tr(S.busy) else tr(S.measure_network), Modifier.fillMaxWidth().padding(top = 10.dp), !netBusy) {
                    netBusy = true
                    scope.launch { net = withContext(Dispatchers.IO) { NetProbe.stats(List(20) { NetProbe.rtt().also { delay(100) } }) } ?: NetStats(0f, 0f, 100, 20); netBusy = false }
                }
            }
        }
    }
}
