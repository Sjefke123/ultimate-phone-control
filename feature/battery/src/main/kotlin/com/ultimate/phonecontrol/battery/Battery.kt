package com.ultimate.phonecontrol.battery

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
    Page(tr(S.battery_lab)) {
        val b = snap?.battery
        if (b == null) { item { Loading(tr(S.reading_battery)) }; return@Page }
        item {
            NeonCard(glow = b.charging) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(b.level, if (b.full) tr(S.full) else if (b.charging) tr(S.charging) else tr(S.discharging), size = 104.dp, color = if (b.level <= 20) Neon.bad else a.main)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        if (!b.charging) left?.let { KeyValue(tr(S.time_left), it.asDuration()) }
                        b.timeToFullMs?.let { KeyValue(tr(S.full_in), it.asDuration()) }
                        KeyValue(tr(S.temperature), "${b.tempC} °C")
                        KeyValue(tr(S.current), b.currentMa?.let { tr(S.ma, it) } ?: tr(S.not_available))
                        b.watts?.let { KeyValue(tr(S.power), "%.1f W".format(it)) }
                    }
                }
            }
        }
        item { Head(tr(S.save_battery)) }
        item {
            NeonCard {
                Presets.profiles.take(3).forEach { p ->
                    val on = active == p.id
                    RowItem(p.name + if (on) tr(S.active_4) else "", p.desc, when (p.id) { "p_ultra" -> Icons.Rounded.BatteryChargingFull; "p_saver" -> Icons.Rounded.BatterySaver; else -> Icons.Rounded.Balance }) { apply(p) }
                }
                Presets.battery.filter { it.id == "sleep" }.forEach { p -> RowItem(p.name, p.desc, Icons.Rounded.Bedtime) { apply(p) } }
                Spacer(Modifier.height(6.dp))
                GhostButton(tr(S.all_battery_presets, Presets.battery.size), Modifier.fillMaxWidth()) { nav("presets/BATTERY") }
            }
        }
        item {
            NeonCard {
                RowItem(tr(S.savings_test), tr(S.measures_the_current_before_and_after), Icons.Rounded.Science) { nav("savings") }
                RowItem(tr(S.battery_use_per_app), tr(S.which_apps_use_power_and_wake), Icons.Rounded.BarChart) { nav("drain") }
            }
        }
        item { Head(tr(S.measured_per_profile)) }
        item {
            NeonCard {
                if (measured.isEmpty()) Body(if (keep) tr(S.after_an_hour_without_a_charger) else tr(S.turn_on_battery_history_to_measure))
                else {
                    val worst = measured.maxOf { it.pctPerHour }.coerceAtLeast(.1f)
                    measured.forEach { m ->
                        val n by produceState("", m.preset) { value = if (m.preset.isEmpty()) tr(S.no_profile) else PresetEngine.find(m.preset)?.name ?: tr(S.deleted_preset) }
                        KeyValue(n, tr(S.per_hour, m.pctPerHour) + (m.mA?.let { tr(S.ma_2, it) } ?: ""))
                        Bar(m.pctPerHour / worst, if (m == measured.first() && measured.size > 1) a.main else a.second)
                        Body(tr(S.measured_over_hours, m.hours), Modifier.padding(bottom = 6.dp))
                    }
                    Body(tr(S.last_14_days_without_charger_how))
                }
                Toggle(tr(S.battery_history), tr(S.one_short_measurement_per_hour_only), keep) { on -> scope.launch { Core.prefs.set(Prefs.HISTORY, on); Automation.schedule(c) } }
            }
        }
        if (hist.size >= 2) item {
            NeonCard {
                Title(tr(S.last_24_hours))
                Spacer(Modifier.height(8.dp))
                LineChart(hist.map { it.level.toFloat() }, min = 0f, max = 100f, desc = tr(S.battery_level_over_24_hours))
                Drain.perHour(hist)?.let { KeyValue(tr(S.average_drain), tr(S.per_hour, it)) }
                KeyValue(tr(S.highest_temperature), "${hist.maxOf { it.tempC }} °C")
            }
        }
        item {
            NeonCard {
                Title(tr(S.current_now))
                if (current.size > 1) { Spacer(Modifier.height(8.dp)); LineChart(current.toList(), color = a.second, desc = tr(S.current_over_the_last_two_minutes)) } else Body(if (b.currentMa == null) tr(S.this_device_does_not_report_current) else tr(S.measuring))
                KeyValue(tr(S.voltage), "%.2f V".format(b.voltageMv / 1000f)); KeyValue(tr(S.source), b.plug)
            }
        }
        item {
            NeonCard {
                Title(tr(S.health))
                KeyValue(tr(S.status_according_to_android), b.health)
                KeyValue(tr(S.charge_cycles), b.cycles?.toString() ?: if (Build.VERSION.SDK_INT < 34) tr(S.requires_android_14) else tr(S.not_exposed))
                KeyValue(tr(S.full_charge_estimate), b.estimatedFullMah?.let { tr(S.mah, it) } ?: tr(S.not_available))
                KeyValue(tr(S.technology), b.technology)
                Body(tr(S.android_gives_regular_apps_no_health) + if (RedMagic.is11Air) tr(S.the_manufacturer_rates_your_redmagic_11) else ".")
            }
        }
        item { Head(tr(S.advice)) }
        item { NeonCard { advice(b, hist).forEach { RowItem(it, icon = Icons.Rounded.Lightbulb) } } }
        item {
            NeonCard {
                RowItem(tr(S.automatic_saving), tr(S.apply_a_profile_at_a_low), Icons.Rounded.AutoMode) { nav("automation") }
                RowItem(tr(S.android_battery_usage), tr(S.official_battery_screen), Icons.Rounded.BatteryStd) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
                RowItem(tr(S.battery_optimization), tr(S.which_apps_may_run_in_the), Icons.Rounded.BatteryAlert) { c.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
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
                if (DeviceInfo.battery().charging) { err = tr(S.unplug_the_charger_first_while_charging); return@launch }
                step = tr(S.settling); delay(4000)
                step = tr(S.measuring_your_current_settings)
                val before = Drain.measure(SECONDS) { part = it }
                if (before == null) { err = tr(S.this_device_does_not_report_the); return@launch }
                step = tr(S.applying_2, pick.name)
                withContext(NonCancellable) { PresetEngine.push(OWNER, pick) }
                step = tr(S.settling); delay(8000)
                step = tr(S.measuring_with, pick.name)
                val after = Drain.measure(SECONDS) { part = it }
                if (after == null) err = tr(S.the_measurement_stopped_because_the_charger) else res = Triple(pick.name, before, after)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.log(tr(S.savings_test), e); err = e.message ?: tr(S.unknown_error) }
            // The test itself never leaves anything changed, also not when it is stopped.
            finally { withContext(NonCancellable) { PresetEngine.pop(OWNER) }; step = null }
        }
    }
    val apply = rememberPresetApply()
    Page(tr(S.savings_test)) {
        item {
            NeonCard {
                Body(tr(S.measures_the_real_battery_current_for, SECONDS))
                Spacer(Modifier.height(10.dp))
                Chips(Presets.profiles + Presets.battery, pick, { it.name }) { if (step == null) pick = it }
                Spacer(Modifier.height(10.dp))
                NeonButton(tr(S.start_test), Modifier.fillMaxWidth(), step == null, Icons.Rounded.Science) { start() }
            }
        }
        step?.let { item { Loading(it); Spacer(Modifier.height(8.dp)); Bar(part) } }
        err?.let { item { NeonCard { Body(it, color = Neon.bad) } } }
        res?.let { (name, x, y) ->
            item {
                val saved = Drain.saved(x, y)
                val mah = DeviceInfo.battery().chargeUah?.let { it / 1000f }
                NeonCard(glow = (saved ?: 0) > 0) {
                    Title(when { saved == null -> tr(S.no_measurable_difference); saved > 0 -> tr(S.uses_less, name, saved); else -> tr(S.uses_more, name, -saved) })
                    KeyValue(tr(S.before), tr(S.ma_spread, x.mA, x.spread)); KeyValue(tr(S.with, name), tr(S.ma_spread, y.mA, y.spread))
                    if (mah != null && x.mA > 0 && y.mA > 0) KeyValue(tr(S.display_on_time_left), "${(mah / x.mA * 3_600_000).toLong().asDuration()} → ${(mah / y.mA * 3_600_000).toLong().asDuration()}")
                    Body(tr(S.median_of_and_measurements_with_the, x.samples, y.samples), Modifier.padding(vertical = 8.dp))
                    NeonButton(tr(S.use, pick.name), Modifier.fillMaxWidth()) { apply(pick) }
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
        Confirm(tr(S.restrict, x.label), tr(S.this_app_may_no_longer_work), tr(S.restrict_2), onDismiss = { ask = null }) {
            scope.launch { out = Drain.limit(x.pkg, x.label, true); n++ }
        }
    }
    Page(tr(S.battery_use_per_app)) {
        if (!ready) { item { AccessCard(Access.SHELL, tick) }; item { NeonCard { val c = LocalContext.current; Body(tr(S.android_hides_battery_use_per_app), Modifier.padding(bottom = 8.dp)); GhostButton(tr(S.open_android_battery_usage), Modifier.fillMaxWidth()) { c.openFirst(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_SETTINGS)) } } }; return@Page }
        val l = apps
        if (l == null) { item { Loading(tr(S.reading_battery_statistics)) }; return@Page }
        item { NeonCard { Body(tr(S.estimate_by_android_since_the_last)) } }
        out?.let { item { NeonCard(glow = true) { OutcomeRow(it) } } }
        if (l.isEmpty()) item { NeonCard { Body(tr(S.android_has_not_recorded_any_battery)) } }
        val max = l.maxOfOrNull { it.mAh }?.coerceAtLeast(.1f) ?: 1f
        items(l.take(40), { it.pkg }) { x ->
            NeonCard {
                RowItem(x.label, listOfNotNull(tr(S.mah_2, x.mAh).takeIf { x.mAh >= .1f }, tr(S.wakeups, x.wakeups).takeIf { x.wakeups > 0 }, tr(S.restricted).takeIf { x.limited }).joinToString(" · "), if (x.locked) Icons.Rounded.Shield else Icons.Rounded.Apps, trailing = {
                    if (x.limited) TextButton({ scope.launch { out = Drain.limit(x.pkg, x.label, false); n++ } }) { Text(tr(S.allow)) }
                    else if (x.locked) Body(tr(S.protected_)) else TextButton({ ask = x }) { Text(tr(S.restrict_2)) }
                })
                Bar(x.mAh / max)
            }
        }
    }
}

private fun advice(b: Battery, h: List<BatterySample>) = buildList {
    if (b.tempC >= 40) add(tr(S.the_battery_is_c_heat_is, b.tempC))
    if (b.charging && b.level >= 80) add(tr(S.above_80_he_battery_charges_slower))
    if (!b.charging && b.level <= 20) add(tr(S.choose_a_battery_preset_or_charge))
    if (!b.charging && (b.currentMa?.let { abs(it) } ?: 0) > 1500) add(tr(S.the_drain_is_high_now_lower))
    Drain.perHour(h)?.takeIf { it > 8 }?.let { add(tr(S.you_use_per_hour_on_average, it)) }
    if (isEmpty()) add(tr(S.nothing_unusual_staying_between_20_nd))
}
