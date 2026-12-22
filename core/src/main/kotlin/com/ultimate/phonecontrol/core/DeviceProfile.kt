package com.ultimate.phonecontrol.core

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
            "Flip the red Game Space switch for the fan, shoulder triggers and performance mode per game.",
            "Choose the highest performance mode in Game Space itself: regular apps may not change it.",
            "Use bypass charging during long gaming sessions if your device offers it; it keeps the battery cooler.",
            "Set this app to Unrestricted under Battery, otherwise REDMAGIC OS stops automations.")),
        DeviceProfile("samsung", "Samsung Galaxy", listOf("com.samsung.android.game.gamehome", "com.samsung.android.game.gametools"),
            listOf("com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity"), listOf("secure" to "refresh_rate_mode"), listOf(
            "Game Booster controls performance per game through the icon in the navigation bar.",
            "Remove this app from Sleeping apps, otherwise automations do not run.")),
        DeviceProfile("pixel", "Google Pixel", emptyList(), emptyList(), emptyList(), listOf(
            "Smooth display under Display decides whether 90 or 120 Hz is used.", "Game Dashboard is under Notifications > Do Not Disturb > Schedules > Gaming.")),
        DeviceProfile("poco", "POCO", listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf("Turn on Autostart for this app.", "Game Turbo is in the Security app.")),
        DeviceProfile("xiaomi", "Xiaomi / Redmi", listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf("Turn on Autostart for this app.", "Game Turbo is in the Security app.",
                "Without USB debugging (Security settings), HyperOS blocks changes through Shizuku.")),
        DeviceProfile("oneplus", "OnePlus / OPPO / realme", listOf("com.oneplus.gamespace", "com.oplus.games", "com.coloros.gamespaceui"), emptyList(),
            listOf("global" to "oneplus_screen_refresh_rate"), listOf("Allow background activity for this app under Battery usage.", "Turn on Disable permission monitoring in Developer options if Shizuku is blocked.")),
        DeviceProfile("rog", "ASUS ROG", listOf("com.asus.gamecenter"), listOf("com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity"), emptyList(),
            listOf("Armoury Crate controls X Mode, AirTriggers and the fan.", "Turn this app on under Auto-start.")),
        DeviceProfile("motorola", "Motorola", listOf("com.motorola.gamemode"), emptyList(), emptyList(), listOf("Gametime is in the Moto app under Play.")),
        DeviceProfile("generic", "Android", emptyList(), emptyList(), emptyList(), listOf("There is no separate profile for this brand; the app only uses standard Android features.")),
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
