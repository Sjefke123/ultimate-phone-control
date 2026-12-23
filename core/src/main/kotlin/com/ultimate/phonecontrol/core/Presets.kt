package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.Knob.*
import org.json.JSONObject

enum class PresetGroup(val title: String) { PROFILE("Profiles"), REDMAGIC("REDMAGIC"), PERFORMANCE("Performance"), BATTERY("Battery"), DAILY("Daily"), CUSTOM("Custom") }

data class Preset(val id: String, val name: String, val desc: String, val group: PresetGroup, val values: Map<Knob, Int>,
    /** What the user gives up. */
    val cost: String = "") {
    /** Battery first: never raises a value the user already had lower. */
    val saves get() = group == PresetGroup.BATTERY || id in setOf("p_ultra", "p_saver", "rm_maxbat")

    /** Without the fan on devices that have none. */
    fun relevant(): Map<Knob, Int> = if (RedMagic.detected) values else values - FAN

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("desc", desc).put("values", JSONObject(encodeKnobs(values)))

    companion object {
        /** Unknown settings or impossible values are skipped; imports are not trusted. */
        fun fromJson(s: String): Preset = JSONObject(s).let {
            Preset(it.getString("id").take(64), it.getString("name").take(60), it.optString("desc").take(200), PresetGroup.CUSTOM,
                decodeKnobs(it.getJSONObject("values").toString()).filter { (k, v) -> v in k.range || (k == BRIGHTNESS && v in 1..100) })
        }
    }
}

fun encodeKnobs(m: Map<Knob, Int>): String = JSONObject().apply { m.forEach { (k, v) -> put(k.name, v) } }.toString()

fun decodeKnobs(s: String): Map<Knob, Int> {
    val o = runCatching { JSONObject(s) }.getOrElse { return emptyMap() }
    return Knob.entries.filter { o.has(it.name) }.associateWith { o.optInt(it.name, SystemControl.UNSET) }
}

object Presets {
    private fun perf(id: String, name: String, desc: String, vararg v: Pair<Knob, Int>) = Preset(id, name, desc, PresetGroup.PERFORMANCE, mapOf(*v))
    private fun bat(id: String, name: String, desc: String, vararg v: Pair<Knob, Int>) = Preset(id, name, desc, PresetGroup.BATTERY, mapOf(*v))
    private fun day(id: String, name: String, desc: String, vararg v: Pair<Knob, Int>) = Preset(id, name, desc, PresetGroup.DAILY, mapOf(*v))

    private fun red(id: String, name: String, desc: String, vararg v: Pair<Knob, Int>) = Preset(id, name, desc, PresetGroup.REDMAGIC, mapOf(*v))

