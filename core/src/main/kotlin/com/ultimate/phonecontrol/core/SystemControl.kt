package com.ultimate.phonecontrol.core

import android.Manifest
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.ContentResolver
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** Eén instelling die presets kunnen aanpassen. Waarden zijn altijd gehele getallen. */
enum class Knob(val label: String, val access: Access?, val range: List<Int> = listOf(0, 1), private val unit: String = "") {
    BRIGHTNESS("Helderheid", Access.WRITE_SETTINGS, listOf(5, 10, 15, 25, 40, 50, 60, 75, 100), "%"),
    AUTO_BRIGHTNESS("Automatische helderheid", Access.WRITE_SETTINGS),
    TIMEOUT("Schermtime-out", Access.WRITE_SETTINGS, listOf(15, 30, 60, 120, 300, 600, 1800), " s"),
    HAPTIC("Trillen bij aanraking", Access.WRITE_SETTINGS),
    SYNC("Automatisch synchroniseren", null),
    DND("Niet storen", Access.DND),
    RINGER("Beltoonmodus", Access.DND, listOf(0, 1, 2)),
    ANIMATION("Animatiesnelheid", Access.SECURE, listOf(0, 50, 75, 100), "%"),
    BATTERY_SAVER("Batterijbesparing", Access.SECURE),
    SAVER_TRIGGER("Batterijbesparing automatisch bij", Access.SECURE, listOf(0, 15, 20, 30, 50), "%"),
    ADAPTIVE_BATTERY("Adaptieve batterij", Access.SECURE),
    WIFI_SCAN("Wifi-scannen op achtergrond", Access.SECURE),
    BLE_SCAN("Bluetooth-scannen op achtergrond", Access.SECURE),
    MOBILE_ALWAYS_ON("Mobiele data actief naast wifi", Access.SECURE),
    AOD("Always-on display", Access.SECURE),
    PICKUP("Scherm wekken bij oppakken", Access.SECURE),
    EXTRA_DIM("Extra dimmen", Access.SECURE),
    LOCATION("Locatie", Access.SECURE),
    DARK("Donkere modus", Access.SHELL, listOf(1, 2)),
    REFRESH("Verversingssnelheid", Access.SHELL, listOf(60, 90, 120, 144, 999), " Hz"),
    BLUETOOTH("Bluetooth", Access.SHELL),
    FAN("Ventilator", Access.SHELL, listOf(0, 1, 2, 3, 4, 5)),
    FIXED_PERFORMANCE("Vaste prestatiemodus", Access.SHELL),
    RESTRICT_UNUSED("Ongebruikte apps beperken", Access.SHELL);

    fun format(v: Int): String = when (this) {
        FAN -> if (v == 0) "Uit" else "Stand $v van 5"
        RINGER -> listOf("Stil", "Trillen", "Geluid").getOrElse(v) { "?" }
        DARK -> when (v) { 2 -> "Aan"; 1 -> "Uit"; else -> "Automatisch" }
        REFRESH -> when (v) { 999 -> "Maximaal"; SystemControl.UNSET -> "Standaard"; else -> "$v Hz" }
        SAVER_TRIGGER -> if (v <= 0) "Uit" else "$v%"
        TIMEOUT -> if (v >= 60) "${v / 60} min" else "$v s"
        else -> when {
            v == SystemControl.UNSET -> "Standaard"
            range == listOf(0, 1) -> if (v == 1) "Aan" else "Uit"
            else -> "$v$unit"
        }
    }
}

/** Leest en schrijft systeeminstellingen, controleert het resultaat en meldt eerlijk wat er gebeurde. */
object SystemControl {
    const val UNSET = -1
    private val c get() = Core.app
    private val cr get() = c.contentResolver

    val maxRefresh: Int get() {
        val d = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 60
        return d.supportedModes.maxOf { it.refreshRate }.roundToInt()
    }

    /** Reden waarom dit toestel een instelling niet heeft; null als ze ondersteund is. */
    fun unsupported(k: Knob): String? = when (k) {
        Knob.REFRESH -> if (maxRefresh <= 61) "Dit scherm ondersteunt alleen $maxRefresh Hz" else null
        Knob.FAN -> if (!RedMagic.detected) "Alleen op REDMAGIC-toestellen met ventilator" else null
        Knob.EXTRA_DIM -> if (Build.VERSION.SDK_INT < 31) "Vereist Android 12 of nieuwer" else null
        Knob.DARK -> if (Build.VERSION.SDK_INT < 29) "Vereist Android 10 of nieuwer" else null
        Knob.ADAPTIVE_BATTERY, Knob.RESTRICT_UNUSED -> if (Build.VERSION.SDK_INT < 28) "Vereist Android 9 of nieuwer" else null
        Knob.FIXED_PERFORMANCE -> if (Build.VERSION.SDK_INT < 30) "Vereist Android 11 of nieuwer" else null
        else -> null
    }

