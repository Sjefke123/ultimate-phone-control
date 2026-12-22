package com.ultimate.phonecontrol.battery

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
import android.os.Build
import android.provider.Settings
import kotlin.math.abs

@Composable
fun BatteryScreen() {
    val c = LocalContext.current
    val nav = LocalNav.current
    val a = LocalAccent.current
    val scope = rememberCoroutineScope()
    val snap by remember { DeviceInfo.live(1500) }.collectAsStateWithLifecycle(null)
    val since = remember { System.currentTimeMillis() - 86_400_000L }
    val hist by remember { Core.db.dao().samples(since) }.collectAsStateWithLifecycle(emptyList())
    val current = remember { mutableStateListOf<Float>() }
    LaunchedEffect(snap) { snap?.battery?.currentMa?.let { current += it.toFloat(); if (current.size > 60) current.removeAt(0) } }
    Page("Battery Lab") {
        val b = snap?.battery
        if (b == null) { item { Loading("Batterij lezen") }; return@Page }
        item {
            NeonCard(glow = b.charging) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(b.level, if (b.full) "Vol" else if (b.charging) "Laadt op" else "Ontlaadt", size = 116.dp, color = if (b.level <= 20) Neon.bad else a.main)
                    Spacer(Modifier.width(18.dp))
                    Column {
                        KeyValue("Temperatuur", "${b.tempC} °C"); KeyValue("Bron", b.plug)
                        b.watts?.let { KeyValue("Vermogen", "%.1f W".format(it)) }
                        b.timeToFullMs?.let { KeyValue("Vol over", it.asDuration()) }
                    }
                }
            }
        }
        item {
            NeonCard {
                Title("Stroom nu: ${b.currentMa?.let { "$it mA" } ?: "niet beschikbaar"}")
                if (current.size > 1) { Spacer(Modifier.height(8.dp)); LineChart(current.toList(), color = a.second, desc = "Stroomsterkte van de laatste minuten") }
                KeyValue("Spanning", "%.2f V".format(b.voltageMv / 1000f)); KeyValue("Technologie", b.technology)
            }
        }
        item {
            NeonCard {
                Title("Gezondheid")
                KeyValue("Status volgens Android", b.health)
                KeyValue("Laadcycli", b.cycles?.toString() ?: if (Build.VERSION.SDK_INT < 34) "Vereist Android 14" else "Niet vrijgegeven")
                KeyValue("Volle lading, schatting", b.estimatedFullMah?.let { "$it mAh" } ?: "Niet beschikbaar")
                Body("Android geeft gewone apps geen gezondheidspercentage. De schatting is lading gedeeld door percentage" + if (RedMagic.is11Air) "; je REDMAGIC 11 Air heeft volgens de fabrikant 7000 mAh." else ".")
            }
        }
        item { Head("Laatste 24 uur") }
        item {
            NeonCard {
                if (hist.size < 2) Body("De app meet elke 15 minuten. De grafiek verschijnt na twee metingen.") else {
                    LineChart(hist.map { it.level.toFloat() }, min = 0f, max = 100f, desc = "Batterijniveau over 24 uur")
                    drainPerHour(hist)?.let { KeyValue("Gemiddeld verbruik", "%.1f%% per uur".format(it)) }
                    KeyValue("Hoogste temperatuur", "${hist.maxOf { it.tempC }} °C")
                }
            }
        }
        item { Head("Batterijpresets") }
        item {
            NeonCard {
                (if (RedMagic.detected) listOf(Presets.redmagic.last()) else emptyList<Preset>()).plus(Presets.battery.filter { it.id in setOf("saver", "extreme", "standby", "emergency") }).forEach { p ->
                    RowItem(p.name, p.desc, Icons.Rounded.BatterySaver) {
                        scope.launch { val r = PresetEngine.apply(p); c.toast("${p.name}: ${r.count { it.status == Status.DONE || it.status == Status.ALREADY }} van ${r.size} instellingen staan goed") }
                    }
                }
                GhostButton("Alle batterijpresets", Modifier.fillMaxWidth()) { nav("presets/BATTERY") }
            }
        }
        item { Head("Advies") }
        item { NeonCard { advice(b, hist).forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) } } }
        item {
            NeonCard {
                RowItem("Laadherinnering", "Melding bij 80% of te hoge temperatuur", Icons.Rounded.NotificationsActive) { nav("automation") }
                RowItem("Verbruik per app", "Officieel batterijscherm", Icons.Rounded.BarChart) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
                RowItem("Batterijoptimalisatie", "Welke apps mogen in de achtergrond", Icons.Rounded.BatteryAlert) { c.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
                RowItem("Batterijbesparing", "Officieel instellingenscherm", Icons.Rounded.BatterySaver) { c.openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS) }
            }
        }
    }
}

/** Alleen aaneengesloten metingen zonder lader tellen mee. */
private fun drainPerHour(h: List<BatterySample>): Float? {
    var pct = 0; var ms = 0L
    h.zipWithNext { x, y -> if (!x.charging && !y.charging && y.level <= x.level && y.time - x.time < 3_600_000) { pct += x.level - y.level; ms += y.time - x.time } }
    return if (ms < 1_800_000) null else pct * 3_600_000f / ms
}

private fun advice(b: Battery, h: List<BatterySample>) = buildList {
    if (b.tempC >= 40) add("De batterij is ${b.tempC} °C. Warmte is de grootste oorzaak van slijtage: stop met laden of gamen.")
    if (b.charging && b.level >= 80) add("Boven 80% laadt de batterij trager en slijt hij sneller. Loskoppelen mag nu.")
    if (!b.charging && b.level <= 20) add("Kies een batterijpreset of laad het toestel op.")
    if (!b.charging && (b.currentMa?.let { abs(it) } ?: 0) > 1500) add("Het verbruik is nu hoog. Een lagere helderheid en 60 Hz helpen het meest.")
    drainPerHour(h)?.takeIf { it > 8 }?.let { add("Je verbruikt gemiddeld %.0f%% per uur. Bekijk welke apps dat veroorzaken.".format(it)) }
    if (isEmpty()) add("Geen bijzonderheden. Tussen 20% en 80% houden is het beste voor de levensduur.")
}
