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
        item { NeonCard(onClick = { nav("presets") }) { RowItem("Prestatiepresets", "Ultimate, Gaming, Esports en meer", Icons.Rounded.Bolt) } }
        val s = snap
        if (s == null) { item { Loading("Meten") }; return@Page }
        item {
            NeonCard {
                Title("Werkgeheugen: ${s.ramUsedPct}% in gebruik")
                Spacer(Modifier.height(10.dp))
                LineChart(ram.toList(), min = 0f, max = 100f, color = a.second, desc = "RAM-gebruik van de laatste anderhalve minuut")
                KeyValue("Beschikbaar", "${s.ramAvail.asBytes()} van ${s.ramTotal.asBytes()}")
                Body("Android vult RAM bewust met apps die je weer kunt openen. Leegmaken maakt een telefoon niet sneller.")
            }
        }
        item {
            NeonCard {
                Title("Processor")
                KeyValue("Chip", DeviceInfo.soc)
                KeyValue("Belasting", s.cpuLoad?.let { "$it%" } ?: "Vereist Shizuku of root")
                s.coreMhz.forEachIndexed { i, m ->
                    val max = s.coreMaxMhz[i]
                    if (max > 0) { Row(Modifier.padding(top = 6.dp)) { Text("Kern ${i + 1}", Modifier.weight(1f), color = Neon.dim); Text("$m / $max MHz", color = Neon.text) }; Bar(m.toFloat() / max) }
                }
                if (s.coreMaxMhz.all { it == 0 }) Body("Dit toestel geeft geen kloksnelheden vrij.")
            }
        }
        item {
            NeonCard {
                Title("GPU")
                gpu?.let { KeyValue("Model", it.renderer); KeyValue("Fabrikant", it.vendor); KeyValue("OpenGL ES", it.gles); KeyValue("Vulkan", it.vulkan ?: "Niet beschikbaar") } ?: Body("Geen GPU-gegevens beschikbaar.")
            }
        }
        item { NeonCard { Title("Temperatuur"); KeyValue("Batterij", "${s.battery.tempC} °C"); KeyValue("Thermische status", DeviceInfo.thermalLabel(s.thermal)); if (RedMagic.detected) GhostButton("Ventilator regelen") { nav("redmagic") } } }
        item { AccessCard(Access.USAGE, tick) }
        apps?.let { list ->
            val top = list.filter { it.weekMs > 60_000 }.sortedByDescending { it.weekMs }.take(8)
            if (top.isNotEmpty()) { item { Head("Meest gebruikt, 7 dagen") }; item { NeonCard { top.forEach { r -> RowItem(r.label, r.weekMs.asDuration()) { nav("app/${r.pkg}") } } } } }
            val boot = list.filter { it.bootStart && !it.system }
            item { Head("Start mee met Android (${boot.size})") }
            item {
                NeonCard {
                    Body("Deze apps vragen om te starten na een herstart. Beperk ze via hun batterij-instellingen.")
                    boot.forEach { r -> RowItem(r.label, "Batterij-instellingen openen") { AppsRepo.openInfo(r.pkg) } }
                }
            }
        }
        item {
            NeonCard {
                RowItem("Actieve diensten", "Ontwikkelaarsopties van Android", Icons.Rounded.Memory) {
                    if (!c.openFirst(component("com.android.settings", "com.android.settings.Settings\$DevRunningServicesActivity"), Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                        c.toast("Zet eerst ontwikkelaarsopties aan")
                }
                RowItem("Benchmark", "Prestaties meten", Icons.Rounded.Timer) { nav("benchmark") }
            }
        }
    }
}

@Composable
fun RedMagicScreen() {
    val scope = rememberCoroutineScope()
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
        if (!RedMagic.detected) item { NeonCard { Body("Dit is geen REDMAGIC-toestel. Ventilatorregeling werkt hier niet; de overige presets staan bij Presets.") } }
        item {
            NeonCard(glow = true) {
                Title(RedMagic.name)
                KeyValue("Scherm nu", "%.0f Hz".format(hz)); KeyValue("Maximaal", "${SystemControl.maxRefresh} Hz")
                KeyValue("Ventilator", fan?.let { Knob.FAN.format(it) } ?: "Niet uit te lezen"); KeyValue("Modus", shell.label)
            }
        }
        if (!shell.shizukuGranted && !shell.rootGranted) item { AccessCard(Access.SHELL, 0) }
        if (last.isNotEmpty()) item { NeonCard { last.forEach { OutcomeRow(it) } } }
        item { Head("Presets voor jouw toestel") }
        items(Presets.redmagic, { it.id }) { p ->
            NeonCard { Title(p.name); Body(p.desc, Modifier.padding(vertical = 6.dp)); NeonButton("Toepassen", Modifier.fillMaxWidth(), !busy) { run { PresetEngine.apply(p) } } }
        }
        item { NeonCard { Title("Ventilator"); Body("Direct regelen lukt meestal alleen met root. Anders zet je hem aan in Game Space.", Modifier.padding(vertical = 6.dp)); Chips(Knob.FAN.range, fan, { if (it == 0) "Uit" else "$it" }) { v -> run { listOf(PresetEngine.applyOne(Knob.FAN, v)) } } } }
        item { NeonCard { Title("Verversingssnelheid"); Spacer(Modifier.height(6.dp)); Chips(Knob.REFRESH.range, null, { Knob.REFRESH.format(it) }) { v -> run { listOf(PresetEngine.applyOne(Knob.REFRESH, v)) } }; Body("Kijk bij Scherm nu of het toestel meegaat. REDMAGIC OS kan per app een eigen snelheid kiezen.", Modifier.padding(top = 6.dp)) } }
        item {
            NeonCard {
                RowItem("Schermsnelheid van REDMAGIC OS", "Officiële scherminstellingen", Icons.Rounded.Monitor) { c.openSettings(android.provider.Settings.ACTION_DISPLAY_SETTINGS) }
                RowItem("Toestelgegevens delen", "Lijst met REDMAGIC-instellingen, alleen lezen; vereist Shizuku of root", Icons.Rounded.Share) {
                    if (!Shell.ready) nav("advanced") else scope.launch {
                        val t = RedMagic.vendorReport()
                        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Toestelgegevens"))
                    }
                }
            }
        }
    }
}