    /** Null betekent: deze waarde kan niet gelezen worden. */
    suspend fun read(k: Knob): Int? = withContext(Dispatchers.IO) {
        runCatching {
            when (k) {
                Knob.BRIGHTNESS -> (Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) * 100f / 255).roundToInt()
                Knob.AUTO_BRIGHTNESS -> Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE)
                Knob.TIMEOUT -> Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT) / 1000
                Knob.HAPTIC -> Settings.System.getInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
                Knob.SYNC -> if (ContentResolver.getMasterSyncAutomatically()) 1 else 0
                Knob.DND -> if (c.getSystemService(NotificationManager::class.java).currentInterruptionFilter >
                    NotificationManager.INTERRUPTION_FILTER_ALL) 1 else 0
                Knob.RINGER -> c.getSystemService(AudioManager::class.java).ringerMode
                Knob.ANIMATION -> (Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) * 100).roundToInt()
                Knob.BATTERY_SAVER -> if (c.getSystemService(PowerManager::class.java).isPowerSaveMode) 1 else 0
                Knob.DARK -> c.getSystemService(UiModeManager::class.java).nightMode
                Knob.LOCATION -> if (get("secure", "location_mode") == 0) 0 else 1
                Knob.REFRESH -> {
                    val peak = shellFloat("peak_refresh_rate")
                    val min = shellFloat("min_refresh_rate")
                    when {
                        !Shell.ready -> null
                        peak == null -> UNSET
                        min != null && min >= maxRefresh - 1 -> 999
                        else -> peak.roundToInt()
                    }
                }
                Knob.FAN -> RedMagic.fanLevel()
                Knob.FIXED_PERFORMANCE -> null
                Knob.RESTRICT_UNUSED -> if (Core.prefs.get(Prefs.RESTRICTED).isEmpty()) 0 else 1
                else -> stored(k)?.let { (table, key) -> get(table, key) }
            }
        }.getOrNull()
    }

    private fun stored(k: Knob): Pair<String, String>? = when (k) {
        Knob.SAVER_TRIGGER -> "global" to "low_power_trigger_level"
        Knob.ADAPTIVE_BATTERY -> "global" to "adaptive_battery_management_enabled"
        Knob.WIFI_SCAN -> "global" to "wifi_scan_always_enabled"
        Knob.BLE_SCAN -> "global" to "ble_scan_always_enabled"
        Knob.MOBILE_ALWAYS_ON -> "global" to "mobile_data_always_on"
        Knob.AOD -> "secure" to "doze_always_on"
        Knob.PICKUP -> "secure" to "doze_pulse_on_pick_up"
        Knob.EXTRA_DIM -> "secure" to "reduce_bright_colors_activated"
        Knob.LOCATION -> "secure" to "location_mode"
        Knob.BLUETOOTH -> "global" to "bluetooth_on"
        else -> null
    }

    private suspend fun get(table: String, key: String): Int {
        // Sommige sleutels zijn voor gewone apps afgeschermd; dan lezen we ze via de shell.
        val direct = runCatching {
            if (table == "global") Settings.Global.getString(cr, key) else Settings.Secure.getString(cr, key)
        }
        val raw = if (direct.isSuccess) direct.getOrNull() else Shell.exec("settings", "get", table, key).out.trim()
        return raw?.toFloatOrNull()?.toInt() ?: UNSET
    }

    private suspend fun shellFloat(key: String) = Shell.exec("settings", "get", "system", key).out.trim().toFloatOrNull()

    suspend fun put(table: String, key: String, value: String?): Boolean {
        if (c.has(Manifest.permission.WRITE_SECURE_SETTINGS) && table != "system") {
            val ok = runCatching {
                if (table == "global") Settings.Global.putString(cr, key, value) else Settings.Secure.putString(cr, key, value)
            }.getOrDefault(false)
            if (ok) return true
        }
        return (if (value == null) Shell.exec("settings", "delete", table, key)
            else Shell.exec("settings", "put", table, key, value)).ok
    }

    suspend fun apply(k: Knob, v: Int): Outcome = withContext(Dispatchers.IO) {
        val label = "${k.label}: ${k.format(v)}"
        unsupported(k)?.let { return@withContext Outcome(label, Status.UNSUPPORTED, it) }
        val before = read(k)
        if (before != null && same(k, before, v)) return@withContext Outcome(label, Status.ALREADY, "Stond al goed")
        // Van trillen naar geluid mag zonder extra toegang; alleen stil raakt Niet storen.
        val needed = if (k == Knob.RINGER && v != 0 && before != 0) null else k.access
        if (needed != null && !needed.granted()) return@withContext Outcome(label, Status.NEEDS_ACCESS, "Vereist: ${needed.title}", needed)
        val error = runCatching { if (write(k, v)) null else "Android weigerde de wijziging" }.getOrElse { it.message ?: "Onbekende fout" }
        if (error != null) return@withContext Outcome(label, Status.FAILED, error)
        if (k == Knob.FIXED_PERFORMANCE) return@withContext Outcome(label, Status.DONE, "Opdracht geaccepteerd; Android laat de status niet teruglezen")
        var now = read(k)
        repeat(8) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        when {
            now == null || same(k, now!!, v) -> Outcome(label, Status.DONE, before?.let { "Was: ${k.format(it)}" } ?: "")
            k == Knob.BATTERY_SAVER && v == 1 -> Outcome(label, Status.FAILED, "Android zet dit niet aan tijdens het laden")
            else -> Outcome(label, Status.FAILED, "Het toestel hield de oude waarde aan (${k.format(now!!)})")
        }
    }

    /** Schrijft een waarde zonder vooraf te vergelijken en controleert die. Geeft de fout terug, of null bij succes. */
    suspend fun rewrite(k: Knob, v: Int): String? = withContext(Dispatchers.IO) {
        val err = runCatching { if (write(k, v)) null else "Android weigerde de wijziging" }.getOrElse { it.message ?: "Onbekende fout" }
        if (err != null) return@withContext err
        var now = read(k)
        repeat(5) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        if (now == null || same(k, now!!, v)) null else "Het toestel hield ${k.format(now!!)} aan"
    }

    private fun same(k: Knob, a: Int, b: Int) = when {
        k == Knob.BRIGHTNESS -> abs(a - b) <= 1
        k == Knob.SAVER_TRIGGER -> maxOf(a, 0) == maxOf(b, 0)
        else -> a == b
    }

    private suspend fun write(k: Knob, v: Int): Boolean = when (k) {
        Knob.BRIGHTNESS -> Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (v * 255 / 100f).roundToInt().coerceIn(1, 255))
        Knob.AUTO_BRIGHTNESS -> Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, v)
        Knob.TIMEOUT -> Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, v * 1000)
        Knob.HAPTIC -> Settings.System.putInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, v)
        Knob.SYNC -> { ContentResolver.setMasterSyncAutomatically(v == 1); true }
        Knob.DND -> {
            c.getSystemService(NotificationManager::class.java).setInterruptionFilter(
                if (v == 1) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
            true
        }
        Knob.RINGER -> { c.getSystemService(AudioManager::class.java).ringerMode = v; true }
        Knob.ANIMATION -> (v / 100f).toString().let { s ->
            listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").all { put("global", it, s) }
        }
        Knob.BATTERY_SAVER ->
            if (Shell.ready && Build.VERSION.SDK_INT >= 28) Shell.exec("cmd", "power", "set-mode", "$v").ok else put("global", "low_power", "$v")
        Knob.LOCATION -> put("secure", "location_mode", if (v == 1) "3" else "0")
        Knob.DARK -> Shell.exec("cmd", "uimode", "night", when (v) { 2 -> "yes"; 1 -> "no"; else -> "auto" }).ok
        Knob.REFRESH -> vendorRefresh(v) && when (v) {
            UNSET -> put("system", "peak_refresh_rate", null) && put("system", "min_refresh_rate", null)
            999 -> put("system", "peak_refresh_rate", "$maxRefresh.0") && put("system", "min_refresh_rate", "$maxRefresh.0")
            else -> put("system", "peak_refresh_rate", "$v.0") && put("system", "min_refresh_rate", null)
        }
        Knob.FAN -> RedMagic.setFan(v)
        Knob.BLUETOOTH -> Shell.exec("svc", "bluetooth", if (v == 1) "enable" else "disable").ok
        Knob.FIXED_PERFORMANCE -> Shell.exec("cmd", "power", "set-fixed-performance-mode-enabled", if (v == 1) "true" else "false").ok
        Knob.RESTRICT_UNUSED -> restrictUnused(v == 1)
        else -> stored(k)!!.let { (t, key) -> put(t, key, if (v == UNSET) null else "$v") }
    }

    /** Sommige merken volgen een eigen sleutel. Alleen aanpassen als het toestel die sleutel al met een Hz-waarde gebruikt. */
    private suspend fun vendorRefresh(v: Int): Boolean {
        for ((table, key) in DeviceProfiles.current.refreshKeys) {
            val now = Shell.exec("settings", "get", table, key).out.trim().toFloatOrNull()?.toInt() ?: continue
            if (now >= 30) put(table, key, "${if (v == 999 || v == UNSET) maxRefresh else v}")
        }
        return true
    }

    private suspend fun restrictUnused(on: Boolean): Boolean {
        val bucket = if (!on) "rare" else if (Build.VERSION.SDK_INT >= 30) "restricted" else "rare"
        val targets = if (on) AppsRepo.load().filter { it.unused && !it.protectedApp }.map { it.pkg }.toSet()
            else Core.prefs.get(Prefs.RESTRICTED)
        if (on && !Access.USAGE.granted()) error("Vereist ook gebruikstoegang om ongebruikte apps te herkennen")
        if (on && targets.isEmpty()) error("Geen ongebruikte apps gevonden om te beperken")
        val done = targets.filter { Shell.exec("am", "set-standby-bucket", it, bucket).ok }.toSet()
        Core.prefs.set(Prefs.RESTRICTED, if (on) done else emptySet())
        return !on || done.isNotEmpty()
    }

    suspend fun setFontScale(scale: Float): Boolean = withContext(Dispatchers.IO) {
        runCatching { Settings.System.putFloat(cr, Settings.System.FONT_SCALE, scale) }.getOrDefault(false)
    }
}

