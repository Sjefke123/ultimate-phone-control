package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

enum class Cap(@param:androidx.annotation.StringRes val titleId: Int) { WORKS(S.passed), NEEDS_ACCESS(S.needs_permission), MISSING(S.unsupported), BLOCKED(S.failed);
    val title get() = tr(titleId)
}
data class CapResult(val group: String, val title: String, val cap: Cap, val detail: String, val needs: Access? = null)

/** Really tests features: reads a value, writes the same value back and checks the result. */
object Capabilities {
    /** Writing back can have an audible or visible side effect for these knobs. */
    private val readOnlyTest = setOf(Knob.DND, Knob.RINGER, Knob.BLUETOOTH, Knob.LOCATION, Knob.FIXED_PERFORMANCE, Knob.RESTRICT_UNUSED, Knob.BATTERY_SAVER, Knob.DARK, Knob.DATA_SAVER, Knob.MOBILE_5G, Knob.FAST_DOZE, Knob.SAVER_BOOST)

    /** Fast checks without side effects, for the overview at the top of Diagnostics. */
    suspend fun health(gameActive: Boolean, gameWanted: Boolean): List<CapResult> = withContext(Dispatchers.IO) {
        val c = Core.app
        val out = mutableListOf<CapResult>()
        val wm = androidx.work.WorkManager.getInstance(c)
        fun next(name: String) = runCatching { wm.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }.map { it.nextScheduleTimeMillis }.filter { it in 1 until Long.MAX_VALUE }.minOrNull() }.getOrNull()
        val rules = Core.db.dao().rules().first().count { it.enabled }
        val n = next(Automation.NEXT)
        val inMin = n?.let { ((it - System.currentTimeMillis()) / 60_000).coerceAtLeast(0) }
        out += CapResult(tr(S.background), tr(S.next_background_check), if (n != null || (rules == 0 && !Core.prefs.get(Prefs.HISTORY))) Cap.WORKS else Cap.BLOCKED,
            if (inMin != null) tr(S.in_about_min_for_automations_and, inMin, rules) else if (rules == 0) tr(S.off_nothing_needs_it_so_it) else tr(S.not_planned_open_automation_and_save))
        out += CapResult(tr(S.background), tr(S.game_detection), if (gameActive || !gameWanted) Cap.WORKS else if (Access.USAGE.granted()) Cap.BLOCKED else Cap.NEEDS_ACCESS,
            if (gameActive) tr(S.running) else if (gameWanted) tr(S.turned_on_but_not_running) else tr(S.off), Access.USAGE.takeIf { gameWanted && !it.granted() })
        val free = c.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        out += CapResult(tr(S.background), tr(S.battery_optimization_of_this_app), Cap.WORKS, if (free) tr(S.unrestricted_automations_run_on_time) else tr(S.on_android_may_delay_automations_that))
        val rest = PresetEngine.changed.first()
        val name = Core.prefs.get(Prefs.ACTIVE_PRESET).let { if (it.isEmpty()) null else PresetEngine.find(it)?.name }
        out += CapResult(tr(S.optimization), tr(S.active_profile), Cap.WORKS, name ?: tr(S.none))
        out += CapResult(tr(S.optimization), tr(S.changed_settings), Cap.WORKS, if (rest.isEmpty()) tr(S.none) else tr(S.can_go_back, rest.size) + rest.keys.joinToString { it.label })
        val retry = Core.prefs.get(Prefs.RETRY)
        if (retry.isNotEmpty()) out += CapResult(tr(S.optimization), tr(S.waiting_to_be_restored), if (Shell.ready) Cap.BLOCKED else Cap.NEEDS_ACCESS,
            retry.joinToString { r -> Knob.entries.find { it.name == r }?.label ?: r } + tr(S.happens_as_soon_as_shizuku_or), Access.SHELL.takeIf { !Shell.ready })
        val s = DeviceInfo.snapshot(false)
        out += CapResult(tr(S.device), tr(S.free_storage), if (s.diskUsedPct < 90) Cap.WORKS else Cap.BLOCKED, tr(S.of, s.diskFree.asBytes(), s.diskTotal.asBytes()))
        out += CapResult(tr(S.device), tr(S.memory), if (s.lowRam) Cap.BLOCKED else Cap.WORKS, tr(S.of_available, s.ramAvail.asBytes(), s.ramTotal.asBytes()))
        out += CapResult(tr(S.device), tr(S.battery), if (s.battery.tempC < 45) Cap.WORKS else Cap.BLOCKED, tr(S.c_health, s.battery.level, s.battery.tempC, s.battery.health.lowercase()))
        out += CapResult(tr(S.device), tr(S.internet), if (s.online) Cap.WORKS else Cap.BLOCKED, s.network)
        out
    }

    suspend fun probe(k: Knob): CapResult {
        val g = tr(S.settings)
        SystemControl.unsupported(k)?.let { return CapResult(g, k.label, Cap.MISSING, it) }
        val v = SystemControl.read(k)
        if (k.access != null && !k.access.granted()) return CapResult(g, k.label, Cap.NEEDS_ACCESS, tr(S.requires, k.access.title), k.access)
        if (k in readOnlyTest) return CapResult(g, k.label, Cap.WORKS, tr(S.access_granted) + (v?.let { tr(S.now, k.format(it)) } ?: "") + tr(S.writing_is_only_checked_on_use))
        if (v == null) return CapResult(g, k.label, Cap.MISSING, if (k == Knob.FAST_DOZE || k == Knob.SAVER_BOOST) tr(S.the_manufacturer_uses_its_own_values) else tr(S.cannot_be_read_on_this_device))
        if (v == SystemControl.UNSET) return CapResult(g, k.label, Cap.WORKS, tr(S.set_to_the_factory_value_writing))
        val err = SystemControl.rewrite(k, v)
        return if (err == null) CapResult(g, k.label, Cap.WORKS, tr(S.write_test_passed_now, k.format(v))) else CapResult(g, k.label, Cap.BLOCKED, err)
    }

    suspend fun scan(onStep: (Float) -> Unit = {}): List<CapResult> = withContext(Dispatchers.IO) {
        val out = mutableListOf<CapResult>()
        val c = Core.app
        val pm = c.packageManager
        Knob.entries.forEachIndexed { i, k -> onStep(i.toFloat() / Knob.entries.size); out += probe(k) }
        fun feature(t: String, ok: Boolean, yes: String, no: String) { out += CapResult(tr(S.hardware), t, if (ok) Cap.WORKS else Cap.MISSING, if (ok) yes else no) }
        val s = DeviceInfo.snapshot(false)
        feature(tr(S.high_refresh_rate), SystemControl.maxRefresh > 61, tr(S.up_to_hz, SystemControl.maxRefresh), tr(S.only_hz, SystemControl.maxRefresh))
        feature(tr(S.clock_speeds), s.coreMhz.any { it > 0 }, tr(S.cores_readable, s.coreMhz.count { it > 0 }), tr(S.restricted_by_the_manufacturer))
        feature(tr(S.current_measurement), s.battery.currentMa != null, tr(S.ma, s.battery.currentMa), tr(S.not_exposed))
        feature(tr(S.charge_cycles), s.battery.cycles != null, "${s.battery.cycles}", if (Build.VERSION.SDK_INT < 34) tr(S.requires_android_14) else tr(S.not_exposed))
        feature(tr(S.thermal_status), s.thermal != null, DeviceInfo.thermalLabel(s.thermal), tr(S.requires_android_10))
        val gpu = DeviceInfo.gpu()
        feature(tr(S.gpu_data), gpu != null, gpu?.renderer.orEmpty(), tr(S.cannot_be_read))
        feature(tr(S.gyroscope), c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null, tr(S.present), tr(S.not_present))
        feature(tr(S.flashlight), pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH), tr(S.present), tr(S.not_present))
        feature(tr(S.multitouch), pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND), tr(S.n_5_or_more_fingers), tr(S.limited))
        if (RedMagic.detected) {
            val fan = RedMagic.fanLevel()
            out += CapResult(tr(S.hardware), tr(S.read_fan_level), if (fan != null) Cap.WORKS else if (Shell.ready) Cap.BLOCKED else Cap.NEEDS_ACCESS,
                fan?.let { tr(S.level, it) } ?: if (Shell.ready) tr(S.redmagic_os_restricts_this_without_root) else tr(S.requires, Access.SHELL.title), Access.SHELL.takeIf { fan == null && !Shell.ready })
        }
        val hub = DeviceProfiles.gameHub() != null
        out += CapResult(tr(S.manufacturer), tr(S.game_app, DeviceProfiles.current.name), if (hub) Cap.WORKS else Cap.MISSING, if (hub) tr(S.found_and_can_be_opened) else tr(S.not_found_on_this_device))
        for (a in Access.entries) out += CapResult(tr(S.access), a.title, if (a.granted()) Cap.WORKS else Cap.NEEDS_ACCESS, if (a.granted()) tr(S.granted) else a.why, a.takeIf { !it.granted() })
        onStep(1f)
        out
    }
}
