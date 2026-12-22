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
    val scope = Core.actions
    val snap by remember { DeviceInfo.live(1500) }.collectAsStateWithLifecycle(null)
    val since = remember { System.currentTimeMillis() - 86_400_000L }
    val hist by remember { Core.db.dao().samples(since) }.collectAsStateWithLifecycle(emptyList())
    val current = remember { mutableStateListOf<Float>() }
    LaunchedEffect(snap) { snap?.battery?.currentMa?.let { current += it.toFloat(); if (current.size > 60) current.removeAt(0) } }
    Page("Battery Lab") {
        val b = snap?.battery
        if (b == null) { item { Loading("Reading battery") }; return@Page }
        item {
            NeonCard(glow = b.charging) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(b.level, if (b.full) "Full" else if (b.charging) "Charging" else "Discharging", size = 116.dp, color = if (b.level <= 20) Neon.bad else a.main)
                    Spacer(Modifier.width(18.dp))
                    Column {
                        KeyValue("Temperature", "${b.tempC} °C"); KeyValue("Source", b.plug)
                        b.watts?.let { KeyValue("Power", "%.1f W".format(it)) }
                        b.timeToFullMs?.let { KeyValue("Full in", it.asDuration()) }
                    }
                }
            }
        }
        item {
            NeonCard {
                Title("Current now: ${b.currentMa?.let { "$it mA" } ?: "not available"}")
                if (current.size > 1) { Spacer(Modifier.height(8.dp)); LineChart(current.toList(), color = a.second, desc = "Current over the last few minutes") }
                KeyValue("Voltage", "%.2f V".format(b.voltageMv / 1000f)); KeyValue("Technology", b.technology)
            }
        }
        item {
            NeonCard {
                Title("Health")
                KeyValue("Status according to Android", b.health)
                KeyValue("Charge cycles", b.cycles?.toString() ?: if (Build.VERSION.SDK_INT < 34) "Requires Android 14" else "Not exposed")
                KeyValue("Full charge, estimate", b.estimatedFullMah?.let { "$it mAh" } ?: "Not available")
                Body("Android gives regular apps no health percentage. The estimate is charge divided by percentage" + if (RedMagic.is11Air) "; the manufacturer rates your REDMAGIC 11 Air at 7000 mAh." else ".")
            }
        }
        item { Head("Last 24 hours") }
        item {
            NeonCard {
                if (hist.size < 2) Body("The app measures every 15 minutes. The chart appears after two measurements.") else {
                    LineChart(hist.map { it.level.toFloat() }, min = 0f, max = 100f, desc = "Battery level over 24 hours")
                    drainPerHour(hist)?.let { KeyValue("Average drain", "%.1f%% per hour".format(it)) }
                    KeyValue("Highest temperature", "${hist.maxOf { it.tempC }} °C")
                }
            }
        }
        item { Head("Battery presets") }
        item {
            NeonCard {
                (if (RedMagic.detected) listOf(Presets.redmagic.last()) else emptyList<Preset>()).plus(Presets.battery.filter { it.id in setOf("saver", "extreme", "standby", "emergency") }).forEach { p ->
                    RowItem(p.name, p.desc, Icons.Rounded.BatterySaver) {
                        scope.launch { val r = PresetEngine.apply(p); c.toast("${p.name}: ${r.count { it.status == Status.DONE || it.status == Status.ALREADY }} of ${r.size} settings are set") }
                    }
                }
                GhostButton("All battery presets", Modifier.fillMaxWidth()) { nav("presets/BATTERY") }
            }
        }
        item { Head("Advice") }
        item { NeonCard { advice(b, hist).forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) } } }
        item {
            NeonCard {
                RowItem("Charging reminder", "Alert at 80% or high temperature", Icons.Rounded.NotificationsActive) { nav("automation") }
                RowItem("Usage per app", "Official battery screen", Icons.Rounded.BarChart) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
                RowItem("Battery optimization", "Which apps may run in the background", Icons.Rounded.BatteryAlert) { c.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
                RowItem("Battery saver", "Official settings screen", Icons.Rounded.BatterySaver) { c.openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS) }
            }
        }
    }
}

/** Only consecutive measurements without a charger count. */
private fun drainPerHour(h: List<BatterySample>): Float? {
    var pct = 0; var ms = 0L
    h.zipWithNext { x, y -> if (!x.charging && !y.charging && y.level <= x.level && y.time - x.time < 3_600_000) { pct += x.level - y.level; ms += y.time - x.time } }
    return if (ms < 1_800_000) null else pct * 3_600_000f / ms
}

private fun advice(b: Battery, h: List<BatterySample>) = buildList {
    if (b.tempC >= 40) add("The battery is ${b.tempC} °C. Heat is the main cause of wear: stop charging or gaming.")
    if (b.charging && b.level >= 80) add("Above 80% the battery charges slower and wears faster. You can unplug now.")
    if (!b.charging && b.level <= 20) add("Choose a battery preset or charge the device.")
    if (!b.charging && (b.currentMa?.let { abs(it) } ?: 0) > 1500) add("The drain is high now. Lower brightness and 60 Hz help the most.")
    drainPerHour(h)?.takeIf { it > 8 }?.let { add("You use %.0f%% per hour on average. Check which apps cause it.".format(it)) }
    if (isEmpty()) add("Nothing unusual. Staying between 20% and 80% is best for battery life.")
}