/** Past wijzigingen toe als transacties en bewaart de oorspronkelijke waarden, zodat alles terug te draaien is. */
object PresetEngine {
    private val lock = Mutex()

    private suspend fun change(k: Knob, v: Int, source: String, track: Boolean = true): Outcome {
        val before = SystemControl.read(k) ?: if (k == Knob.FIXED_PERFORMANCE) 0 else null
        var r = SystemControl.apply(k, v)
        if (r.status == Status.FAILED && before != null) {
            // Mislukt maar mogelijk half doorgevoerd: zet de oude waarde automatisch terug.
            val now = SystemControl.read(k)
            if (now != null && now != before) {
                val back = SystemControl.rewrite(k, before) == null
                r = r.copy(detail = r.detail + if (back) "; oude waarde automatisch hersteld" else "; herstel mislukt, controleer dit zelf")
            }
        }
        if (track && r.status == Status.DONE && before != null) {
            val base = decodeKnobs(Core.prefs.get(Prefs.BASELINE)).toMutableMap()
            if (base.putIfAbsent(k, before) == null) Core.prefs.set(Prefs.BASELINE, encodeKnobs(base))
        }
        if (r.status != Status.ALREADY)
            Core.db.dao().add(Tx(time = System.currentTimeMillis(), source = source, knob = k.name, oldValue = before, newValue = v,
                status = r.status.name, detail = r.detail, access = k.access?.title ?: "Geen"))
        return r
    }

