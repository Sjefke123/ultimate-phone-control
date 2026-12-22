package com.ultimate.phonecontrol.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.launch
import android.content.Intent
import android.provider.Settings
import android.os.Build
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt

private class Link(val t: String, vararg val a: String)

private val sections = listOf(
    "Scherm" to listOf(Link("Scherm, donkere modus en resolutie", Settings.ACTION_DISPLAY_SETTINGS), Link("Nachtverlichting", Settings.ACTION_NIGHT_DISPLAY_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS),
        Link("Schermbeveiliging", Settings.ACTION_DREAM_SETTINGS), Link("Casten", Settings.ACTION_CAST_SETTINGS)),
    "Geluid en meldingen" to listOf(Link("Geluid en trillen", Settings.ACTION_SOUND_SETTINGS), Link("Meldingen", "android.settings.NOTIFICATION_SETTINGS", Settings.ACTION_SOUND_SETTINGS),
        Link("Niet storen", "android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_SOUND_SETTINGS), Link("Meldingsgeschiedenis", "android.settings.NOTIFICATION_HISTORY"), Link("Meldingstoegang", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
    "Verbinding" to listOf(Link("Wifi", Settings.ACTION_WIFI_SETTINGS), Link("Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS), Link("Netwerk en internet", Settings.ACTION_WIRELESS_SETTINGS),
        Link("Vliegtuigmodus", Settings.ACTION_AIRPLANE_MODE_SETTINGS), Link("Datagebruik", Settings.ACTION_DATA_USAGE_SETTINGS), Link("VPN", Settings.ACTION_VPN_SETTINGS), Link("NFC", Settings.ACTION_NFC_SETTINGS), Link("Privé-DNS", "android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS)),
    "Batterij en opslag" to listOf(Link("Batterij", Intent.ACTION_POWER_USAGE_SUMMARY), Link("Batterijbesparing", Settings.ACTION_BATTERY_SAVER_SETTINGS), Link("Opslag", Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    "Apps en privacy" to listOf(Link("Alle apps", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), Link("Standaardapps", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Link("Privacy en permissies", Settings.ACTION_PRIVACY_SETTINGS),
        Link("Gebruikstoegang", Settings.ACTION_USAGE_ACCESS_SETTINGS), Link("Onbekende apps installeren", Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES), Link("Weergeven over andere apps", Settings.ACTION_MANAGE_OVERLAY_PERMISSION)),
    "Systeem" to listOf(Link("Toegankelijkheid", Settings.ACTION_ACCESSIBILITY_SETTINGS), Link("Ontwikkelaarsopties", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Link("Taal", Settings.ACTION_LOCALE_SETTINGS),
        Link("Toetsenbord", Settings.ACTION_INPUT_METHOD_SETTINGS), Link("Datum en tijd", Settings.ACTION_DATE_SETTINGS), Link("Beveiliging", Settings.ACTION_SECURITY_SETTINGS), Link("Locatie", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        Link("Accounts en synchronisatie", Settings.ACTION_SYNC_SETTINGS), Link("Afdrukken", Settings.ACTION_PRINT_SETTINGS), Link("Over de telefoon", Settings.ACTION_DEVICE_INFO_SETTINGS)),
)

@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = rememberCoroutineScope()
    var v by remember { mutableStateOf<Map<Knob, Int?>>(emptyMap()) }
    var n by remember { mutableIntStateOf(0) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(tick, n) { v = Knob.entries.filter { SystemControl.unsupported(it) == null }.associateWith { SystemControl.read(it) } }
    fun set(k: Knob, x: Int) { scope.launch { out = PresetEngine.applyOne(k, x); n++ } }
    Page("Instellingencentrum") {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Zoek een instelling") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        if (q.isBlank()) {
            item { AccessCard(Access.WRITE_SETTINGS, tick) }
            out?.let { o -> item { NeonCard(glow = true) { OutcomeRow(o) } } }
            item { Head("Direct aanpassen") }
            item {
                NeonCard {
                    var b by remember(v[Knob.BRIGHTNESS]) { mutableFloatStateOf((v[Knob.BRIGHTNESS] ?: 50).toFloat()) }
                    Title("Helderheid: ${b.roundToInt()}%")
                    Slider(b, { b = it }, Modifier.semantics { contentDescription = "Helderheid" }, valueRange = 1f..100f, onValueChangeFinished = { set(Knob.BRIGHTNESS, b.roundToInt()) })
                    if (v[Knob.AUTO_BRIGHTNESS] == 1) Body("Automatische helderheid staat aan en past dit zelf weer aan.")
                }
            }
            item { FontCard(tick) }
        }
        val hit = v.keys.filter { it != Knob.BRIGHTNESS && (q.isBlank() || it.label.contains(q, true)) }
        items(hit, { it.name }) { k ->
            NeonCard {
                val cur = v[k]
                if (k.range == listOf(0, 1)) Toggle(k.label, k.access?.takeIf { !it.granted() }?.let { "Vereist: ${it.title}" } ?: if (cur == null) "Huidige stand onbekend" else k.format(cur), cur == 1) { set(k, if (it) 1 else 0) }
                else { Title(k.label); Body(cur?.let { "Nu: ${k.format(it)}" } ?: "Huidige stand onbekend"); Chips(k.range, cur, { k.format(it) }) { set(k, it) } }
            }
        }
        sections.forEach { (t, links) ->
            val l = links.filter { q.isBlank() || it.t.contains(q, true) }
            if (l.isNotEmpty()) { item { Head(t) }; item { NeonCard { l.forEach { x -> RowItem(x.t, icon = Icons.Rounded.Settings, tint = LocalAccent.current.second) { if (!c.openSettings(*x.a)) c.toast("Niet beschikbaar op dit toestel") } } } } }
        }
    }
}

@Composable
private fun FontCard(tick: Int) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = LocalNav.current
    var f by remember(tick) { mutableFloatStateOf(Settings.System.getFloat(c.contentResolver, Settings.System.FONT_SCALE, 1f)) }
    NeonCard {
        Title("Tekstgrootte: ${(f * 100).roundToInt()}%")
        Chips(listOf(.85f, 1f, 1.15f, 1.3f, 1.5f), f, { "${(it * 100).roundToInt()}%" }) { x ->
            if (!Access.WRITE_SETTINGS.granted()) nav("permissions") else scope.launch { if (SystemControl.setFontScale(x)) f = x else c.toast("Android weigerde de wijziging") }
        }
        if (Build.VERSION.SDK_INT >= 34) Body("Weergavegrootte en resolutie wijzig je in het schermmenu van Android.")
    }
}
