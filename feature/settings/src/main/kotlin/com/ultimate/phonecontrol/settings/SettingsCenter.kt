package com.ultimate.phonecontrol.settings

import com.ultimate.phonecontrol.core.R.string as S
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
    tr(S.display) to listOf(Link(tr(S.display_dark_mode_and_resolution), Settings.ACTION_DISPLAY_SETTINGS), Link(tr(S.night_light), Settings.ACTION_NIGHT_DISPLAY_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS),
        Link(tr(S.screen_saver), Settings.ACTION_DREAM_SETTINGS), Link(tr(S.cast), Settings.ACTION_CAST_SETTINGS)),
    tr(S.sound_and_notifications) to listOf(Link(tr(S.sound_and_vibration), Settings.ACTION_SOUND_SETTINGS), Link(tr(S.notifications), "android.settings.NOTIFICATION_SETTINGS", Settings.ACTION_SOUND_SETTINGS),
        Link(tr(S.do_not_disturb), "android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_SOUND_SETTINGS), Link(tr(S.notification_history), "android.settings.NOTIFICATION_HISTORY"), Link(tr(S.notification_access), Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
    tr(S.connection) to listOf(Link("Wi-Fi", Settings.ACTION_WIFI_SETTINGS), Link(tr(S.bluetooth), Settings.ACTION_BLUETOOTH_SETTINGS), Link(tr(S.network_and_internet), Settings.ACTION_WIRELESS_SETTINGS),
        Link(tr(S.airplane_mode), Settings.ACTION_AIRPLANE_MODE_SETTINGS), Link(tr(S.data_usage), Settings.ACTION_DATA_USAGE_SETTINGS), Link("VPN", Settings.ACTION_VPN_SETTINGS), Link("NFC", Settings.ACTION_NFC_SETTINGS), Link(tr(S.private_dns), "android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS)),
    tr(S.battery_and_storage) to listOf(Link(tr(S.battery), Intent.ACTION_POWER_USAGE_SUMMARY), Link(tr(S.battery_saver_2), Settings.ACTION_BATTERY_SAVER_SETTINGS), Link(tr(S.storage), Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    tr(S.apps_and_privacy) to listOf(Link(tr(S.all_apps), Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), Link(tr(S.default_apps), Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Link(tr(S.privacy_and_permissions), Settings.ACTION_PRIVACY_SETTINGS),
        Link(tr(S.usage_access), Settings.ACTION_USAGE_ACCESS_SETTINGS), Link(tr(S.install_unknown_apps), Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES), Link(tr(S.display_over_other_apps), Settings.ACTION_MANAGE_OVERLAY_PERMISSION)),
    tr(S.system) to listOf(Link(tr(S.accessibility), Settings.ACTION_ACCESSIBILITY_SETTINGS), Link(tr(S.developer_options), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Link(tr(S.language), Settings.ACTION_LOCALE_SETTINGS),
        Link(tr(S.keyboard), Settings.ACTION_INPUT_METHOD_SETTINGS), Link(tr(S.date_and_time), Settings.ACTION_DATE_SETTINGS), Link(tr(S.security), Settings.ACTION_SECURITY_SETTINGS), Link(tr(S.location), Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        Link(tr(S.accounts_and_sync), Settings.ACTION_SYNC_SETTINGS), Link(tr(S.printing), Settings.ACTION_PRINT_SETTINGS), Link(tr(S.about_phone), Settings.ACTION_DEVICE_INFO_SETTINGS)),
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
    Page(tr(S.settings_center)) {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr(S.search_for_a_setting)) }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) }
        if (q.isBlank()) {
            listOf(Access.WRITE_SETTINGS).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
            out?.let { o -> item { NeonCard(glow = true) { OutcomeRow(o) } } }
            item { Head(tr(S.adjust_directly)) }
            item {
                NeonCard {
                    var b by remember(v[Knob.BRIGHTNESS]) { mutableFloatStateOf((v[Knob.BRIGHTNESS] ?: 50).toFloat()) }
                    Title(tr(S.brightness_2, b.roundToInt()))
                    Slider(b, { b = it }, Modifier.semantics { contentDescription = tr(S.brightness) }, valueRange = 1f..100f, onValueChangeFinished = { set(Knob.BRIGHTNESS, b.roundToInt()) })
                    if (v[Knob.AUTO_BRIGHTNESS] == 1) Body(tr(S.automatic_brightness_is_on_and_will))
                }
            }
            item { FontCard(tick) }
        }
        val hit = v.keys.filter { it != Knob.BRIGHTNESS && (q.isBlank() || it.label.contains(q, true)) }
        items(hit, { it.name }) { k ->
            NeonCard {
                val cur = v[k]
                if (k.range == listOf(0, 1)) Toggle(k.label, k.access?.takeIf { !it.granted() }?.let { tr(S.requires, it.title) } ?: if (cur == null) tr(S.current_state_unknown) else k.format(cur), cur == 1) { set(k, if (it) 1 else 0) }
                else { Title(k.label); Body(cur?.let { tr(S.now_2, k.format(it)) } ?: tr(S.current_state_unknown)); Chips(k.range, cur, { k.format(it) }) { set(k, it) } }
            }
        }
        sections.forEach { (t, links) ->
            val l = links.filter { q.isBlank() || it.t.contains(q, true) }
            if (l.isNotEmpty()) { item { Head(t) }; item { NeonCard { l.forEach { x -> RowItem(x.t, icon = Icons.Rounded.Settings, tint = LocalAccent.current.second) { if (!c.openSettings(*x.a)) c.toast(tr(S.not_available_on_this_device)) } } } } }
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
        Title(tr(S.text_size, (f * 100).roundToInt()))
        Chips(listOf(.85f, 1f, 1.15f, 1.3f, 1.5f), f, { "${(it * 100).roundToInt()}%" }) { x ->
            if (!Access.WRITE_SETTINGS.granted()) nav("permissions") else scope.launch { if (SystemControl.setFontScale(x)) f = x else c.toast(tr(S.android_refused_the_change)) }
        }
        if (Build.VERSION.SDK_INT >= 34) Body(tr(S.display_size_and_resolution_are_changed))
    }
}
