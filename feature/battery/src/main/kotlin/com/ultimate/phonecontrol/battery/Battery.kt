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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val snap by remember { DeviceInfo.live(2000) }.collectAsStateWithLifecycle(null)
    val since = remember { System.currentTimeMillis() - 14 * 86_400_000L }
    val fortnight by remember { Core.db.dao().samples(since) }.collectAsStateWithLifecycle(emptyList())
    val hist = remember(fortnight) { fortnight.filter { it.time > System.currentTimeMillis() - 86_400_000L } }
    val measured = remember(fortnight) { Drain.perProfile(fortnight) }
    val keep by Core.prefs.flow(Prefs.HISTORY).collectAsStateWithLifecycle(true)
    val active by Core.prefs.flow(Prefs.ACTIVE_PRESET).collectAsStateWithLifecycle("")
    val left = remember(rememberResumeTick(), active) { Drain.timeLeftMs() }
    val apply = rememberPresetApply()
    val current = remember { mutableStateListOf<Float>() }
    LaunchedEffect(snap) { snap?.battery?.currentMa?.let { current += it.toFloat(); if (current.size > 60) current.removeAt(0) } }
    Page("Battery Lab") {
        val b = snap?.battery
        if (b == null) { item { Loading("Reading battery") }; return@Page }
        item {
            NeonCard(glow = b.charging) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(b.level, if (b.full) "Full" else if (b.charging) "Charging" else "Discharging", size = 104.dp, color = if (b.level <= 20) Neon.bad else a.main)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        if (!b.charging) left?.let { KeyValue("Time left", it.asDuration()) }
                        b.timeToFullMs?.let { KeyValue("Full in", it.asDuration()) }
                        KeyValue("Temperature", "${b.tempC} °C")
                        KeyValue("Current", b.currentMa?.let { "$it mA" } ?: "Not available")
                        b.watts?.let { KeyValue("Power", "%.1f W".format(it)) }
                    }
                }
            }
        }
        item { Head("Save battery") }
        item {
            NeonCard {
                Presets.profiles.take(3).forEach { p ->
                    val on = active == p.id
                    RowItem(p.name + if (on) " (active)" else "", p.desc, when (p.id) { "p_ultra" -> Icons.Rounded.BatteryChargingFull; "p_saver" -> Icons.Rounded.BatterySaver; else -> Icons.Rounded.Balance }) { apply(p) }
                }
                Presets.battery.filter { it.id == "sleep" }.forEach { p -> RowItem(p.name, p.desc, Icons.Rounded.Bedtime) { apply(p) } }
                Spacer(Modifier.height(6.dp))
                GhostButton("All ${Presets.battery.size} battery presets", Modifier.fillMaxWidth()) { nav("presets/BATTERY") }
            }
        }
        item {
            NeonCard {
                RowItem("Savings test", "Measures the current before and after a profile on this phone", Icons.Rounded.Science) { nav("savings") }
                RowItem("Battery use per app", "Which apps use power and wake the phone; restrict them", Icons.Rounded.BarChart) { nav("drain") }
            }
        }
        item { Head("Measured per profile") }
        item {
            NeonCard {
                if (measured.isEmpty()) Body(if (keep) "After an hour without a charger you see here what each profile really uses on your phone." else "Turn on battery history to measure what each profile really uses.")
                else {
                    val worst = measured.maxOf { it.pctPerHour }.coerceAtLeast(.1f)
                    measured.forEach { m ->
                        val n by produceState("", m.preset) { value = if (m.preset.isEmpty()) "No profile" else PresetEngine.find(m.preset)?.name ?: "Deleted preset" }
                        KeyValue(n, "%.1f%% per hour".format(m.pctPerHour) + (m.mA?.let { ", $it mA" } ?: ""))
                        Bar(m.pctPerHour / worst, if (m == measured.first() && measured.size > 1) a.main else a.second)
                        Body("Measured over %.1f hours".format(m.hours), Modifier.padding(bottom = 6.dp))
                    }
                    Body("Last 14 days without charger. How you use the phone also counts, so compare similar days.")
                }
                Toggle("Battery history", "One short measurement per hour, only when the phone is awake anyway", keep) { on -> scope.launch { Core.prefs.set(Prefs.HISTORY, on); Automation.schedule(c) } }
            }
        }
        if (hist.size >= 2) item {
            NeonCard {
                Title("Last 24 hours")
                Spacer(Modifier.height(8.dp))
                LineChart(hist.map { it.level.toFloat() }, min = 0f, max = 100f, desc = "Battery level over 24 hours")
                Drain.perHour(hist)?.let { KeyValue("Average drain", "%.1f%% per hour".format(it)) }
                KeyValue("Highest temperature", "${hist.maxOf { it.tempC }} °C")
            }
        }
        item {
            NeonCard {
                Title("Current now")
                if (current.size > 1) { Spacer(Modifier.height(8.dp)); LineChart(current.toList(), color = a.second, desc = "Current over the last two minutes") } else Body(if (b.currentMa == null) "This device does not report current." else "Measuring")
                KeyValue("Voltage", "%.2f V".format(b.voltageMv / 1000f)); KeyValue("Source", b.plug)
            }
        }
        item {
            NeonCard {
                Title("Health")
                KeyValue("Status according to Android", b.health)
                KeyValue("Charge cycles", b.cycles?.toString() ?: if (Build.VERSION.SDK_INT < 34) "Requires Android 14" else "Not exposed")
                KeyValue("Full charge, estimate", b.estimatedFullMah?.let { "$it mAh" } ?: "Not available")
                KeyValue("Technology", b.technology)
                Body("Android gives regular apps no health percentage. The estimate is charge divided by percentage" + if (RedMagic.is11Air) "; the manufacturer rates your REDMAGIC 11 Air at 7000 mAh." else ".")
            }
        }
        item { Head("Advice") }
        item { NeonCard { advice(b, hist).forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) } } }
        item {
            NeonCard {
                RowItem("Automatic saving", "Apply a profile at a low level, at night or when the phone gets hot", Icons.Rounded.AutoMode) { nav("automation") }
                RowItem("Android battery usage", "Official battery screen", Icons.Rounded.BatteryStd) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
                RowItem("Battery optimization", "Which apps may run in the background", Icons.Rounded.BatteryAlert) { c.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
            }
        }
    }
}

