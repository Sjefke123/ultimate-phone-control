package com.ultimate.phonecontrol.performance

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
    Page("Performance") {
        item { NeonCard(onClick = { nav("presets") }) { RowItem("Performance presets", "Ultimate, Gaming, Esports and more", Icons.Rounded.Bolt) } }
        val s = snap
        if (s == null) { item { Loading("Measuring") }; return@Page }
        item {
            NeonCard {
                Title("Memory: ${s.ramUsedPct}% in use")
                Spacer(Modifier.height(10.dp))
                LineChart(ram.toList(), min = 0f, max = 100f, color = a.second, desc = "RAM usage over the last minute and a half")
                KeyValue("Available", "${s.ramAvail.asBytes()} of ${s.ramTotal.asBytes()}")
                Body("Android deliberately fills RAM with apps you may reopen. Emptying it does not make a phone faster.")
            }
        }
        item {
            NeonCard {
                Title("Processor")
                KeyValue("Chip", DeviceInfo.soc)
                KeyValue("Load", s.cpuLoad?.let { "$it%" } ?: "Requires Shizuku or root")
                s.coreMhz.forEachIndexed { i, m ->
                    val max = s.coreMaxMhz[i]
                    if (max > 0) { Row(Modifier.padding(top = 6.dp)) { Text("Core ${i + 1}", Modifier.weight(1f), color = Neon.dim); Text("$m / $max MHz", color = Neon.text) }; Bar(m.toFloat() / max) }
                }
                if (s.coreMaxMhz.all { it == 0 }) Body("This device does not expose clock speeds.")
            }
        }
        item {
            NeonCard {
                Title("GPU")
                gpu?.let { KeyValue("Model", it.renderer); KeyValue("Manufacturer", it.vendor); KeyValue("OpenGL ES", it.gles); KeyValue("Vulkan", it.vulkan ?: "Not available") } ?: Body("No GPU data available.")
            }
        }
        item { NeonCard { Title("Temperature"); KeyValue("Battery", "${s.battery.tempC} °C"); KeyValue("Thermal status", DeviceInfo.thermalLabel(s.thermal)); if (RedMagic.detected) GhostButton("Control the fan") { nav("redmagic") } } }
        listOf(Access.USAGE).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        apps?.let { list ->
            val top = list.filter { it.weekMs > 60_000 }.sortedByDescending { it.weekMs }.take(8)
            if (top.isNotEmpty()) { item { Head("Most used, 7 days") }; item { NeonCard { top.forEach { r -> RowItem(r.label, r.weekMs.asDuration()) { nav("app/${r.pkg}") } } } } }
            val boot = list.filter { it.bootStart && !it.system }
            item { Head("Starts with Android (${boot.size})") }
            item {
                NeonCard {
                    Body("These apps ask to start after a reboot. Restrict them through their battery settings.")
                    boot.forEach { r -> RowItem(r.label, "Open battery settings") { AppsRepo.openInfo(r.pkg) } }
                }
            }
        }
        item {
            NeonCard {
                RowItem("Active services", "Android Developer options", Icons.Rounded.Memory) {
                    if (!c.openFirst(component("com.android.settings", "com.android.settings.Settings\$DevRunningServicesActivity"), Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                        c.toast("Turn on Developer options first")
                }
                RowItem("Benchmark", "Measure performance", Icons.Rounded.Timer) { nav("benchmark") }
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
    val hz by produceState(0f) { while (true) { value = DeviceInfo.snapshot(false).refreshHz; delay(1000) } }
    LaunchedEffect(shell, last) { fan = RedMagic.fanLevel() }
    fun run(block: suspend () -> List<Outcome>) { busy = true; scope.launch { last = block(); busy = false } }
    Page("REDMAGIC") {
        if (!RedMagic.detected) item { NeonCard { Body("This is not a REDMAGIC device. Fan control does not work here; the other presets are under Presets.") } }
        item {
            NeonCard(glow = true) {
                Title(RedMagic.name)
                KeyValue("Display now", "%.0f Hz".format(hz)); KeyValue("Maximum", "${SystemControl.maxRefresh} Hz")
                KeyValue("Fan", fan?.let { Knob.FAN.format(it) } ?: "Cannot be read"); KeyValue("Mode", shell.label)
            }
        }
        if (!shell.shizukuGranted && !shell.rootGranted) item { AccessCard(Access.SHELL, 0) }
        if (last.isNotEmpty()) item { NeonCard { last.forEach { OutcomeRow(it) } } }
        item { Head("Presets for your device") }
        items(Presets.redmagic, { it.id }) { p ->
            NeonCard { Title(p.name); Body(p.desc, Modifier.padding(vertical = 6.dp)); NeonButton("Apply", Modifier.fillMaxWidth(), !busy) { run { PresetEngine.apply(p) } } }
        }
        item { NeonCard { Title("Fan"); Body("Direct control usually only works with root. Otherwise turn it on in Game Space.", Modifier.padding(vertical = 6.dp)); Chips(Knob.FAN.range, fan, { if (it == 0) "Off" else "$it" }) { v -> run { listOf(PresetEngine.applyOne(Knob.FAN, v)) } } } }
        item { NeonCard { Title("Refresh rate"); Spacer(Modifier.height(6.dp)); Chips(Knob.REFRESH.range, null, { Knob.REFRESH.format(it) }) { v -> run { listOf(PresetEngine.applyOne(Knob.REFRESH, v)) } }; Body("Check Display now to see whether the device follows. REDMAGIC OS can choose its own rate per app.", Modifier.padding(top = 6.dp)) } }
        item {
            NeonCard {
                RowItem("REDMAGIC OS refresh rate", "Official display settings", Icons.Rounded.Monitor) { c.openSettings(android.provider.Settings.ACTION_DISPLAY_SETTINGS) }
                RowItem("Share device data", "List of REDMAGIC settings, read only; requires Shizuku or root", Icons.Rounded.Share) {
                    if (!Shell.ready) nav("advanced") else scope.launch {
                        val t = RedMagic.vendorReport()
                        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Device data"))
                    }
                }
            }
        }
    }
}