    /** The five main profiles. Everything else is a variation for a specific situation. */
    val profiles = listOf(
        Preset("p_ultra", "Ultimate Battery Saver", "Longest battery life. Display, radios and background apps all go to the lowest setting Android allows.", PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 1, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15,
            TIMEOUT to 15, ANIMATION to 0, AOD to 0, PICKUP to 0, NOTIF_WAKE to 0, HAPTIC to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0,
            BLUETOOTH to 0, LOCATION to 0, FAN to 0, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1),
            "Mail and social apps update only when opened. Bluetooth, location, 5G and vibration are off. Calls, SMS and alarms keep working."),
        Preset("p_saver", "Battery Saver", "Clearly longer battery life while everything you use stays available.", PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 1, SAVER_BOOST to 1, FAST_DOZE to 1, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 30, AOD to 0, PICKUP to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, FAN to 0, ADAPTIVE_BATTERY to 1),
            "The display is dimmer and 60 Hz, and some notifications arrive later. Sync, Bluetooth, location and 5G stay on."),
        Preset("p_balanced", "Balanced", "For every day: smooth, without waste in the background.", PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, SAVER_TRIGGER to 20, ADAPTIVE_BATTERY to 1, REFRESH to 120, AUTO_BRIGHTNESS to 1, TIMEOUT to 60, ANIMATION to 100, SYNC to 1, DND to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0, FAN to 0),
            "Nothing noticeable. Android switches battery saver on by itself at 20%."),
        Preset("p_gaming", "Gaming", "Smooth and uninterrupted: highest refresh rate, cooling and no notifications.", PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, TIMEOUT to 1800, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, HAPTIC to 0),
            "Uses more battery. Only priority notifications come through. Mail does not sync."),
        Preset("p_performance", "Performance", "Everything at maximum; battery life does not count.", PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, FAST_DOZE to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 50, TIMEOUT to 600),
            "Highest battery use and heat. Processor speed itself is controlled by Android and cannot be raised by an app."),
    )

    /** Tuned for the REDMAGIC 11 Air: 144 Hz AMOLED and built-in fan. */
    val redmagic = listOf(
        red("rm_beast", "Beast", "Everything at maximum, battery ignored: fixed 144 Hz, fan at 5, full brightness.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100,
            TIMEOUT to 1800, ANIMATION to 0, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0),
        red("rm_esport", "Esports 144", "Lowest latency for shooters: 144 Hz, fan at 4 and no background scanning.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, HAPTIC to 0, TIMEOUT to 1800),
        red("rm_marathon", "Long gaming 120", "120 Hz with full cooling: less heat, so performance is throttled later.",
            BATTERY_SAVER to 0, REFRESH to 120, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 60, DND to 1, SYNC to 0, TIMEOUT to 1800),
        red("rm_daily", "Daily 144", "Smooth display and fast animations, fan off.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, ANIMATION to 50, AUTO_BRIGHTNESS to 1, SYNC to 1, TIMEOUT to 120),
        red("rm_cool", "Cool down", "Fan at 5 and the display on low power until the device is cool again.",
            FAN to 5, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, SYNC to 0, TIMEOUT to 30),
        red("rm_maxbat", "Max battery", "Saves everything it can: fan off, 60 Hz, dark and no background scanning.",
            FAN to 0, BATTERY_SAVER to 1, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, AOD to 0,
            PICKUP to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, HAPTIC to 0, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1,
            SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, NOTIF_WAKE to 0),
    )

    val performance = listOf(
        perf("ultimate", "Ultimate Performance", "Highest Hz, full brightness and fast animations. Ignores the battery.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 50, TIMEOUT to 600),
        perf("extreme_perf", "Extreme Performance", "Like Ultimate, with all animations, sync and background scanning off as well.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 0, TIMEOUT to 1800,
            SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0),
        perf("competitive", "Competitive Gaming", "As little latency and distraction as possible: fixed Hz, no notifications, vibration or scanning.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, DND to 1, HAPTIC to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, TIMEOUT to 1800),
        perf("gaming_max", "Ultimate Gaming", "Maximum Hz, full brightness, full cooling and no notifications.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, TIMEOUT to 1800, SYNC to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0),
        perf("balanced_perf", "Balanced Performance", "High Hz with automatic brightness and normal sync.",
            BATTERY_SAVER to 0, REFRESH to 999, AUTO_BRIGHTNESS to 1, ANIMATION to 75, SYNC to 1, TIMEOUT to 120),
        perf("standard", "Standard", "Normal Android values.",
            BATTERY_SAVER to 0, ANIMATION to 100, AUTO_BRIGHTNESS to 1, SYNC to 1, DND to 0, TIMEOUT to 60, HAPTIC to 1, ADAPTIVE_BATTERY to 1, REFRESH to 120),
        perf("developer", "Developer", "Display stays on long, fast animations and all radios available.",
            BATTERY_SAVER to 0, ANIMATION to 50, TIMEOUT to 1800, SYNC to 1, MOBILE_ALWAYS_ON to 1, WIFI_SCAN to 1),
        perf("silent_perf", "Silent Performance", "High Hz without sound: fan off, ringer silent and no notifications.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, RINGER to 0, DND to 1, HAPTIC to 0, ANIMATION to 50),
        perf("gaming_balanced", "Gaming Balance", "Smooth gaming with moderate brightness.",
            BATTERY_SAVER to 0, REFRESH to 90, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, TIMEOUT to 600),
        perf("gaming_eco", "Gaming Eco", "60 Hz and lower brightness for longer sessions.",
            REFRESH to 60, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, TIMEOUT to 600, SYNC to 0),
        perf("snappy", "Fast interface", "Shorter animations: menus feel faster, the processor does not get faster.",
            ANIMATION to 50, HAPTIC to 1),
        perf("instant", "Instant (no animations)", "All system animations off.", ANIMATION to 0),
        perf("smooth", "Ultra smooth", "Fixed highest refresh rate with normal animations.",
            REFRESH to 999, ANIMATION to 100, BATTERY_SAVER to 0),
        perf("sustained", "Sustained performance", "Fixed performance mode: steady instead of peak performance, on devices that support it.",
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0),
        perf("benchmark", "Benchmark", "Fixed conditions for fair, repeatable measurements.",
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0, SYNC to 0, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, REFRESH to 999),
        perf("stream", "Video and streaming", "Display stays on long, bright picture and no interruptions.",
            DND to 1, TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, BATTERY_SAVER to 0),
        perf("work", "Productive", "Fast animations, sync on and a generous timeout.",
            ANIMATION to 50, SYNC to 1, TIMEOUT to 300, AUTO_BRIGHTNESS to 1, BATTERY_SAVER to 0),
        perf("low_latency", "Low latency", "For audio and competitive gaming: no background scanning and the highest Hz.",
            REFRESH to 999, WIFI_SCAN to 0, BLE_SCAN to 0, SYNC to 0, DND to 1, BATTERY_SAVER to 0),
    )

    val battery = listOf(
        bat("light_saver", "Light saving", "You barely notice it: shorter timeout and automatic brightness.",
            TIMEOUT to 60, AUTO_BRIGHTNESS to 1),
        bat("saver", "Everyday saver", "Battery saver, 60 Hz, dim display and no background scanning.",
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 30, AOD to 0, WIFI_SCAN to 0,
            BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1, SAVER_BOOST to 1),
        bat("extreme", "Extreme saver", "Everything on low power, including restricting unused apps.",
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, DARK to 2,
            HAPTIC to 0, SYNC to 0, AOD to 0, WIFI_SCAN to 0, BLE_SCAN to 0, RESTRICT_UNUSED to 1, PICKUP to 0, NOTIF_WAKE to 0, MOBILE_ALWAYS_ON to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("night_bat", "Night saver", "For the night, next to your bed without a charger.",
            BATTERY_SAVER to 1, DND to 1, SYNC to 0, AOD to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 15, NOTIF_WAKE to 0, WIFI_SCAN to 0, BLE_SCAN to 0, FAST_DOZE to 1, SAVER_BOOST to 1),
        bat("travel", "On the go", "Saves power, but sound, location and sync keep working.",
            BATTERY_SAVER to 1, TIMEOUT to 30, WIFI_SCAN to 0, BLE_SCAN to 0, REFRESH to 60, SYNC to 1),
        bat("charging", "Charging", "Low display usage, so more power goes to the battery.",
            TIMEOUT to 15, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60, SYNC to 0),
        bat("amoled", "AMOLED saver", "Dark mode and low brightness: black pixels use almost nothing on OLED.",
            DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, AOD to 0, TIMEOUT to 30),
        bat("screen", "Display saver", "Only tackles the display, usually the biggest consumer.",
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15, REFRESH to 60, AOD to 0, PICKUP to 0, NOTIF_WAKE to 0, DARK to 2),
        bat("radio", "Radios at rest", "Stops background scanning, keeps mobile data asleep while on Wi-Fi and uses 4G instead of 5G.",
            WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, MOBILE_5G to 0),
        bat("standby", "Long standby", "For when the phone will be left unused for a long time.",
            BATTERY_SAVER to 1, SYNC to 0, AOD to 0, PICKUP to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1, NOTIF_WAKE to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("background", "Restrict background", "Adaptive battery on and unused apps locked in the background.",
            BATTERY_SAVER to 1, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1, SYNC to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("auto30", "Automatic from 30%", "Android turns on battery saver itself below 30%.",
            SAVER_TRIGGER to 30, ADAPTIVE_BATTERY to 1),
        bat("offline", "Offline reading", "Bluetooth, location and sync off; turning on airplane mode yourself saves even more.",
            BLUETOOTH to 0, LOCATION to 0, SYNC to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60),
        bat("festival", "Day without charger", "Stay reachable for calls and texts, otherwise as little as possible.",
            BATTERY_SAVER to 1, SYNC to 0, BLUETOOTH to 0, LOCATION to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15,
            REFRESH to 60, AOD to 0, RINGER to 2, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, PICKUP to 0),
        bat("emergency", "Emergency reserve", "For the last few percent. Calls keep working.",
            BATTERY_SAVER to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 5, TIMEOUT to 15, ANIMATION to 0, HAPTIC to 0, SYNC to 0, BLUETOOTH to 0,
            LOCATION to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0, PICKUP to 0, DARK to 2, REFRESH to 60, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, NOTIF_WAKE to 0, MOBILE_ALWAYS_ON to 0),
        bat("office", "Office day", "Wi-Fi and sync on, vibration off and a low-power display.",
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, HAPTIC to 0, AOD to 0, MOBILE_ALWAYS_ON to 0, SYNC to 1),
        bat("sleep", "Deep sleep", "Only changes what happens with the display off: Android enters deep sleep after 5 minutes instead of an hour.",
            FAST_DOZE to 1, NOTIF_WAKE to 0, PICKUP to 0, AOD to 0, WIFI_SCAN to 0, BLE_SCAN to 0, ADAPTIVE_BATTERY to 1),
        bat("data", "Data saver", "Background apps use no mobile data and 5G is off. Good with weak reception.",
            DATA_SAVER to 1, MOBILE_5G to 0, MOBILE_ALWAYS_ON to 0, SYNC to 0),
        bat("gps", "Navigation saver", "Location stays on, everything else goes down.",
            LOCATION to 1, SYNC to 0, REFRESH to 60, WIFI_SCAN to 0, AUTO_BRIGHTNESS to 1, ANIMATION to 50),
    )

    val daily = listOf(
        day("balanced", "Balanced Mode", "Normal animations, automatic brightness and sync on.",
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, ANIMATION to 100, SYNC to 1, DND to 0, BATTERY_SAVER to 0),
        day("silent", "Silent Mode", "Ringer silent, Do Not Disturb on and no touch vibration.", RINGER to 0, DND to 1, HAPTIC to 0),
        day("night", "Night mode", "Dark, extra dim and no notifications.",
            DARK to 2, EXTRA_DIM to 1, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 30),
        day("reading", "Reading", "Display stays on long at a soft brightness.",
            TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, DND to 1, REFRESH to 60),
        day("outdoor", "Outside in the sun", "Maximum brightness and vibration on.",
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, HAPTIC to 1, TIMEOUT to 60),
    )

    val all = profiles + redmagic + performance + battery + daily
}