/** Measures the real battery current with the display on, applies a profile and measures again. */
@Composable
fun SavingsScreen() {
    val scope = rememberCoroutineScope()
    val view = androidx.compose.ui.platform.LocalView.current
    var pick by remember { mutableStateOf(Presets.profiles[0]) }
    var step by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableFloatStateOf(0f) }
    var err by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Triple<String, DrainRun, DrainRun>?>(null) }
    // The display must stay on, otherwise the two measurements cannot be compared.
    DisposableEffect(step != null) { view.keepScreenOn = step != null; onDispose { view.keepScreenOn = false } }
    fun start() {
        err = null; res = null
        scope.launch {
            try {
                if (DeviceInfo.battery().charging) { err = "Unplug the charger first: while charging, the current says nothing about the drain."; return@launch }
                step = "Settling"; delay(4000)
                step = "Measuring your current settings"
                val before = Drain.measure(SECONDS) { part = it }
                if (before == null) { err = "This device does not report the battery current, or the charger was connected."; return@launch }
                step = "Applying ${pick.name}"
                withContext(NonCancellable) { PresetEngine.push(OWNER, pick) }
                step = "Settling"; delay(8000)
                step = "Measuring with ${pick.name}"
                val after = Drain.measure(SECONDS) { part = it }
                if (after == null) err = "The measurement stopped because the charger was connected." else res = Triple(pick.name, before, after)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.log("Savings test", e); err = e.message ?: "Unknown error" }
            // The test itself never leaves anything changed, also not when it is stopped.
            finally { withContext(NonCancellable) { PresetEngine.pop(OWNER) }; step = null }
        }
    }
    val apply = rememberPresetApply()
    Page("Savings test") {
        item {
            NeonCard {
                Body("Measures the real battery current for $SECONDS seconds, applies the profile, and measures again. Afterwards your settings go back. Leave the phone alone and unplugged during the test, about 1.5 minutes.")
                Spacer(Modifier.height(10.dp))
                Chips(Presets.profiles + Presets.battery, pick, { it.name }) { if (step == null) pick = it }
                Spacer(Modifier.height(10.dp))
                NeonButton("Start test", Modifier.fillMaxWidth(), step == null, Icons.Rounded.Science) { start() }
            }
        }
        step?.let { item { Loading(it); Spacer(Modifier.height(8.dp)); Bar(part) } }
        err?.let { item { NeonCard { Body(it, color = Neon.bad) } } }
        res?.let { (name, x, y) ->
            item {
                val saved = Drain.saved(x, y)
                val mah = DeviceInfo.battery().chargeUah?.let { it / 1000f }
                NeonCard(glow = (saved ?: 0) > 0) {
                    Title(when { saved == null -> "No measurable difference"; saved > 0 -> "$name uses $saved% less"; else -> "$name uses ${-saved}% more" })
                    KeyValue("Before", "%.0f mA (spread %.0f)".format(x.mA, x.spread)); KeyValue("With $name", "%.0f mA (spread %.0f)".format(y.mA, y.spread))
                    if (mah != null && x.mA > 0 && y.mA > 0) KeyValue("Display-on time left", "${(mah / x.mA * 3_600_000).toLong().asDuration()} → ${(mah / y.mA * 3_600_000).toLong().asDuration()}")
                    Body("Median of ${x.samples} and ${y.samples} measurements with the display on. What you save with the display off is shown later under Measured per profile. Your old settings are back.", Modifier.padding(vertical = 8.dp))
                    NeonButton("Use ${pick.name}", Modifier.fillMaxWidth()) { apply(pick) }
                }
            }
        }
    }
}