    suspend fun apply(p: Preset): List<Outcome> = lock.withLock {
        val results = p.values.map { (k, v) -> change(k, v, p.name) }
        if (results.any { it.status == Status.DONE || it.status == Status.ALREADY }) Core.prefs.set(Prefs.ACTIVE_PRESET, p.id)
        Core.db.dao().trimTx()
        results
    }

    suspend fun applyOne(k: Knob, v: Int, source: String = "Handmatig"): Outcome = lock.withLock { change(k, v, source) }

    /** Draait precies één eerdere wijziging terug. */
    suspend fun revert(t: Tx): Outcome = lock.withLock {
        val k = Knob.entries.find { it.name == t.knob }
        val old = t.oldValue
        if (k == null || old == null) return@withLock Outcome(t.knob, Status.UNSUPPORTED, "De oude waarde is niet bekend")
        val r = change(k, old, "Terugdraaien")
        if (r.status == Status.DONE || r.status == Status.ALREADY) Core.db.dao().markReverted(t.id)
        r
    }

    suspend fun restore(): List<Outcome> = lock.withLock {
        val base = decodeKnobs(Core.prefs.get(Prefs.BASELINE))
        // Handmatige helderheid pas zetten nadat de automatische stand is hersteld.
        val results = base.entries.sortedBy { it.key == Knob.BRIGHTNESS }.map { (k, v) -> k to change(k, v, "Herstel", track = false) }
        val left = results.filter { it.second.status == Status.FAILED || it.second.status == Status.NEEDS_ACCESS }.map { it.first }
        Core.prefs.set(Prefs.BASELINE, encodeKnobs(base.filterKeys { it in left }))
        Core.prefs.set(Prefs.ACTIVE_PRESET, "")
        results.map { it.second }
    }

    suspend fun find(id: String): Preset? = Presets.all.find { it.id == id }
        ?: Core.db.dao().presets().first().mapNotNull { runCatching { Preset.fromJson(it.json) }.getOrNull() }.find { it.id == id }
}
