package com.ultimate.phonecontrol.core

import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Cap(val title: String) { WORKS("Werkt"), NEEDS_ACCESS("Toegang nodig"), BLOCKED("Geblokkeerd"), MISSING("Niet aanwezig") }
data class CapResult(val group: String, val title: String, val cap: Cap, val detail: String, val needs: Access? = null)

/** Test functies echt: leest een waarde, schrijft diezelfde waarde terug en controleert het resultaat. */
object Capabilities {
    /** Terugschrijven kan bij deze knoppen een hoorbaar of zichtbaar neveneffect hebben. */
    private val readOnlyTest = setOf(Knob.DND, Knob.RINGER, Knob.BLUETOOTH, Knob.LOCATION, Knob.FIXED_PERFORMANCE, Knob.RESTRICT_UNUSED, Knob.BATTERY_SAVER, Knob.DARK)

    suspend fun probe(k: Knob): CapResult {
        val g = "Instellingen"
        SystemControl.unsupported(k)?.let { return CapResult(g, k.label, Cap.MISSING, it) }
        val v = SystemControl.read(k)
        if (k.access != null && !k.access.granted()) return CapResult(g, k.label, Cap.NEEDS_ACCESS, "Vereist: ${k.access.title}", k.access)
        if (k in readOnlyTest) return CapResult(g, k.label, Cap.WORKS, "Toegang aanwezig" + (v?.let { ", nu: ${k.format(it)}" } ?: "") + ". Schrijven wordt pas bij gebruik gecontroleerd.")
        if (v == null) return CapResult(g, k.label, Cap.BLOCKED, "Niet uit te lezen op dit toestel")
        if (v == SystemControl.UNSET) return CapResult(g, k.label, Cap.WORKS, "Staat op de fabriekswaarde. Schrijven wordt pas bij gebruik gecontroleerd.")
        val err = SystemControl.rewrite(k, v)
        return if (err == null) CapResult(g, k.label, Cap.WORKS, "Schrijftest geslaagd, nu: ${k.format(v)}") else CapResult(g, k.label, Cap.BLOCKED, err)
    }

    suspend fun scan(onStep: (Float) -> Unit = {}): List<CapResult> = withContext(Dispatchers.IO) {
        val out = mutableListOf<CapResult>()
        val c = Core.app
        val pm = c.packageManager
        Knob.entries.forEachIndexed { i, k -> onStep(i.toFloat() / Knob.entries.size); out += probe(k) }
        fun feature(t: String, ok: Boolean, yes: String, no: String) { out += CapResult("Hardware", t, if (ok) Cap.WORKS else Cap.MISSING, if (ok) yes else no) }
        val s = DeviceInfo.snapshot(false)
        feature("Hoge verversingssnelheid", SystemControl.maxRefresh > 61, "Tot ${SystemControl.maxRefresh} Hz", "Alleen ${SystemControl.maxRefresh} Hz")
        feature("Kloksnelheden", s.coreMhz.any { it > 0 }, "${s.coreMhz.count { it > 0 }} kernen leesbaar", "Afgeschermd door de fabrikant")
        feature("Stroommeting", s.battery.currentMa != null, "${s.battery.currentMa} mA", "Niet vrijgegeven")
        feature("Laadcycli", s.battery.cycles != null, "${s.battery.cycles}", if (Build.VERSION.SDK_INT < 34) "Vereist Android 14" else "Niet vrijgegeven")
        feature("Thermische status", s.thermal != null, DeviceInfo.thermalLabel(s.thermal), "Vereist Android 10")
        val gpu = DeviceInfo.gpu()
        feature("GPU-gegevens", gpu != null, gpu?.renderer.orEmpty(), "Niet uit te lezen")
        feature("Gyroscoop", c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null, "Aanwezig", "Niet aanwezig")
        feature("Zaklamp", pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH), "Aanwezig", "Niet aanwezig")
        feature("Multitouch", pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND), "5 of meer vingers", "Beperkt")
        if (RedMagic.detected) {
            val fan = RedMagic.fanLevel()
            out += CapResult("Hardware", "Ventilatorstand lezen", if (fan != null) Cap.WORKS else if (Shell.ready) Cap.BLOCKED else Cap.NEEDS_ACCESS,
                fan?.let { "Stand $it" } ?: if (Shell.ready) "REDMAGIC OS schermt dit af zonder root" else "Vereist: ${Access.SHELL.title}", Access.SHELL.takeIf { fan == null && !Shell.ready })
        }
        val hub = DeviceProfiles.gameHub() != null
        out += CapResult("Fabrikant", "Game-app van ${DeviceProfiles.current.name}", if (hub) Cap.WORKS else Cap.MISSING, if (hub) "Gevonden en te openen" else "Niet gevonden op dit toestel")
        for (a in Access.entries) out += CapResult("Toegang", a.title, if (a.granted()) Cap.WORKS else Cap.NEEDS_ACCESS, if (a.granted()) "Gegeven" else a.why, a.takeIf { !it.granted() })
        onStep(1f)
        out
    }
}
