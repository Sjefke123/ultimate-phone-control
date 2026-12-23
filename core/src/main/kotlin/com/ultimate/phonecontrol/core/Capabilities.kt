package com.ultimate.phonecontrol.core

import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

enum class Cap(val title: String) { WORKS("Passed"), NEEDS_ACCESS("Needs permission"), MISSING("Unsupported"), BLOCKED("Failed") }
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
        out += CapResult("Background", "Next background check", if (n != null || (rules == 0 && !Core.prefs.get(Prefs.HISTORY))) Cap.WORKS else Cap.BLOCKED,
            if (inMin != null) "In about $inMin min, for $rules automations and battery history" else if (rules == 0) "Off: nothing needs it, so it uses no battery" else "Not planned. Open Automation and save a rule again.")
        out += CapResult("Background", "Game detection", if (gameActive || !gameWanted) Cap.WORKS else if (Access.USAGE.granted()) Cap.BLOCKED else Cap.NEEDS_ACCESS,
            if (gameActive) "Running" else if (gameWanted) "Turned on, but not running" else "Off", Access.USAGE.takeIf { gameWanted && !it.granted() })
        val free = c.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        out += CapResult("Background", "Battery optimization of this app", Cap.WORKS, if (free) "Unrestricted: automations run on time" else "On: Android may delay automations. That saves battery.")
        val rest = PresetEngine.changed.first()
        val name = Core.prefs.get(Prefs.ACTIVE_PRESET).let { if (it.isEmpty()) null else PresetEngine.find(it)?.name }
        out += CapResult("Optimization", "Active profile", Cap.WORKS, name ?: "None")
        out += CapResult("Optimization", "Changed settings", Cap.WORKS, if (rest.isEmpty()) "None" else "${rest.size} can go back: " + rest.keys.joinToString { it.label })
        val retry = Core.prefs.get(Prefs.RETRY)
        if (retry.isNotEmpty()) out += CapResult("Optimization", "Waiting to be restored", if (Shell.ready) Cap.BLOCKED else Cap.NEEDS_ACCESS,
            retry.joinToString { r -> Knob.entries.find { it.name == r }?.label ?: r } + ". Happens as soon as Shizuku or root is active.", Access.SHELL.takeIf { !Shell.ready })
        val s = DeviceInfo.snapshot(false)
        out += CapResult("Device", "Free storage", if (s.diskUsedPct < 90) Cap.WORKS else Cap.BLOCKED, "${s.diskFree.asBytes()} of ${s.diskTotal.asBytes()}")
        out += CapResult("Device", "Memory", if (s.lowRam) Cap.BLOCKED else Cap.WORKS, "${s.ramAvail.asBytes()} of ${s.ramTotal.asBytes()} available")
        out += CapResult("Device", "Battery", if (s.battery.tempC < 45) Cap.WORKS else Cap.BLOCKED, "${s.battery.level}%, ${s.battery.tempC} °C, health: ${s.battery.health.lowercase()}")
        out += CapResult("Device", "Internet", if (s.online) Cap.WORKS else Cap.BLOCKED, s.network)
        out
    }

    suspend fun probe(k: Knob): CapResult {
        val g = "Settings"
        SystemControl.unsupported(k)?.let { return CapResult(g, k.label, Cap.MISSING, it) }
        val v = SystemControl.read(k)
        if (k.access != null && !k.access.granted()) return CapResult(g, k.label, Cap.NEEDS_ACCESS, "Requires: ${k.access.title}", k.access)
        if (k in readOnlyTest) return CapResult(g, k.label, Cap.WORKS, "Access granted" + (v?.let { ", now: ${k.format(it)}" } ?: "") + ". Writing is only checked on use.")
        if (v == null) return CapResult(g, k.label, Cap.MISSING, if (k == Knob.FAST_DOZE || k == Knob.SAVER_BOOST) "The manufacturer uses its own values; they are left alone" else "Cannot be read on this device")
        if (v == SystemControl.UNSET) return CapResult(g, k.label, Cap.WORKS, "Set to the factory value. Writing is only checked on use.")
        val err = SystemControl.rewrite(k, v)
        return if (err == null) CapResult(g, k.label, Cap.WORKS, "Write test passed, now: ${k.format(v)}") else CapResult(g, k.label, Cap.BLOCKED, err)
    }

    suspend fun scan(onStep: (Float) -> Unit = {}): List<CapResult> = withContext(Dispatchers.IO) {
        val out = mutableListOf<CapResult>()
        val c = Core.app
        val pm = c.packageManager
        Knob.entries.forEachIndexed { i, k -> onStep(i.toFloat() / Knob.entries.size); out += probe(k) }
        fun feature(t: String, ok: Boolean, yes: String, no: String) { out += CapResult("Hardware", t, if (ok) Cap.WORKS else Cap.MISSING, if (ok) yes else no) }
        val s = DeviceInfo.snapshot(false)
        feature("High refresh rate", SystemControl.maxRefresh > 61, "Up to ${SystemControl.maxRefresh} Hz", "Only ${SystemControl.maxRefresh} Hz")
        feature("Clock speeds", s.coreMhz.any { it > 0 }, "${s.coreMhz.count { it > 0 }} cores readable", "Restricted by the manufacturer")
        feature("Current measurement", s.battery.currentMa != null, "${s.battery.currentMa} mA", "Not exposed")
        feature("Charge cycles", s.battery.cycles != null, "${s.battery.cycles}", if (Build.VERSION.SDK_INT < 34) "Requires Android 14" else "Not exposed")
        feature("Thermal status", s.thermal != null, DeviceInfo.thermalLabel(s.thermal), "Requires Android 10")
        val gpu = DeviceInfo.gpu()
        feature("GPU data", gpu != null, gpu?.renderer.orEmpty(), "Cannot be read")
        feature("Gyroscope", c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null, "Present", "Not present")
        feature("Flashlight", pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH), "Present", "Not present")
        feature("Multitouch", pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND), "5 or more fingers", "Limited")
        if (RedMagic.detected) {
            val fan = RedMagic.fanLevel()
            out += CapResult("Hardware", "Read fan level", if (fan != null) Cap.WORKS else if (Shell.ready) Cap.BLOCKED else Cap.NEEDS_ACCESS,
                fan?.let { "Level $it" } ?: if (Shell.ready) "REDMAGIC OS restricts this without root" else "Requires: ${Access.SHELL.title}", Access.SHELL.takeIf { fan == null && !Shell.ready })
        }
        val hub = DeviceProfiles.gameHub() != null
        out += CapResult("Manufacturer", "${DeviceProfiles.current.name} game app", if (hub) Cap.WORKS else Cap.MISSING, if (hub) "Found and can be opened" else "Not found on this device")
        for (a in Access.entries) out += CapResult("Access", a.title, if (a.granted()) Cap.WORKS else Cap.NEEDS_ACCESS, if (a.granted()) "Granted" else a.why, a.takeIf { !it.granted() })
        onStep(1f)
        out
    }
}
