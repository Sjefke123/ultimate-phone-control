package com.ultimate.phonecontrol.dashboard

import com.ultimate.phonecontrol.core.R.string as S
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*

@Composable
fun HomeScreen(hero: @Composable () -> Unit) {
    val snap by remember { DeviceInfo.live() }.collectAsStateWithLifecycle(null)
    val shell by Shell.state.collectAsStateWithLifecycle()
    val active by Core.prefs.flow(Prefs.ACTIVE_PRESET).collectAsStateWithLifecycle("")
    val name by produceState<String?>(null, active) { value = if (active.isEmpty()) null else PresetEngine.find(active)?.name }
    val nav = LocalNav.current
    val a = LocalAccent.current
    Page(tr(S.ultimate_phone_control), back = false) {
        item { hero() }
        if (RedMagic.detected) item {
            NeonCard(glow = true, onClick = { nav("redmagic") }) { RowItem(RedMagic.name, tr(S.n_144_hz_fan_and_dedicated_presets), Icons.Rounded.SportsEsports, Color(0xFFFF4D5E)) }
        }
        item { NeonCard(onClick = { nav("presets") }) { RowItem(name?.let { tr(S.active, it) } ?: tr(S.profiles), tr(S.ultimate_battery_saver_balanced_gaming_and), Icons.Rounded.Tune) } }
        val s = snap
        if (s == null) item { Loading(tr(S.reading_live_data)) } else {
            item {
                NeonCard {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Gauge(s.battery.level, if (s.battery.charging) tr(S.charging) else tr(S.battery), size = 78.dp, color = if (s.battery.level <= 20) Neon.bad else a.main)
                        Gauge(s.ramUsedPct, "RAM", size = 78.dp, color = a.second)
                        Gauge(s.diskUsedPct, tr(S.storage), size = 78.dp, color = a.third)
                        Gauge(s.cpuLoad, "CPU", size = 78.dp, color = Neon.warn)
                    }
                    if (s.cpuLoad == null && !shell.rootGranted && !shell.shizukuGranted) Body(tr(S.on_android_cpu_load_can_only), Modifier.padding(top = 8.dp))
                }
            }
            item {
                NeonCard {
                    KeyValue(tr(S.battery_temperature), "${s.battery.tempC} °C")
                    KeyValue(tr(S.free_memory), tr(S.of, s.ramAvail.asBytes(), s.ramTotal.asBytes()))
                    KeyValue(tr(S.free_storage), tr(S.of, s.diskFree.asBytes(), s.diskTotal.asBytes()))
                    KeyValue(tr(S.processor), tr(S.cores, DeviceInfo.soc, s.coreMhz.size))
                    s.coreMhz.maxOrNull()?.takeIf { it > 0 }?.let { KeyValue(tr(S.fastest_core_now), tr(S.mhz, it)) }
                    KeyValue(tr(S.display), tr(S.hz_3, s.refreshHz))
                    KeyValue(tr(S.network), s.network + if (s.online) "" else tr(S.no_internet))
                    KeyValue(tr(S.thermal_status), DeviceInfo.thermalLabel(s.thermal))
                    KeyValue(tr(S.up_since), s.uptimeMs.asDuration())
                    KeyValue(tr(S.device), "${Build.MANUFACTURER} ${Build.MODEL}")
                    KeyValue("Android", tr(S.api, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
                    KeyValue(tr(S.mode), shell.label)
                }
            }
        }
    }
}

private class Link(val route: String, val title: String, val sub: String, val icon: ImageVector)

@Composable
fun MoreScreen() {
    val nav = LocalNav.current
    val groups = remember {
        listOf(
            tr(S.performance_and_power) to listOfNotNull(
                Link("redmagic", "REDMAGIC", tr(S.n_144_hz_fan_and_device_data), Icons.Rounded.SportsEsports).takeIf { RedMagic.detected },
                Link("presets", tr(S.presets), tr(S.all_modes_and_custom_presets), Icons.Rounded.Tune),
                Link("performance", tr(S.performance), tr(S.ram_cpu_gpu_and_startup_apps), Icons.Rounded.Speed),
                Link("battery", tr(S.battery_lab), tr(S.drain_charging_and_temperature), Icons.Rounded.BatteryChargingFull),
                Link("savings", tr(S.savings_test), tr(S.measure_what_a_profile_really_saves), Icons.Rounded.Science),
                Link("debloat", tr(S.unneeded_apps), tr(S.unneeded_apps_sub), Icons.Rounded.AutoDelete),
                Link("drain", tr(S.battery_use_per_app), tr(S.find_and_restrict_the_biggest_users), Icons.Rounded.BarChart),
                Link("benchmark", tr(S.benchmark), tr(S.measure_cpu_memory_and_storage), Icons.Rounded.Timer),
            ),
            tr(S.system) to listOf(
                Link("settings", tr(S.settings_center), tr(S.all_android_settings_in_one_place), Icons.Rounded.Settings),
                Link("automation", tr(S.automation), tr(S.rules_schedules_and_alerts), Icons.Rounded.AutoMode),
                Link("advanced", tr(S.advanced), tr(S.shizuku_adb_and_root), Icons.Rounded.Terminal),
                Link("permissions", tr(S.access_for_this_app), tr(S.what_the_app_may_do_and), Icons.Rounded.Key),
                Link("backup", tr(S.backup_and_restore), tr(S.export_import_and_restore), Icons.Rounded.SettingsBackupRestore),
                Link("themes", tr(S.themes), tr(S.colors_and_animated_backgrounds), Icons.Rounded.Palette),
            ),
            tr(S.checks) to listOf(
                Link("history", tr(S.changes), tr(S.old_and_new_value_revert_one), Icons.Rounded.History),
                Link("reports", tr(S.reports), tr(S.earlier_optimizations), Icons.Rounded.Assessment),
                Link("cleanups", tr(S.cleanup_reports), tr(S.exactly_what_was_deleted), Icons.Rounded.CleaningServices),
                Link("diagnostics", tr(S.diagnostics), tr(S.device_data_and_automatic_checks), Icons.Rounded.MonitorHeart),
                Link("hardware", tr(S.hardware_test), tr(S.display_touch_sound_and_sensors), Icons.Rounded.Smartphone),
                Link("privacy", tr(S.privacy_dashboard), tr(S.permissions_and_trackers_per_app), Icons.Rounded.PrivacyTip),
            ),
            tr(S.tools) to listOf(
                Link("network", tr(S.network), tr(S.speed_test_wi_fi_analysis_and), Icons.Rounded.Wifi),
                Link("files", tr(S.file_manager), tr(S.browse_copy_and_share), Icons.Rounded.Folder),
                Link("screenshots", tr(S.screenshots), tr(S.view_and_clean_up_by_month), Icons.Rounded.Photo),
                Link("clipboard", tr(S.clipboard), tr(S.save_and_restore_texts), Icons.Rounded.ContentPaste),
                Link("qr", tr(S.qr_codes), tr(S.scan_and_create), Icons.Rounded.QrCodeScanner),
                Link("quick", tr(S.quick_actions), tr(S.flashlight_screen_recording_and_shortcuts), Icons.Rounded.FlashOn),
            ),
        )
    }
    Page(tr(S.all), back = false) {
        groups.forEach { (t, links) ->
            item { Head(t) }
            item { NeonCard { links.forEach { l -> RowItem(l.title, l.sub, l.icon) { nav(l.route) } } } }
        }
    }
}
