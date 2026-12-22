package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.Knob.*
import org.json.JSONObject

enum class PresetGroup(val title: String) { REDMAGIC("REDMAGIC"), PERFORMANCE("Performance"), BATTERY("Batterij"), DAILY("Dagelijks"), CUSTOM("Eigen") }

data class Preset(val id: String, val name: String, val desc: String, val group: PresetGroup, val values: Map<Knob, Int>) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("desc", desc).put("values", JSONObject(encodeKnobs(values)))

    companion object {
        /** Onbekende instellingen of onmogelijke waarden worden overgeslagen; imports zijn niet te vertrouwen. */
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

    /** Afgestemd op de REDMAGIC 11 Air: 144 Hz AMOLED en ingebouwde ventilator. */
    val redmagic = listOf(
        red("rm_beast", "Beest", "Alles op maximaal, batterij telt niet mee: 144 Hz vast, ventilator op 5, volle helderheid.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100,
            TIMEOUT to 1800, ANIMATION to 0, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0),
        red("rm_esport", "Esports 144", "Laagste vertraging voor shooters: 144 Hz, ventilator op 4 en geen achtergrondscans.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, DND to 1, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, HAPTIC to 0, TIMEOUT to 1800),
        red("rm_marathon", "Lang gamen 120", "120 Hz met volle koeling: minder warmte, dus minder snel teruggeschroefde prestaties.",
            BATTERY_SAVER to 0, REFRESH to 120, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 60, DND to 1, SYNC to 0, TIMEOUT to 1800),
        red("rm_daily", "Dagelijks 144", "Vloeiend scherm en snelle animaties, ventilator uit.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, ANIMATION to 50, AUTO_BRIGHTNESS to 1, SYNC to 1, TIMEOUT to 120),
        red("rm_cool", "Afkoelen", "Ventilator op 5 en het scherm op zuinig, tot het toestel weer koel is.",
            FAN to 5, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, SYNC to 0, TIMEOUT to 30),
        red("rm_maxbat", "Max batterij", "Volledig op besparen: ventilator uit, 60 Hz, donker en geen achtergrondscans.",
            FAN to 0, BATTERY_SAVER to 1, REFRESH to 60, DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, AOD to 0,
            PICKUP to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, HAPTIC to 0, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1),
    )

    val performance = listOf(
        perf("ultimate", "Ultimate Performance", "Hoogste Hz, volle helderheid en snelle animaties. Houdt geen rekening met de batterij.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 50, TIMEOUT to 600),
        perf("extreme_perf", "Extreme Performance", "Als Ultimate, en ook alle animaties, synchronisatie en achtergrondscans uit.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, ANIMATION to 0, TIMEOUT to 1800,
            SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0),
        perf("competitive", "Competitive Gaming", "Zo min mogelijk vertraging en afleiding: vaste Hz, geen meldingen, trillingen of scans.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 4, DND to 1, HAPTIC to 0, SYNC to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, TIMEOUT to 1800),
        perf("gaming_max", "Ultimate Gaming", "Maximale Hz, volle helderheid, volle koeling en geen meldingen.",
            BATTERY_SAVER to 0, SAVER_TRIGGER to 0, ADAPTIVE_BATTERY to 0, REFRESH to 999, FAN to 5, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, TIMEOUT to 1800, SYNC to 0,
            WIFI_SCAN to 0, BLE_SCAN to 0),
        perf("balanced_perf", "Balanced Performance", "Hoge Hz met automatische helderheid en normale synchronisatie.",
            BATTERY_SAVER to 0, REFRESH to 999, AUTO_BRIGHTNESS to 1, ANIMATION to 75, SYNC to 1, TIMEOUT to 120),
        perf("standard", "Standard", "Normale Android-waarden.",
            BATTERY_SAVER to 0, ANIMATION to 100, AUTO_BRIGHTNESS to 1, SYNC to 1, DND to 0, TIMEOUT to 60, HAPTIC to 1, ADAPTIVE_BATTERY to 1, REFRESH to 120),
        perf("developer", "Developer", "Scherm lang aan, snelle animaties en alle radio's beschikbaar.",
            BATTERY_SAVER to 0, ANIMATION to 50, TIMEOUT to 1800, SYNC to 1, MOBILE_ALWAYS_ON to 1, WIFI_SCAN to 1),
        perf("silent_perf", "Silent Performance", "Hoge Hz zonder geluid: ventilator uit, beltoon stil en geen meldingen.",
            BATTERY_SAVER to 0, REFRESH to 999, FAN to 0, RINGER to 0, DND to 1, HAPTIC to 0, ANIMATION to 50),
        perf("gaming_balanced", "Gaming Balans", "Vloeiend spelen met gematigde helderheid.",
            BATTERY_SAVER to 0, REFRESH to 90, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, TIMEOUT to 600),
        perf("gaming_eco", "Gaming Zuinig", "60 Hz en lagere helderheid voor langere speelsessies.",
            REFRESH to 60, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, TIMEOUT to 600, SYNC to 0),
        perf("snappy", "Snelle interface", "Kortere animaties: menu's voelen sneller, de processor wordt dat niet.",
            ANIMATION to 50, HAPTIC to 1),
        perf("instant", "Direct (zonder animaties)", "Alle systeemanimaties uit.", ANIMATION to 0),
        perf("smooth", "Ultra vloeiend", "Vaste hoogste verversingssnelheid met normale animaties.",
            REFRESH to 999, ANIMATION to 100, BATTERY_SAVER to 0),
        perf("sustained", "Stabiele prestaties", "Vaste prestatiemodus: constante in plaats van piekprestaties, op toestellen die dit ondersteunen.",
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0),
        perf("benchmark", "Benchmark", "Vaste omstandigheden voor eerlijke, herhaalbare metingen.",
            FIXED_PERFORMANCE to 1, BATTERY_SAVER to 0, SYNC to 0, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 50, REFRESH to 999),
        perf("stream", "Video en streaming", "Lang scherm aan, felle weergave en geen onderbrekingen.",
            DND to 1, TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 75, BATTERY_SAVER to 0),
        perf("work", "Productief", "Snelle animaties, synchronisatie aan en een ruime time-out.",
            ANIMATION to 50, SYNC to 1, TIMEOUT to 300, AUTO_BRIGHTNESS to 1, BATTERY_SAVER to 0),
        perf("low_latency", "Lage vertraging", "Voor audio en competitief spelen: geen achtergrondscans en de hoogste Hz.",
            REFRESH to 999, WIFI_SCAN to 0, BLE_SCAN to 0, SYNC to 0, DND to 1, BATTERY_SAVER to 0),
    )

    val battery = listOf(
        bat("light_saver", "Licht besparen", "Merk je nauwelijks: kortere time-out en automatische helderheid.",
            TIMEOUT to 60, AUTO_BRIGHTNESS to 1),
        bat("saver", "Battery Saver", "Batterijbesparing, 60 Hz, laag scherm en geen achtergrondscans.",
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 30, AOD to 0, WIFI_SCAN to 0,
            BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1),
        bat("extreme", "Extreme Battery Saver", "Alles op zuinig, inclusief ongebruikte apps beperken.",
            BATTERY_SAVER to 1, REFRESH to 60, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 15, TIMEOUT to 15, ANIMATION to 0, DARK to 2,
            HAPTIC to 0, SYNC to 0, AOD to 0, WIFI_SCAN to 0, BLE_SCAN to 0, RESTRICT_UNUSED to 1),
        bat("night_bat", "Nacht zuinig", "Voor 's nachts naast je bed zonder lader.",
            BATTERY_SAVER to 1, DND to 1, SYNC to 0, AOD to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 15),
        bat("travel", "Onderweg", "Zuinig, maar geluid, locatie en synchronisatie blijven werken.",
            BATTERY_SAVER to 1, TIMEOUT to 30, WIFI_SCAN to 0, BLE_SCAN to 0, REFRESH to 60, SYNC to 1),
        bat("charging", "Opladen", "Weinig schermverbruik, zodat meer stroom naar de batterij gaat.",
            TIMEOUT to 15, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60, SYNC to 0),
        bat("amoled", "AMOLED zuinig", "Donkere modus en lage helderheid: zwarte pixels verbruiken op OLED vrijwel niets.",
            DARK to 2, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, AOD to 0, TIMEOUT to 30),
        bat("screen", "Schermbesparing", "Pakt alleen het scherm aan, meestal de grootste verbruiker.",
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15, REFRESH to 60, AOD to 0, PICKUP to 0),
        bat("radio", "Radio's in rust", "Stopt achtergrondscans en het warmhouden van mobiele data tijdens wifi.",
            WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0),
        bat("standby", "Lange stand-by", "Voor als de telefoon lang blijft liggen.",
            BATTERY_SAVER to 1, SYNC to 0, AOD to 0, PICKUP to 0, WIFI_SCAN to 0, BLE_SCAN to 0, MOBILE_ALWAYS_ON to 0, ADAPTIVE_BATTERY to 1),
        bat("background", "Achtergrond beperken", "Adaptieve batterij aan en ongebruikte apps op slot in de achtergrond.",
            BATTERY_SAVER to 1, ADAPTIVE_BATTERY to 1, RESTRICT_UNUSED to 1, SYNC to 0),
        bat("auto30", "Automatisch vanaf 30%", "Android zet batterijbesparing zelf aan onder de 30%.",
            SAVER_TRIGGER to 30, ADAPTIVE_BATTERY to 1),
        bat("offline", "Offline lezen", "Bluetooth, locatie en synchronisatie uit; zelf vliegtuigmodus aanzetten bespaart nog meer.",
            BLUETOOTH to 0, LOCATION to 0, SYNC to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, REFRESH to 60),
        bat("festival", "Dag zonder lader", "Bereikbaar blijven voor bellen en sms, verder zo min mogelijk.",
            BATTERY_SAVER to 1, SYNC to 0, BLUETOOTH to 0, LOCATION to 0, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 25, TIMEOUT to 15,
            REFRESH to 60, AOD to 0, RINGER to 2),
        bat("emergency", "Noodreserve", "Voor de laatste procenten. Bellen blijft werken.",
            BATTERY_SAVER to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 5, TIMEOUT to 15, ANIMATION to 0, HAPTIC to 0, SYNC to 0, BLUETOOTH to 0,
            LOCATION to 0, WIFI_SCAN to 0, BLE_SCAN to 0, AOD to 0, PICKUP to 0, DARK to 2, REFRESH to 60),
        bat("office", "Kantoordag", "Wifi en synchronisatie aan, trillen uit en een zuinig scherm.",
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, HAPTIC to 0, AOD to 0, MOBILE_ALWAYS_ON to 0, SYNC to 1),
        bat("gps", "Navigatie zuinig", "Locatie blijft aan, de rest gaat omlaag.",
            LOCATION to 1, SYNC to 0, REFRESH to 60, WIFI_SCAN to 0, AUTO_BRIGHTNESS to 1, ANIMATION to 50),
    )

    val daily = listOf(
        day("balanced", "Balanced Mode", "Normale animaties, automatische helderheid en synchronisatie aan.",
            AUTO_BRIGHTNESS to 1, TIMEOUT to 60, ANIMATION to 100, SYNC to 1, DND to 0, BATTERY_SAVER to 0),
        day("silent", "Silent Mode", "Beltoon stil, niet storen aan en geen trillen bij aanraking.", RINGER to 0, DND to 1, HAPTIC to 0),
        day("night", "Nachtmodus", "Donker, extra gedimd en geen meldingen.",
            DARK to 2, EXTRA_DIM to 1, DND to 1, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 10, TIMEOUT to 30),
        day("reading", "Lezen", "Scherm blijft lang aan met zachte helderheid.",
            TIMEOUT to 1800, AUTO_BRIGHTNESS to 0, BRIGHTNESS to 40, DND to 1, REFRESH to 60),
        day("outdoor", "Buiten in de zon", "Maximale helderheid en trillen aan.",
            AUTO_BRIGHTNESS to 0, BRIGHTNESS to 100, HAPTIC to 1, TIMEOUT to 60),
    )

    val all = redmagic + performance + battery + daily
}
