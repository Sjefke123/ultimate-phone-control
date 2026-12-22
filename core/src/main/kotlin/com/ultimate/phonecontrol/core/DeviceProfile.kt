package com.ultimate.phonecontrol.core

import android.content.Intent
import android.os.Build

/** Fabrikantprofiel: wat er anders is dan standaard-Android en waar de officiële schermen zitten. */
data class DeviceProfile(
    val id: String, val name: String,
    /** Pakketten van de game-app van de fabrikant, in volgorde van voorkeur. */
    val gamePackages: List<String>,
    /** Schermen waar je achtergrondbeperkingen van de fabrikant instelt. */
    val backgroundScreens: List<Pair<String, String>>,
    /** Extra instellingssleutels voor de verversingssnelheid: tabel, sleutel. Alleen gebruikt als het toestel ze al kent. */
    val refreshKeys: List<Pair<String, String>>,
    val tips: List<String>,
)

object DeviceProfiles {
    val all = listOf(
        DeviceProfile("redmagic", "REDMAGIC", listOf("cn.nubia.gamelauncher", "cn.nubia.gamecenter", "cn.nubia.gameassist"), emptyList(), emptyList(), listOf(
            "Zet de rode Game Space-schakelaar om voor ventilator, schoudertoetsen en prestatiestand per game.",
            "Kies in Game Space zelf de hoogste prestatiestand: gewone apps mogen die niet omzetten.",
            "Gebruik tijdens lang gamen gescheiden laden als je toestel dat aanbiedt; dat houdt de batterij koeler.",
            "Zet deze app bij Batterij op Onbeperkt, anders stopt REDMAGIC OS automatiseringen.")),
        DeviceProfile("samsung", "Samsung Galaxy", listOf("com.samsung.android.game.gamehome", "com.samsung.android.game.gametools"),
            listOf("com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity"), listOf("secure" to "refresh_rate_mode"), listOf(
            "Game Booster regelt prestaties per game via het pictogram in de navigatiebalk.",
            "Haal deze app uit Apps in slaapstand, anders lopen automatiseringen niet.")),
        DeviceProfile("pixel", "Google Pixel", emptyList(), emptyList(), emptyList(), listOf(
            "Vloeiend scherm bij Beeldscherm bepaalt of 90 of 120 Hz wordt gebruikt.", "Game Dashboard zit bij Meldingen > Niet storen > Schema's > Gaming.")),
        DeviceProfile("poco", "POCO", listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf("Zet Automatisch starten aan voor deze app.", "Game Turbo zit in de app Beveiliging.")),
        DeviceProfile("xiaomi", "Xiaomi / Redmi", listOf("com.miui.securitycenter"), listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            listOf("system" to "user_refresh_rate"), listOf("Zet Automatisch starten aan voor deze app.", "Game Turbo zit in de app Beveiliging.",
                "Zonder USB-foutopsporing (beveiligingsinstellingen) blokkeert HyperOS wijzigingen via Shizuku.")),
        DeviceProfile("oneplus", "OnePlus / OPPO / realme", listOf("com.oneplus.gamespace", "com.oplus.games", "com.coloros.gamespaceui"), emptyList(),
            listOf("global" to "oneplus_screen_refresh_rate"), listOf("Sta achtergrondactiviteit toe voor deze app bij Batterijgebruik.", "Zet Machtigingscontrole uit bij Ontwikkelaarsopties als Shizuku wordt geblokkeerd.")),
        DeviceProfile("rog", "ASUS ROG", listOf("com.asus.gamecenter"), listOf("com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity"), emptyList(),
            listOf("Armoury Crate regelt X Mode, AirTriggers en de ventilator.", "Zet deze app aan bij Automatisch starten.")),
        DeviceProfile("motorola", "Motorola", listOf("com.motorola.gamemode"), emptyList(), emptyList(), listOf("Gametime zit in de Moto-app onder Spelen.")),
        DeviceProfile("generic", "Android", emptyList(), emptyList(), emptyList(), listOf("Voor dit merk is geen apart profiel; de app gebruikt alleen standaardfuncties van Android.")),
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

    /** Alleen een echt geïnstalleerde game-app met eigen startscherm telt. */
    fun gameHub(): Intent? = current.gamePackages.firstNotNullOfOrNull { Core.app.packageManager.getLaunchIntentForPackage(it) }
}
