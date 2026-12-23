package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.Knob.*
import org.json.JSONObject

enum class PresetGroup(@param:androidx.annotation.StringRes val titleId: Int) { PROFILE(S.profiles), REDMAGIC(S.redmagic), PERFORMANCE(S.performance), BATTERY(S.battery), DAILY(S.daily), CUSTOM(S.custom);
    val title get() = tr(titleId)
}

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
        Preset("p_ultra", tr(S.ultimate_battery_saver), tr(S.longest_battery_life_display_radios_and), PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 1, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15,
            TIMEOUT to 15, ANIMATION to 0, AOD to 0, PICKUP to 0, NOTIF_WAKE to 0, HAPTIC to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0,
            BLUETOOTH to 0, NFC to 0, WIFI_WAKE to 0, TAP_WAKE to 0, LOCATION to 0, FAN to 0, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1),
            tr(S.mail_and_social_apps_update_only)),
        Preset("p_saver", tr(S.battery_saver), tr(S.clearly_longer_battery_life_while_everything), PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 1, SAVER_BOOST to 1, FAST_DOZE to 1, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 30, AOD to 0, PICKUP to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0, WIFI_WAKE to 0, MOBILE_ALWAYS_ON to 0, FAN to 0, ADAPTIVE_BATTERY to 1),
            tr(S.the_display_is_dimmer_and_60)),
        Preset("p_balanced", tr(S.balanced), tr(S.for_every_day_smooth_without_waste), PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, SAVER_TRIGGER to 20, ADAPTIVE_BATTERY to 1, REFRESH to 120, AUTO_BRIGHTNESS to 1, TIMEOUT to 60, ANIMATION to 100, SYNC to 1, DND to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0, FAN to 0),
            tr(S.nothing_noticeable_android_switches_battery_save)),
        Preset("p_gaming", tr(S.gaming), tr(S.smooth_and_uninterrupted_highest_refresh_rate), PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, TIMEOUT to 1800, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, HAPTIC to 0),
            tr(S.uses_more_battery_only_priority_notifications)),
        Preset("p_performance", tr(S.performance), tr(S.everything_at_maximum_battery_life_does), PresetGroup.PROFILE, mapOf(
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, FAST_DOZE to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 50, TIMEOUT to 600),
            tr(S.highest_battery_use_and_heat_processor)),
    )

    /** Tuned for the REDMAGIC 11 Air: 144 Hz AMOLED and built-in fan. */
    val redmagic = listOf(
        red("rm_beast", tr(S.beast), tr(S.everything_at_maximum_battery_ignored_fixed),
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100,
            TIMEOUT to 1800, ANIMATION to 0, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0),
        red("rm_esport", tr(S.esports_144), tr(S.lowest_latency_for_shooters_144_hz),
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, HAPTIC to 0, TIMEOUT to 1800),
        red("rm_marathon", tr(S.long_gaming_120), tr(S.n_120_hz_with_full_cooling_less),
            BATTERY_SAVER to 0, REFRESH to 120, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 60, DND to 1, SYNC to 0, TIMEOUT to 1800),
        red("rm_daily", tr(S.daily_144), tr(S.smooth_display_and_fast_animations_fan),
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, ANIMATION to 50, AUTO_BRIGHTNESS to 1, SYNC to 1, TIMEOUT to 120),
        red("rm_cool", tr(S.cool_down), tr(S.fan_at_5_and_the_display),
            FAN to 5, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, SYNC to 0, TIMEOUT to 30),
        red("rm_maxbat", tr(S.max_battery), tr(S.saves_everything_it_can_fan_off),
            FAN to 0, BATTERY_SAVER to 1, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, AOD to 0,
            PICKUP to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, HAPTIC to 0, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1,
            SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, NOTIF_WAKE to 0),
    )

    val performance = listOf(
        perf("ultimate", tr(S.ultimate_performance), tr(S.highest_hz_full_brightness_and_fast),
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 50, TIMEOUT to 600),
        perf("extreme_perf", tr(S.extreme_performance), tr(S.like_ultimate_with_all_animations_sync),
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 0, TIMEOUT to 1800,
            SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0),
        perf("competitive", tr(S.competitive_gaming), tr(S.as_little_latency_and_distraction_as),
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, DND to 1, HAPTIC to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, TIMEOUT to 1800),
        perf("gaming_max", tr(S.ultimate_gaming), tr(S.maximum_hz_full_brightness_full_cooling),
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, TIMEOUT to 1800, SYNC to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0),
        perf("balanced_perf", tr(S.balanced_performance), tr(S.high_hz_with_automatic_brightness_and),
            BATTERY_SAVER to 0, REFRESH to 999, AUTO_BRIGHTNESS to 1, ANIMATION to 75, SYNC to 1, TIMEOUT to 120),
        perf("standard", tr(S.standard), tr(S.normal_android_values),
            BATTERY_SAVER to 0, ANIMATION to 100, AUTO_BRIGHTNESS to 1, SYNC to 1, DND to 0, TIMEOUT to 60, HAPTIC to 1, ADAPTIVE_BATTERY to 1, REFRESH to 120),
        perf("developer", tr(S.developer), tr(S.display_stays_on_long_fast_animations),
            BATTERY_SAVER to 0, ANIMATION to 50, TIMEOUT to 1800, SYNC to 1, MOBILE_ALWAYS_ON to 1, WIFI_SCAN to 1),
        perf("silent_perf", tr(S.silent_performance), tr(S.high_hz_without_sound_fan_off),
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, RINGER to 0, DND to 1, HAPTIC to 0, ANIMATION to 50),
        perf("gaming_balanced", tr(S.gaming_balance), tr(S.smooth_gaming_with_moderate_brightness),
            BATTERY_SAVER to 0, REFRESH to 90, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, TIMEOUT to 600),
        perf("gaming_eco", tr(S.gaming_eco), tr(S.n_60_hz_and_lower_brightness_for),
            REFRESH to 60, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, TIMEOUT to 600, SYNC to 0),
        perf("snappy", tr(S.fast_interface), tr(S.shorter_animations_menus_feel_faster_the),
            ANIMATION to 50, HAPTIC to 1),
        perf("instant", tr(S.instant_no_animations), tr(S.all_system_animations_off), ANIMATION to 0),
        perf("smooth", tr(S.ultra_smooth), tr(S.fixed_highest_refresh_rate_with_normal),
            REFRESH to 999, ANIMATION to 100, BATTERY_SAVER to 0),
        perf("sustained", tr(S.sustained_performance), tr(S.fixed_performance_mode_steady_instead_of),
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0),
        perf("benchmark", tr(S.benchmark), tr(S.fixed_conditions_for_fair_repeatable_measurement),
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0, SYNC to 0, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, REFRESH to 999),
        perf("stream", tr(S.video_and_streaming), tr(S.display_stays_on_long_bright_picture),
            DND to 1, TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, BATTERY_SAVER to 0),
        perf("work", tr(S.productive), tr(S.fast_animations_sync_on_and_a),
            ANIMATION to 50, SYNC to 1, TIMEOUT to 300, AUTO_BRIGHTNESS to 1, BATTERY_SAVER to 0),
        perf("low_latency", tr(S.low_latency), tr(S.for_audio_and_competitive_gaming_no),
            REFRESH to 999, WIFI_SCAN to 0, BLE_SCAN to 0, SYNC to 0, DND to 1, BATTERY_SAVER to 0),
    )

    val battery = listOf(
        bat("light_saver", tr(S.light_saving), tr(S.you_barely_notice_it_shorter_timeout),
            TIMEOUT to 60, AUTO_BRIGHTNESS to 1),
        bat("saver", tr(S.everyday_saver), tr(S.battery_saver_60_hz_dim_display),
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 30, AOD to 0, WIFI_SCAN to 0,
            BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1, SAVER_BOOST to 1),
        bat("extreme", tr(S.extreme_saver), tr(S.everything_on_low_power_including_restricting),
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, DARK to 2,
            HAPTIC to 0, SYNC to 0, AOD to 0, WIFI_SCAN to 0, BLE_SCAN to 0, RESTRICT_UNUSED to 1, PICKUP to 0, NOTIF_WAKE to 0, MOBILE_ALWAYS_ON to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("night_bat", tr(S.night_saver), tr(S.for_the_night_next_to_your),
            BATTERY_SAVER to 1, DND to 1, SYNC to 0, AOD to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 15, NOTIF_WAKE to 0, WIFI_SCAN to 0, BLE_SCAN to 0, FAST_DOZE to 1, SAVER_BOOST to 1),
        bat("travel", tr(S.on_the_go), tr(S.saves_power_but_sound_location_and),
            BATTERY_SAVER to 1, TIMEOUT to 30, WIFI_SCAN to 0, BLE_SCAN to 0, REFRESH to 60, SYNC to 1),
        bat("charging", tr(S.charging), tr(S.low_display_usage_so_more_power),
            TIMEOUT to 15, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60, SYNC to 0),
        bat("amoled", tr(S.amoled_saver), tr(S.dark_mode_and_low_brightness_black),
            DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, AOD to 0, TIMEOUT to 30),
        bat("screen", tr(S.display_saver), tr(S.only_tackles_the_display_usually_the),
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15, REFRESH to 60, AOD to 0, PICKUP to 0, NOTIF_WAKE to 0, DARK to 2),
        bat("radio", tr(S.radios_at_rest), tr(S.stops_background_scanning_keeps_mobile_data),
            WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, MOBILE_5G to 0),
        bat("standby", tr(S.long_standby), tr(S.for_when_the_phone_will_be),
            BATTERY_SAVER to 1, SYNC to 0, AOD to 0, PICKUP to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1, NOTIF_WAKE to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("background", tr(S.restrict_background), tr(S.adaptive_battery_on_and_unused_apps),
            BATTERY_SAVER to 1, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1, SYNC to 0, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1),
        bat("auto30", tr(S.automatic_from_30), tr(S.android_turns_on_battery_saver_itself),
            SAVER_TRIGGER to 30, ADAPTIVE_BATTERY to 1),
        bat("offline", tr(S.offline_reading), tr(S.bluetooth_location_and_sync_off_turning),
            BLUETOOTH to 0, LOCATION to 0, SYNC to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60),
        bat("festival", tr(S.day_without_charger), tr(S.stay_reachable_for_calls_and_texts),
            BATTERY_SAVER to 1, SYNC to 0, BLUETOOTH to 0, LOCATION to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15,
            REFRESH to 60, AOD to 0, RINGER to 2, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, PICKUP to 0),
        bat("emergency", tr(S.emergency_reserve), tr(S.for_the_last_few_percent_calls),
            BATTERY_SAVER to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 5, TIMEOUT to 15, ANIMATION to 0, HAPTIC to 0, SYNC to 0, BLUETOOTH to 0,
            LOCATION to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0, PICKUP to 0, DARK to 2, REFRESH to 60, SAVER_BOOST to 1, FAST_DOZE to 1, DATA_SAVER to 1, MOBILE_5G to 0, NOTIF_WAKE to 0, MOBILE_ALWAYS_ON to 0),
        bat("office", tr(S.office_day), tr(S.wi_fi_and_sync_on_vibration),
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, HAPTIC to 0, AOD to 0, MOBILE_ALWAYS_ON to 0, SYNC to 1),
        bat("sleep", tr(S.deep_sleep), tr(S.only_changes_what_happens_with_the),
            FAST_DOZE to 1, NOTIF_WAKE to 0, PICKUP to 0, AOD to 0, WIFI_SCAN to 0, BLE_SCAN to 0, ADAPTIVE_BATTERY to 1),
        bat("data", tr(S.data_saver), tr(S.background_apps_use_no_mobile_data),
            DATA_SAVER to 1, MOBILE_5G to 0, MOBILE_ALWAYS_ON to 0, SYNC to 0),
        bat("gps", tr(S.navigation_saver), tr(S.location_stays_on_everything_else_goes),
            LOCATION to 1, SYNC to 0, REFRESH to 60, WIFI_SCAN to 0, AUTO_BRIGHTNESS to 1, ANIMATION to 50),
    )

    val daily = listOf(
        day("balanced", tr(S.balanced_mode), tr(S.normal_animations_automatic_brightness_and_sync),
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, ANIMATION to 100, SYNC to 1, DND to 0, BATTERY_SAVER to 0),
        day("silent", tr(S.silent_mode), tr(S.ringer_silent_do_not_disturb_on), RINGER to 0, DND to 1, HAPTIC to 0),
        day("night", tr(S.night_mode), tr(S.dark_extra_dim_and_no_notifications),
            DARK to 2, EXTRA_DIM to 1, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 30),
        day("reading", tr(S.reading), tr(S.display_stays_on_long_at_a),
            TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, DND to 1, REFRESH to 60),
        day("outdoor", tr(S.outside_in_the_sun), tr(S.maximum_brightness_and_vibration_on),
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, HAPTIC to 1, TIMEOUT to 60),
    )

    val all = profiles + redmagic + performance + battery + daily
}
