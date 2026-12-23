package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.Manifest
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** One setting presets can change. Values are always integers. */
enum class Knob(@param:androidx.annotation.StringRes val labelId: Int, val access: Access?, val range: List<Int> = listOf(0, 1), private val unit: String = "") {
    BRIGHTNESS(S.brightness, Access.WRITE_SETTINGS, listOf(5, 10, 15, 25, 40, 50, 60, 75, 100), "%"),
    AUTO_BRIGHTNESS(S.automatic_brightness, Access.WRITE_SETTINGS),
    TIMEOUT(S.screen_timeout, Access.WRITE_SETTINGS, listOf(15, 30, 60, 120, 300, 600, 1800), " s"),
    HAPTIC(S.touch_vibration, Access.WRITE_SETTINGS),
    SYNC(S.automatic_sync, null),
    DND(S.do_not_disturb, Access.DND),
    RINGER(S.ringer_mode, Access.DND, listOf(0, 1, 2)),
    ANIMATION(S.animation_speed, Access.SECURE, listOf(0, 50, 75, 100), "%"),
    BATTERY_SAVER(S.battery_saver_2, Access.SECURE),
    SAVER_TRIGGER(S.automatic_battery_saver, Access.SECURE, listOf(0, 15, 20, 30, 50), "%"),
    ADAPTIVE_BATTERY(S.adaptive_battery, Access.SECURE),
    WIFI_SCAN(S.background_wi_fi_scanning, Access.SECURE),
    BLE_SCAN(S.background_bluetooth_scanning, Access.SECURE),
    MOBILE_ALWAYS_ON(S.mobile_data_active_alongside_wi_fi, Access.SECURE),
    AOD(S.always_on_display, Access.SECURE),
    PICKUP(S.wake_display_on_pickup, Access.SECURE),
    EXTRA_DIM(S.extra_dim, Access.SECURE),
    LOCATION(S.location, Access.SECURE),
    DARK(S.dark_mode, Access.SHELL, listOf(1, 2)),
    REFRESH(S.refresh_rate, Access.SHELL, listOf(60, 90, 120, 144, 999), tr(S.hz)),
    BLUETOOTH(S.bluetooth, Access.SHELL),
    FAN(S.fan, Access.SHELL, listOf(0, 1, 2, 3, 4, 5)),
    FIXED_PERFORMANCE(S.fixed_performance_mode, Access.SHELL),
    RESTRICT_UNUSED(S.restrict_unused_apps, Access.SHELL),
    FAST_DOZE(S.deep_sleep_sooner, Access.SECURE),
    SAVER_BOOST(S.stronger_battery_saver, Access.SECURE),
    NOTIF_WAKE(S.wake_display_for_notifications, Access.SECURE),
    DATA_SAVER(S.data_saver, Access.SHELL),
    MOBILE_5G(S.n_5g, Access.SHELL),
    NFC(S.nfc, Access.SHELL),
    WIFI_WAKE(S.wifi_wake, Access.SECURE),
    TAP_WAKE(S.tap_wake, Access.SECURE);
    val label get() = tr(labelId)

