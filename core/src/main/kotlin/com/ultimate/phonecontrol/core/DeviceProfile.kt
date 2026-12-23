package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.content.Intent
import android.os.Build

/** Manufacturer profile: what differs from stock Android and where the official screens are. */
data class DeviceProfile(
    val id: String, val name: String,
    /** Packages of the manufacturer's game app, in order of preference. */
    val gamePackages: List<String>,
    /** Screens where the manufacturer's background limits are set. */
    val backgroundScreens: List<Pair<String, String>>,
    /** Extra settings keys for the refresh rate: table, key. Only used if the device already has them. */
    val refreshKeys: List<Pair<String, String>>,
    val tips: List<String>,
)

object DeviceProfiles {
    val all = listOf(
        DeviceProfile("redmagic", "REDMAGIC", listOf("cn.nubia.gamelauncher", "cn.nubia.gamecenter", "cn.nubia.gameassist"), emptyList(), emptyList(), listOf(
            tr(S.flip_the_red_game_space_switch),
            tr(S.choose_the_highest_performance_mode_in),
            tr(S.use_bypass_charging_during_long_gaming),
            tr(S.set_this_app_to_unrestricted_under))),
        DeviceProfile("samsung", tr(S.samsung_galaxy), listOf("com.samsung.android.game.gamehome", "com.samsung.android.game.gametools"),
            listOf("com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity"), listOf("secure" to "refresh_rate_mode"), listOf(
            tr(S.game_booster_controls_performance_per_game),
            tr(S.remove_this_app_from_sleeping_apps))),
        DeviceProfile("pixel", tr(S.google_pixel), emptyList(), emptyList(), emptyList(), listOf(
            tr(S.smooth_display_under_display_decides_whether), tr(S.game_dashboard_is_under_notifications_do))),
        DeviceProfile("poco", "POCO", listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf(tr(S.turn_on_autostart_for_this_app), tr(S.game_turbo_is_in_the_security))),
        DeviceProfile("xiaomi", tr(S.xiaomi_redmi), listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf(tr(S.turn_on_autostart_for_this_app), tr(S.game_turbo_is_in_the_security),
                tr(S.without_usb_debugging_security_settings_hyperos))),
        DeviceProfile("oneplus", tr(S.oneplus_oppo_realme), listOf("com.oneplus.gamespace", "com.oplus.games", "com.coloros.gamespaceui"), emptyList(),
            listOf("global" to "oneplus_screen_refresh_rate"), listOf(tr(S.allow_background_activity_for_this_app), tr(S.turn_on_disable_permission_monitoring_in))),
        DeviceProfile("rog", tr(S.asus_rog), listOf("com.asus.gamecenter"), listOf("com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity"), emptyList(),
            listOf(tr(S.armoury_crate_controls_x_mode_airtriggers), tr(S.turn_this_app_on_under_auto))),
        DeviceProfile("motorola", "Motorola", listOf("com.motorola.gamemode"), emptyList(), emptyList(), listOf(tr(S.gametime_is_in_the_moto_app))),
        DeviceProfile("generic", "Android", emptyList(), emptyList(), emptyList(), listOf(tr(S.there_is_no_separate_profile_for))),
    )

    internal fun match(manufacturer: String, brand: String, model: String): DeviceProfile {
        val m = manufacturer.lowercase(); val b = brand.lowercase()
        val id = when {
            RedMagic.matches(manufacturer, brand, model) -> "redmagic"
            m == "samsung" -> "samsung"
            m == "google" -> "pixel"
            b == "poco" || model.startsWith("poco", true) -> "poco"
            m == "xiaomi" || b == "redmi" -> "xiaomi"
            m in setOf("oneplus", "oppo", "realme") -> "oneplus"
            m == "asus" -> "rog"
            m == "motorola" -> "motorola"
            else -> "generic"
        }
        return all.first { it.id == id }
    }

    val current: DeviceProfile by lazy { match(Build.MANUFACTURER, Build.BRAND, Build.MODEL) }

    /** Only a really installed game app with its own launcher screen counts. */
    fun gameHub(): Intent? = current.gamePackages.firstNotNullOfOrNull { Core.app.packageManager.getLaunchIntentForPackage(it) }
}
