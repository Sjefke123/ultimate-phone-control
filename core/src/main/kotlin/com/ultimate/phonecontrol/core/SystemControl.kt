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

/** One setting presets can change. Values are always integers. */
enum class Knob(val label: String, val access: Access?, val range: List<Int> = listOf(0, 1), private val unit: String = "") {
    BRIGHTNESS("Brightness", Access.WRITE_SETTINGS, listOf(5, 10, 15, 25, 40, 50, 60, 75, 100), "%"),
    AUTO_BRIGHTNESS("Automatic brightness", Access.WRITE_SETTINGS),
    TIMEOUT("Screen timeout", Access.WRITE_SETTINGS, listOf(15, 30, 60, 120, 300, 600, 1800), " s"),
    HAPTIC("Touch vibration", Access.WRITE_SETTINGS),
    SYNC("Automatic sync", null),
    DND("Do Not Disturb", Access.DND),
    RINGER("Ringer mode", Access.DND, listOf(0, 1, 2)),
    ANIMATION("Animation speed", Access.SECURE, listOf(0, 50, 75, 100), "%"),
    BATTERY_SAVER("Battery saver", Access.SECURE),
    SAVER_TRIGGER("Automatic battery saver", Access.SECURE, listOf(0, 15, 20, 30, 50), "%"),
    ADAPTIVE_BATTERY("Adaptive battery", Access.SECURE),
    WIFI_SCAN("Background Wi-Fi scanning", Access.SECURE),
    BLE_SCAN("Background Bluetooth scanning", Access.SECURE),
    MOBILE_ALWAYS_ON("Mobile data active alongside Wi-Fi", Access.SECURE),
    AOD("Always-on display", Access.SECURE),
    PICKUP("Wake display on pickup", Access.SECURE),
    EXTRA_DIM("Extra dim", Access.SECURE),
    LOCATION("Location", Access.SECURE),
    DARK("Dark mode", Access.SHELL, listOf(1, 2)),
    REFRESH("Refresh rate", Access.SHELL, listOf(60, 90, 120, 144, 999), " Hz"),
    BLUETOOTH("Bluetooth", Access.SHELL),
    FAN("Fan", Access.SHELL, listOf(0, 1, 2, 3, 4, 5)),
    FIXED_PERFORMANCE("Fixed performance mode", Access.SHELL),
    RESTRICT_UNUSED("Restrict unused apps", Access.SHELL);

    fun format(v: Int): String = when (this) {
        FAN -> if (v == 0) "Off" else "Level $v of 5"
        RINGER -> listOf("Silent", "Vibrate", "Sound").getOrElse(v) { "?" }
        DARK -> when (v) { 2 -> "On"; 1 -> "Off"; else -> "Automatic" }
        REFRESH -> when (v) { 999 -> "Maximum"; SystemControl.UNSET -> "Default"; else -> "$v Hz" }
        SAVER_TRIGGER -> if (v <= 0) "Off" else "$v%"
        TIMEOUT -> if (v >= 86400) "Never" else if (v >= 60) "${v / 60} min" else "$v s"
        else -> when {
            v == SystemControl.UNSET -> "Default"
            range == listOf(0, 1) -> if (v == 1) "On" else "Off"
            else -> "$v$unit"
        }
    }
}

/** Reads and writes system settings, checks the result and honestly reports what happened. */
object SystemControl {
    const val UNSET = -1
    private val c get() = Core.app
    private val cr get() = c.contentResolver

    val maxRefresh: Int get() {
        val d = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 60
        return d.supportedModes.maxOf { it.refreshRate }.roundToInt()
    }

    /** Reason why this device lacks a setting; null if it is supported. */
    fun unsupported(k: Knob): String? = when (k) {
        Knob.REFRESH -> if (maxRefresh <= 61) "This display only supports $maxRefresh Hz" else null
        Knob.FAN -> if (!RedMagic.detected) "Only on REDMAGIC devices with a fan" else null
        Knob.EXTRA_DIM -> if (Build.VERSION.SDK_INT < 31) "Requires Android 12 or newer" else null
        Knob.DARK -> if (Build.VERSION.SDK_INT < 29) "Requires Android 10 or newer" else null
        Knob.ADAPTIVE_BATTERY, Knob.RESTRICT_UNUSED -> if (Build.VERSION.SDK_INT < 28) "Requires Android 9 or newer" else null
        Knob.FIXED_PERFORMANCE -> if (Build.VERSION.SDK_INT < 30) "Requires Android 11 or newer" else null
        else -> null
    }