private const val SECONDS = 35
/** Starts like a game session, so an interrupted test is also undone after a crash or restart. */
private const val OWNER = "game:savings-test"

@Composable
fun DrainScreen() {
    val tick = rememberResumeTick()
    val shell by Shell.state.collectAsStateWithLifecycle()
    val scope = Core.actions
    var n by remember { mutableIntStateOf(0) }
    val ready = shell.rootGranted || shell.shizukuGranted
    val apps by produceState<List<AppDrain>?>(null, ready, n) { value = if (ready) Drain.apps() else null }
    var ask by remember { mutableStateOf<AppDrain?>(null) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    ask?.let { x ->
        Confirm("Restrict ${x.label}?", "This app may no longer work in the background. Messages, reminders and downloads from this app can arrive late or only when you open it. You can undo this here.", "Restrict", onDismiss = { ask = null }) {
            scope.launch { out = Drain.limit(x.pkg, x.label, true); n++ }
        }
    }
    Page("Battery use per app") {
        if (!ready) { item { AccessCard(Access.SHELL, tick) }; item { NeonCard { val c = LocalContext.current; Body("Android hides battery use per app from regular apps. Without Shizuku or root, the official battery screen shows it.", Modifier.padding(bottom = 8.dp)); GhostButton("Open Android battery usage", Modifier.fillMaxWidth()) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_SETTINGS)) } } }; return@Page }
        val l = apps
        if (l == null) { item { Loading("Reading battery statistics") }; return@Page }
        item { NeonCard { Body("Estimate by Android since the last full charge, and how often an app woke the phone since the last restart.") } }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        if (l.isEmpty()) item { NeonCard { Body("Android has not recorded any battery use yet. Use the phone without a charger for a while.") } }
        val max = l.maxOfOrNull { it.mAh }?.coerceAtLeast(.1f) ?: 1f
        items(l.take(40), { it.pkg }) { x ->
            NeonCard {
                RowItem(x.label, listOfNotNull("%.1f mAh".format(x.mAh).takeIf { x.mAh >= .1f }, "${x.wakeups} wakeups".takeIf { x.wakeups > 0 }, "Restricted".takeIf { x.limited }).joinToString(" · "), if (x.locked) Icons.Rounded.Shield else Icons.Rounded.Apps, trailing = {
                    if (x.limited) TextButton({ scope.launch { out = Drain.limit(x.pkg, x.label, false); n++ } }) { Text("Allow") }
                    else if (x.locked) Body("Protected") else TextButton({ ask = x }) { Text("Restrict") }
                })
                Bar(x.mAh / max)
            }
        }
    }
}

private fun advice(b: Battery, h: List<BatterySample>) = buildList {
    if (b.tempC >= 40) add("The battery is ${b.tempC} °C. Heat is the main cause of wear: stop charging or gaming.")
    if (b.charging && b.level >= 80) add("Above 80% the battery charges slower and wears faster. You can unplug now.")
    if (!b.charging && b.level <= 20) add("Choose a battery preset or charge the device.")
    if (!b.charging && (b.currentMa?.let { abs(it) } ?: 0) > 1500) add("The drain is high now. Lower brightness and 60 Hz help the most.")
    Drain.perHour(h)?.takeIf { it > 8 }?.let { add("You use %.0f%% per hour on average. Check which apps cause it.".format(it)) }
    if (isEmpty()) add("Nothing unusual. Staying between 20% and 80% is best for battery life.")
}