    fun format(v: Int): String = when (this) {
        FAN -> if (v == 0) tr(S.off) else tr(S.level_of_5, v)
        RINGER -> listOf(tr(S.silent), tr(S.vibrate), tr(S.sound)).getOrElse(v) { "?" }
        DARK -> when (v) { 2 -> tr(S.on); 1 -> tr(S.off); else -> tr(S.automatic) }
        REFRESH -> when (v) { 999 -> tr(S.maximum); SystemControl.UNSET -> tr(S.default_); else -> tr(S.hz_2, v) }
        SAVER_TRIGGER -> if (v <= 0) tr(S.off) else "$v%"
        TIMEOUT -> if (v >= 86400) tr(S.never) else if (v >= 60) tr(S.min, v / 60) else "$v s"
        else -> when {
            v == SystemControl.UNSET -> tr(S.default_)
            range == listOf(0, 1) -> if (v == 1) tr(S.on) else tr(S.off)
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
        Knob.REFRESH -> if (maxRefresh <= 61) tr(S.this_display_only_supports_hz, maxRefresh) else null
        Knob.FAN -> if (!RedMagic.detected) tr(S.only_on_redmagic_devices_with_a) else null
        Knob.EXTRA_DIM -> if (Build.VERSION.SDK_INT < 31) tr(S.requires_android_12_or_newer) else null
        Knob.DARK -> if (Build.VERSION.SDK_INT < 29) tr(S.requires_android_10_or_newer) else null
        Knob.ADAPTIVE_BATTERY, Knob.RESTRICT_UNUSED -> if (Build.VERSION.SDK_INT < 28) tr(S.requires_android_9_or_newer) else null
        Knob.SAVER_BOOST -> if (Build.VERSION.SDK_INT < 29) tr(S.requires_android_10_or_newer) else null
        Knob.MOBILE_5G -> when {
            Build.VERSION.SDK_INT < 31 -> tr(S.requires_android_12_or_newer)
            !c.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) -> tr(S.this_device_has_no_mobile_network)
            else -> null
        }
        Knob.NFC -> if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)) tr(S.no_nfc) else null
        Knob.FIXED_PERFORMANCE -> if (Build.VERSION.SDK_INT < 30) tr(S.requires_android_11_or_newer) else null
        else -> null
    }

    /**
     * A setting whose current value cannot be read is never changed, because it could not be put back. Returns why, or null if [before] is known.
     * Fixed performance mode is write-only by design; standard Android has it off.
     */
    internal fun unreadable(k: Knob, before: Int?): Outcome? = when {
        before != null || k == Knob.FIXED_PERFORMANCE -> null
        !Shell.ready -> Outcome(k.label, Status.NEEDS_ACCESS, tr(S.unreadable_needs_shell, Access.SHELL.title), Access.SHELL)
        else -> Outcome(k.label, Status.UNSUPPORTED, tr(S.unreadable))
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
                Knob.FAST_DOZE -> tuned("device_idle_constants", DOZE)
                Knob.SAVER_BOOST -> tuned("battery_saver_constants", saverPolicy)
                Knob.DATA_SAVER -> if (!Shell.ready) null else Shell.exec("cmd", "netpolicy", "get", "restrict-background").out.let {
                    if ("enabled" in it) 1 else if ("disabled" in it) 0 else null }
                Knob.NFC -> android.nfc.NfcAdapter.getDefaultAdapter(c)?.let { if (it.isEnabled) 1 else 0 }
                Knob.MOBILE_5G -> networkMask()?.let { if (it and NR != 0L) 1 else 0 }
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
        Knob.NOTIF_WAKE -> "secure" to "doze_enabled"
        Knob.WIFI_WAKE -> "global" to "wifi_wakeup_enabled"
        Knob.TAP_WAKE -> "secure" to "double_tap_to_wake"
        Knob.EXTRA_DIM -> "secure" to "reduce_bright_colors_activated"
        Knob.LOCATION -> "secure" to "location_mode"
        Knob.BLUETOOTH -> "global" to "bluetooth_on"
        else -> null
    }

    /**
     * Android's own Doze timing keys. Standard is 30 minutes without use plus 30 minutes without motion; this is 5 minutes after the display goes off.
     * Calls, alarms and high-priority messages still come through.
     */
    private const val DOZE = "light_after_inactive_to=60000,inactive_to=300000,sensing_to=0,locating_to=0,motion_inactive_to=0,idle_after_inactive_to=0"

    /**
     * Android's own battery saver policy keys; they only take effect while battery saver is on. The first four differ from standard Android,
     * the rest is standard but switched off by some manufacturers. The names changed in Android 12.
     */
    private val saverPolicy: String get() = if (Build.VERSION.SDK_INT >= 31)
        "enable_brightness_adjustment=true,adjust_brightness_factor=0.7,disable_vibration=true,disable_animation=true,soundtrigger_mode=2,enable_datasaver=true," +
            "enable_quick_doze=true,force_all_apps_standby=true,force_background_check=true,disable_optional_sensors=true,disable_launch_boost=true,disable_aod=true"
        else "adjust_brightness_disabled=false,adjust_brightness_factor=0.7,vibration_disabled=true,animation_disabled=true,soundtrigger_disabled=true,datasaver_disabled=false," +
            "quick_doze_enabled=true,force_all_apps_standby=true,force_background_check=true,optional_sensors_disabled=true,launch_boost_disabled=true,aod_disabled=true"

    /** 1 = our values, 0 = factory values, null = the manufacturer uses its own values, which are left alone. */
    private suspend fun tuned(key: String, ours: String): Int? = when (raw("global", key)) { null, "", "null" -> 0; ours -> 1; else -> null }

    private suspend fun tune(key: String, ours: String, on: Boolean): Boolean {
        if (tuned(key, ours) == null) error(tr(S.the_manufacturer_already_uses_its_own))
        return put("global", key, if (on) ours else null)
    }

    /** Network types as Android prints them, in bit order. */
    private val networkNames = listOf("GPRS", "EDGE", "UMTS", "CDMA", "CDMA - EvDo rev. 0", "CDMA - EvDo rev. A", "CDMA - 1xRTT", "HSDPA", "HSUPA", "HSPA", "iDEN",
        "CDMA - EvDo rev. B", "LTE", "CDMA - eHRPD", "HSPA+", "GSM", "TD_SCDMA", "IWLAN", "LTE_CA", "NR")
    private const val NR = 1L shl 19

    /** Null if any name is unknown: then nothing is written, so no network type can get lost. */
    internal fun parseNetworks(out: String): Long? {
        val names = out.trim().lineSequence().lastOrNull().orEmpty().split('|').map { it.trim() }.filter { it.isNotEmpty() }
        if (names.isEmpty()) return null
        return names.fold(0L) { m, n -> val i = networkNames.indexOf(n); if (i < 0) return null; m or (1L shl i) }
    }

    private suspend fun networkMask(): Long? =
        if (!Shell.ready) null else Shell.exec("cmd", "phone", "get-allowed-network-types-for-users").takeIf { it.ok }?.let { parseNetworks(it.out) }

    /** Only switches the 5G bit; every other allowed network type stays as it is. */
    private suspend fun setNr(on: Boolean): Boolean {
        val now = networkMask() ?: error(tr(S.this_device_does_not_let_apps))
        val want = if (on) now or NR else now and NR.inv()
        if (want == 0L) error(tr(S.n_5g_is_the_only_allowed_network))
        Shell.exec("cmd", "phone", "set-allowed-network-types-for-users", want.toString(2))
        return networkMask() == want
    }

    /** Null means not set. Throws if the value cannot be read: some keys are restricted for regular apps and then need the shell. */
    private suspend fun raw(table: String, key: String): String? {
        val direct = runCatching { if (table == "global") Settings.Global.getString(cr, key) else Settings.Secure.getString(cr, key) }
        if (direct.isSuccess) return direct.getOrNull()
        val r = Shell.exec("settings", "get", table, key)
        if (!r.ok) error(r.out)
        return r.out.trim().takeIf { it != "null" }
    }

    private suspend fun get(table: String, key: String): Int = raw(table, key)?.toFloatOrNull()?.toInt() ?: UNSET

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
        if (k == Knob.RESTRICT_UNUSED && v == 1 && Access.USAGE.granted() && Access.SHELL.granted() && unusedApps().isEmpty())
            return@withContext Outcome(label, Status.ALREADY, tr(S.no_unused_apps_found))
        val before = read(k)
        if (before != null && same(k, before, v)) return@withContext Outcome(label, Status.ALREADY, tr(S.already_set))
        // Vibrate to sound is allowed without extra access; only silent affects Do Not Disturb.
        val needed = if (k == Knob.RINGER && v != 0 && before != 0) null else k.access
        if (needed != null && !needed.granted()) return@withContext Outcome(label, Status.NEEDS_ACCESS, tr(S.requires, needed.title), needed)
        unreadable(k, before)?.let { return@withContext it.copy(label = label) }
        val error = runCatching { if (write(k, v)) null else tr(S.android_refused_the_change) }.getOrElse { it.message ?: tr(S.unknown_error) }
        if (error != null) return@withContext Outcome(label, Status.FAILED, error)
        if (k == Knob.FIXED_PERFORMANCE) return@withContext Outcome(label, Status.DONE, tr(S.command_accepted_android_does_not_allow))
        var now = read(k)
        repeat(if (k == Knob.BLUETOOTH || k == Knob.NFC) 25 else 8) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        when {
            now == null || same(k, now!!, v) -> Outcome(label, Status.DONE, before?.let { tr(S.was, k.format(it)) } ?: "")
            k == Knob.BATTERY_SAVER && v == 1 -> Outcome(label, Status.FAILED, tr(S.android_does_not_allow_this_while))
            else -> Outcome(label, Status.FAILED, tr(S.the_device_kept_the_old_value, k.format(now!!)))
        }
    }

    /** Writes a value without comparing first and verifies it. Returns the error, or null on success. */
    suspend fun rewrite(k: Knob, v: Int): String? = withContext(Dispatchers.IO) {
        val err = runCatching { if (write(k, v)) null else tr(S.android_refused_the_change) }.getOrElse { it.message ?: tr(S.unknown_error) }
        if (err != null) return@withContext err
        var now = read(k)
        repeat(if (k == Knob.BLUETOOTH || k == Knob.NFC) 25 else 5) { if (now != null && !same(k, now!!, v)) { delay(150); now = read(k) } }
        if (now == null || same(k, now!!, v)) null else tr(S.the_device_stayed_at, k.format(now!!))
    }

    internal fun same(k: Knob, a: Int, b: Int) = when {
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
        Knob.FAST_DOZE -> tune("device_idle_constants", DOZE, v == 1)
        Knob.SAVER_BOOST -> tune("battery_saver_constants", saverPolicy, v == 1)
        Knob.DATA_SAVER -> Shell.exec("cmd", "netpolicy", "set", "restrict-background", if (v == 1) "true" else "false").ok
        Knob.NFC -> { Shell.exec("svc", "nfc", if (v == 1) "enable" else "disable"); true }
        Knob.MOBILE_5G -> setNr(v == 1)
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

    private suspend fun unusedApps() = AppsRepo.load().filter { it.unused && !it.protectedApp }.map { it.pkg }.toSet()

    private suspend fun restrictUnused(on: Boolean): Boolean {
        val bucket = if (!on) "rare" else if (Build.VERSION.SDK_INT >= 30) "restricted" else "rare"
        val targets = if (on) unusedApps()
            else Core.prefs.get(Prefs.RESTRICTED)
        if (on && !Access.USAGE.granted()) error(tr(S.also_requires_usage_access_to_recognize))
        val done = targets.filter { Shell.exec("am", "set-standby-bucket", it, bucket).ok }.toSet()
        Core.prefs.set(Prefs.RESTRICTED, if (on) done else emptySet())
        return !on || done.isNotEmpty()
    }

    suspend fun setFontScale(scale: Float): Boolean = withContext(Dispatchers.IO) {
        runCatching { Settings.System.putFloat(cr, Settings.System.FONT_SCALE, scale) }.getOrDefault(false)
    }
}
