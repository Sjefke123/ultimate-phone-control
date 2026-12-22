package com.ultimate.phonecontrol.core

import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Cap(val title: String) { WORKS("Works"), NEEDS_ACCESS("Access needed"), BLOCKED("Blocked"), MISSING("Not present") }
data class CapResult(val group: String, val title: String, val cap: Cap, val detail: String, val needs: Access? = null)

/** Really tests features: reads a value, writes the same value back and checks the result. */
object Capabilities {
    /** Writing back can have an audible or visible side effect for these knobs. */
    private val readOnlyTest = setOf(Knob.DND, Knob.RINGER, Knob.BLUETOOTH, Knob.LOCATION, Knob.FIXED_PERFORMANCE, Knob.RESTRICT_UNUSED, Knob.BATTERY_SAVER, Knob.DARK)

    suspend fun probe(k: Knob): CapResult {
        val g = "Settings"
        SystemControl.unsupported(k)?.let { return CapResult(g, k.label, Cap.MISSING, it) }
        val v = SystemControl.read(k)
        if (k.access != null && !k.access.granted()) return CapResult(g, k.label, Cap.NEEDS_ACCESS, "Requires: ${k.access.title}", k.access)
        if (k in readOnlyTest) return CapResult(g, k.label, Cap.WORKS, "Access granted" + (v?.let { ", now: ${k.format(it)}" } ?: "") + ". Writing is only checked on use.")
        if (v == null) return CapResult(g, k.label, Cap.BLOCKED, "Cannot be read on this device")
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
