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
    "Display" to listOf(Link("Display, dark mode and resolution", Settings.ACTION_DISPLAY_SETTINGS), Link("Night light", Settings.ACTION_NIGHT_DISPLAY_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS),
        Link("Screen saver", Settings.ACTION_DREAM_SETTINGS), Link("Cast", Settings.ACTION_CAST_SETTINGS)),
    "Sound and notifications" to listOf(Link("Sound and vibration", Settings.ACTION_SOUND_SETTINGS), Link("Notifications", "android.settings.NOTIFICATION_SETTINGS", Settings.ACTION_SOUND_SETTINGS),
        Link("Do Not Disturb", "android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_SOUND_SETTINGS), Link("Notification history", "android.settings.NOTIFICATION_HISTORY"), Link("Notification access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
    "Connection" to listOf(Link("Wi-Fi", Settings.ACTION_WIFI_SETTINGS), Link("Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS), Link("Network and internet", Settings.ACTION_WIRELESS_SETTINGS),
        Link("Airplane mode", Settings.ACTION_AIRPLANE_MODE_SETTINGS), Link("Data usage", Settings.ACTION_DATA_USAGE_SETTINGS), Link("VPN", Settings.ACTION_VPN_SETTINGS), Link("NFC", Settings.ACTION_NFC_SETTINGS), Link("Private DNS", "android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS)),
    "Battery and storage" to listOf(Link("Battery", Intent.ACTION_POWER_USAGE_SUMMARY), Link("Battery saver", Settings.ACTION_BATTERY_SAVER_SETTINGS), Link("Storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    "Apps and privacy" to listOf(Link("All apps", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), Link("Default apps", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Link("Privacy and permissions", Settings.ACTION_PRIVACY_SETTINGS),
        Link("Usage access", Settings.ACTION_USAGE_ACCESS_SETTINGS), Link("Install unknown apps", Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES), Link("Display over other apps", Settings.ACTION_MANAGE_OVERLAY_PERMISSION)),
    "System" to listOf(Link("Accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS), Link("Developer options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Link("Language", Settings.ACTION_LOCALE_SETTINGS),
        Link("Keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS), Link("Date and time", Settings.ACTION_DATE_SETTINGS), Link("Security", Settings.ACTION_SECURITY_SETTINGS), Link("Location", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        Link("Accounts and sync", Settings.ACTION_SYNC_SETTINGS), Link("Printing", Settings.ACTION_PRINT_SETTINGS), Link("About phone", Settings.ACTION_DEVICE_INFO_SETTINGS)),
)

@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val scope = Core.actions
    var v by remember { mutableStateOf<Map<Knob, Int?>>(emptyMap()) }
    var n by remember { mutableIntStateOf(0) }
    var out by remember { mutableStateOf<Outcome?>(null) }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(tick, n) { v = Knob.entries.filter { SystemControl.unsupported(it) == null }.associateWith { SystemControl.read(it) } }
    fun set(k: Knob, x: Int) { scope.launch { out = PresetEngine.applyOne(k, x); n++ } }
    Page("Settings center") {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search for a setting") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        if (q.isBlank()) {
            listOf(Access.WRITE_SETTINGS).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
            out?.let { o -> item { NeonCard(glow = true) { OutcomeRow(o) } } }
            item { Head("Adjust directly") }
            item {
                NeonCard {
                    var b by remember(v[Knob.BRIGHTNESS]) { mutableFloatStateOf((v[Knob.BRIGHTNESS] ?: 50).toFloat()) }
                    Title("Brightness: ${b.roundToInt()}%")
                    Slider(b, { b = it }, Modifier.semantics { contentDescription = "Brightness" }, valueRange = 1f..100f, onValueChangeFinished = { set(Knob.BRIGHTNESS, b.roundToInt()) })
                    if (v[Knob.AUTO_BRIGHTNESS] == 1) Body("Automatic brightness is on and will adjust this again.")
                }
            }
            item { FontCard(tick) }
        }
        val hit = v.keys.filter { it != Knob.BRIGHTNESS && (q.isBlank() || it.label.contains(q, true)) }
        items(hit, { it.name }) { k ->
            NeonCard {
                val cur = v[k]
                if (k.range == listOf(0, 1)) Toggle(k.label, k.access?.takeIf { !it.granted() }?.let { "Requires: ${it.title}" } ?: if (cur == null) "Current state unknown" else k.format(cur), cur == 1) { set(k, if (it) 1 else 0) }
                else { Title(k.label); Body(cur?.let { "Now: ${k.format(it)}" } ?: "Current state unknown"); Chips(k.range, cur, { k.format(it) }) { set(k, it) } }
            }
        }
        sections.forEach { (t, links) ->
            val l = links.filter { q.isBlank() || it.t.contains(q, true) }
            if (l.isNotEmpty()) { item { Head(t) }; item { NeonCard { l.forEach { x -> RowItem(x.t, icon = Icons.Rounded.Settings, tint = LocalAccent.current.second) { if (!c.openSettings(*x.a)) c.toast("Not available on this device") } } } } }
        }
    }
}

@Composable
private fun FontCard(tick: Int) {
    val c = LocalContext.current
    val scope = Core.actions
    val nav = LocalNav.current
    var f by remember(tick) { mutableFloatStateOf(Settings.System.getFloat(c.contentResolver, Settings.System.FONT_SCALE, 1f)) }
    NeonCard {
        Title("Text size: ${(f * 100).roundToInt()}%")
        Chips(listOf(.85f, 1f, 1.15f, 1.3f, 1.5f), f, { "${(it * 100).roundToInt()}%" }) { x ->
            if (!Access.WRITE_SETTINGS.granted()) nav("permissions") else scope.launch { if (SystemControl.setFontScale(x)) f = x else c.toast("Android refused the change") }
        }
        if (Build.VERSION.SDK_INT >= 34) Body("Display size and resolution are changed in Android's display menu.")
    }
}