    /** Null means: this value cannot be read. */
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
        // Some keys are restricted for regular apps; then we read them through the shell.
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
        if (before != null && same(k, before, v)) return@withContext Outcome(label, Status.ALREADY, "Already set")
        // Vibrate to sound is allowed without extra access; only silent affects Do Not Disturb.
        val needed = if (k == Knob.RINGER && v != 0 && before != 0) null else k.access
        if (needed != null && !needed.granted()) return@withContext Outcome(label, Status.NEEDS_ACCESS, "Requires: ${needed.title}", needed)
        val error = runCatching { if (write(k, v)) null else "Android refused the change" }.getOrElse { it.message ?: "Unknown error" }
        if (error != null) return@withContext Outcome(label, Status.FAILED, error)
        if (k == Knob.FIXED_PERFORMANCE) return@withContext Outcome(label, Status.DONE, "Command accepted; Android does not allow reading the state back")
        var now = read(k)
        repeat(if (k == Knob.BLUETOOTH) 25 else 8) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        when {
            now == null || same(k, now!!, v) -> Outcome(label, Status.DONE, before?.let { "Was: ${k.format(it)}" } ?: "")
            k == Knob.BATTERY_SAVER && v == 1 -> Outcome(label, Status.FAILED, "Android does not turn this on while charging")
            else -> Outcome(label, Status.FAILED, "The device kept the old value (${k.format(now!!)})")
        }
    }

    /** Writes a value without comparing first and verifies it. Returns the error, or null on success. */
    suspend fun rewrite(k: Knob, v: Int): String? = withContext(Dispatchers.IO) {
        val err = runCatching { if (write(k, v)) null else "Android refused the change" }.getOrElse { it.message ?: "Unknown error" }
        if (err != null) return@withContext err
        var now = read(k)
        repeat(5) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        if (now == null || same(k, now!!, v)) null else "The device stayed at ${k.format(now!!)}"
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
        Knob.BLUETOOTH -> {
            // The exit code is unreliable across Android versions; reading back decides whether it worked.
            if (Build.VERSION.SDK_INT >= 33) Shell.exec("cmd", "bluetooth_manager", if (v == 1) "enable" else "disable")
            else Shell.exec("svc", "bluetooth", if (v == 1) "enable" else "disable")
            true
        }
        Knob.FIXED_PERFORMANCE -> Shell.exec("cmd", "power", "set-fixed-performance-mode-enabled", if (v == 1) "true" else "false").ok
        Knob.RESTRICT_UNUSED -> restrictUnused(v == 1)
        else -> stored(k)!!.let { (t, key) -> put(t, key, if (v == UNSET) null else "$v") }
    }

    /** Some brands use their own key. Only change it if the device already uses that key with a Hz value. */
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
        if (on && !Access.USAGE.granted()) error("Also requires usage access to recognize unused apps")
        if (on && targets.isEmpty()) error("No unused apps found to restrict")
        val done = targets.filter { Shell.exec("am", "set-standby-bucket", it, bucket).ok }.toSet()
        Core.prefs.set(Prefs.RESTRICTED, if (on) done else emptySet())
        return !on || done.isNotEmpty()
    }

    suspend fun setFontScale(scale: Float): Boolean = withContext(Dispatchers.IO) {
        runCatching { Settings.System.putFloat(cr, Settings.System.FONT_SCALE, scale) }.getOrDefault(false)
    }
}

/** Applies changes as transactions and keeps the original values, so everything can be reverted. */
object PresetEngine {
    private val lock = Mutex()

    private suspend fun change(k: Knob, v: Int, source: String, track: Boolean = true): Outcome {
        val before = SystemControl.read(k) ?: if (k == Knob.FIXED_PERFORMANCE) 0 else null
        var r = SystemControl.apply(k, v)
        if (r.status == Status.FAILED && before != null) {
            // Failed but possibly half applied: automatically put the old value back.
            val now = SystemControl.read(k)
            if (now != null && now != before) {
                val back = SystemControl.rewrite(k, before) == null
                r = r.copy(detail = r.detail + if (back) "; old value restored automatically" else "; restore failed, please check this yourself")
            }
        }
        if (track && r.status == Status.DONE && before != null) {
            val base = decodeKnobs(Core.prefs.get(Prefs.BASELINE)).toMutableMap()
            if (base.putIfAbsent(k, before) == null) Core.prefs.set(Prefs.BASELINE, encodeKnobs(base))
        }
        if (r.status != Status.ALREADY)
            Core.db.dao().add(Tx(time = System.currentTimeMillis(), source = source, knob = k.name, oldValue = before, newValue = v,
                status = r.status.name, detail = r.detail, access = k.access?.title ?: "None"))
        return r
    }

    suspend fun apply(p: Preset): List<Outcome> = lock.withLock {
        val results = p.relevant().map { (k, v) -> change(k, v, p.name) }
        if (results.any { it.status == Status.DONE || it.status == Status.ALREADY }) Core.prefs.set(Prefs.ACTIVE_PRESET, p.id)
        Core.db.dao().trimTx()
        results
    }

    suspend fun applyOne(k: Knob, v: Int, source: String = "Manual"): Outcome = lock.withLock { change(k, v, source) }

    /** Reverts exactly one earlier change. */
    suspend fun revert(t: Tx): Outcome = lock.withLock {
        val k = Knob.entries.find { it.name == t.knob }
        val old = t.oldValue
        if (k == null || old == null) return@withLock Outcome(t.knob, Status.UNSUPPORTED, "The old value is unknown")
        val r = change(k, old, "Revert")
        if (r.status == Status.DONE || r.status == Status.ALREADY) Core.db.dao().markReverted(t.id)
        r
    }

    suspend fun restore(): List<Outcome> = lock.withLock {
        val base = decodeKnobs(Core.prefs.get(Prefs.BASELINE))
        // Only set manual brightness after the automatic mode is restored.
        val results = base.entries.sortedBy { it.key == Knob.BRIGHTNESS }.map { (k, v) -> k to change(k, v, "Restore", track = false) }
        val left = results.filter { it.second.status == Status.FAILED || it.second.status == Status.NEEDS_ACCESS }.map { it.first }
        Core.prefs.set(Prefs.BASELINE, encodeKnobs(base.filterKeys { it in left }))
        Core.prefs.set(Prefs.ACTIVE_PRESET, "")
        results.map { it.second }
    }

    suspend fun find(id: String): Preset? = Presets.all.find { it.id == id }
        ?: Core.db.dao().presets().first().mapNotNull { runCatching { Preset.fromJson(it.json) }.getOrNull() }.find { it.id == id }
}
