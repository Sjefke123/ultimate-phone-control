package com.ultimate.phonecontrol.performance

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun PerformanceScreen() {
    val tick = rememberResumeTick()
    val nav = LocalNav.current
    val c = LocalContext.current
    val a = LocalAccent.current
    val snap by remember { DeviceInfo.live(1500) }.collectAsStateWithLifecycle(null)
    val ram = remember { mutableStateListOf<Float>() }
    LaunchedEffect(snap) { snap?.let { ram += it.ramUsedPct.toFloat(); if (ram.size > 60) ram.removeAt(0) } }
    val gpu by produceState<DeviceInfo.Gpu?>(null) { value = withContext(Dispatchers.IO) { DeviceInfo.gpu() } }
    val apps by produceState<List<AppRow>?>(null, tick) { value = AppsRepo.load() }
    var memTick by remember { mutableIntStateOf(0) }
    val mem by produceState<List<MemApp>?>(null, tick, memTick) { value = Memory.apps() }
    var closed by remember { mutableStateOf<Outcome?>(null) }
    var closing by remember { mutableStateOf(false) }
    Page(tr(S.performance)) {
        item { NeonCard(onClick = { nav("presets") }) { RowItem(tr(S.performance_presets), tr(S.ultimate_gaming_esports_and_more), Icons.Rounded.Bolt) } }
        val s = snap
        if (s == null) { item { Loading(tr(S.measuring)) }; return@Page }
        item {
            NeonCard {
                Title(tr(S.memory_in_use, s.ramUsedPct))
                Spacer(Modifier.height(10.dp))
                LineChart(ram.toList(), min = 0f, max = 100f, color = a.second, desc = tr(S.ram_usage_over_the_last_minute))
                KeyValue(tr(S.available), tr(S.of, s.ramAvail.asBytes(), s.ramTotal.asBytes()))
                Body(tr(S.android_deliberately_fills_ram_with_apps))
            }
        }
        item {
            NeonCard {
                Title(tr(S.memory_per_app))
                Body(if (mem == null) tr(S.requires_shizuku_or_root) else tr(S.memory_per_app_note))
                mem?.take(8)?.forEach { m -> RowItem(m.label, m.bytes.asBytes(), if (m.locked) Icons.Rounded.Shield else Icons.Rounded.Memory) { nav("app/${m.pkg}") } }
                closed?.let { OutcomeRow(it) }
                GhostButton(tr(if (closing) S.measuring else S.close_background_apps), Modifier.fillMaxWidth(), enabled = !closing) {
                    closing = true
                    Core.actions.launch { try { closed = Memory.closeBackground() } finally { closing = false; memTick++ } }
                }
            }
        }
        item {
            NeonCard {
                Title(tr(S.processor))
                KeyValue(tr(S.chip), DeviceInfo.soc)
                KeyValue(tr(S.load), s.cpuLoad?.let { "$it%" } ?: tr(S.requires_shizuku_or_root))
                s.coreMhz.forEachIndexed { i, m ->
                    val max = s.coreMaxMhz[i]
                    if (max > 0) { Row(Modifier.padding(top = 6.dp)) { Text(tr(S.core, i + 1), Modifier.weight(1f), color = Neon.dim); Text(tr(S.mhz_2, m, max), color = Neon.text) }; Bar(m.toFloat() / max) }
                }
                if (s.coreMaxMhz.all { it == 0 }) Body(tr(S.this_device_does_not_expose_clock))
            }
        }
        item {
            NeonCard {
                Title("GPU")
                gpu?.let { KeyValue(tr(S.model), it.renderer); KeyValue(tr(S.manufacturer), it.vendor); KeyValue(tr(S.opengl_es), it.gles); KeyValue("Vulkan", it.vulkan ?: tr(S.not_available)) } ?: Body(tr(S.no_gpu_data_available))
            }
        }
        item { NeonCard { Title(tr(S.temperature)); KeyValue(tr(S.battery), "${s.battery.tempC} °C"); KeyValue(tr(S.thermal_status), DeviceInfo.thermalLabel(s.thermal)); if (RedMagic.detected) GhostButton(tr(S.control_the_fan)) { nav("redmagic") } } }
        listOf(Access.USAGE).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        apps?.let { list ->
            val top = list.filter { it.weekMs > 60_000 }.sortedByDescending { it.weekMs }.take(8)
            if (top.isNotEmpty()) { item { Head(tr(S.most_used_7_days)) }; item { NeonCard { top.forEach { r -> RowItem(r.label, r.weekMs.asDuration()) { nav("app/${r.pkg}") } } } } }
            val boot = list.filter { it.bootStart && !it.system }
            item { Head(tr(S.starts_with_android, boot.size)) }
            item {
                NeonCard {
                    Body(tr(S.these_apps_ask_to_start_after))
                    boot.forEach { r -> RowItem(r.label, tr(S.open_battery_settings)) { AppsRepo.openInfo(r.pkg) } }
                }
            }
        }
        item {
            NeonCard {
                RowItem(tr(S.active_services), tr(S.android_developer_options), Icons.Rounded.Memory) {
                    if (!c.openFirst(component("com.android.settings", "com.android.settings.Settings\$DevRunningServicesActivity"), Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                        c.toast(tr(S.turn_on_developer_options_first))
                }
                RowItem(tr(S.benchmark), tr(S.measure_performance), Icons.Rounded.Timer) { nav("benchmark") }
            }
        }
    }
}

@Composable
fun RedMagicScreen() {
    val scope = Core.actions
    val c = LocalContext.current
    val nav = LocalNav.current
    val shell by Shell.state.collectAsStateWithLifecycle()
    var fan by remember { mutableStateOf<Int?>(null) }
    var last by remember { mutableStateOf<List<Outcome>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val hz by remember { DeviceInfo.refreshRate() }.collectAsStateWithLifecycle(0f)
    val apply = rememberPresetApply()
    LaunchedEffect(shell, last) { fan = RedMagic.fanLevel() }
    fun run(block: suspend () -> List<Outcome>) { busy = true; scope.launch { last = block(); busy = false } }
    Page("REDMAGIC") {
        if (!RedMagic.detected) item { NeonCard { Body(tr(S.this_is_not_a_redmagic_device)) } }
        item {
            NeonCard(glow = true) {
                Title(RedMagic.name)
                KeyValue(tr(S.display_now), tr(S.hz_3, hz)); KeyValue(tr(S.maximum), tr(S.hz_2, SystemControl.maxRefresh))
                KeyValue(tr(S.fan), fan?.let { Knob.FAN.format(it) } ?: tr(S.cannot_be_read)); KeyValue(tr(S.mode), shell.label)
            }
        }
        if (!shell.shizukuGranted && !shell.rootGranted) item { AccessCard(Access.SHELL, 0) }
        if (last.isNotEmpty()) item { NeonCard { last.forEach { OutcomeRow(it) } } }
        item { Head(tr(S.presets_for_your_device)) }
        items(Presets.redmagic, { it.id }) { p ->
            NeonCard { Title(p.name); Body(p.desc, Modifier.padding(vertical = 6.dp)); NeonButton(tr(S.apply), Modifier.fillMaxWidth(), !busy) { apply(p) } }
        }
        item { NeonCard { Title(tr(S.fan)); Body(tr(S.direct_control_usually_only_works_with), Modifier.padding(vertical = 6.dp)); Chips(Knob.FAN.range, fan, { if (it == 0) tr(S.off) else "$it" }) { v -> run { listOf(PresetEngine.applyOne(Knob.FAN, v)) } } } }
        item { NeonCard { Title(tr(S.refresh_rate)); Spacer(Modifier.height(6.dp)); Chips(Knob.REFRESH.range, null, { Knob.REFRESH.format(it) }) { v -> run { listOf(PresetEngine.applyOne(Knob.REFRESH, v)) } }; Body(tr(S.check_display_now_to_see_whether), Modifier.padding(top = 6.dp)) } }
        item {
            NeonCard {
                RowItem(tr(S.redmagic_os_refresh_rate), tr(S.official_display_settings), Icons.Rounded.Monitor) { c.openSettings(android.provider.Settings.ACTION_DISPLAY_SETTINGS) }
                RowItem(tr(S.share_device_data), tr(S.list_of_redmagic_settings_read_only), Icons.Rounded.Share) {
                    if (!Shell.ready) nav("advanced") else scope.launch {
                        val t = RedMagic.vendorReport()
                        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), tr(S.device_data)))
                    }
                }
            }
        }
    }
}

