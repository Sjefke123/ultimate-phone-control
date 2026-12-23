package com.ultimate.phonecontrol.dashboard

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
    Page("Ultimate Phone Control", back = false) {
        item { hero() }
        if (RedMagic.detected) item {
            NeonCard(glow = true, onClick = { nav("redmagic") }) { RowItem(RedMagic.name, "144 Hz, fan and dedicated presets", Icons.Rounded.SportsEsports, Color(0xFFFF4D5E)) }
        }
        item { NeonCard(onClick = { nav("presets") }) { RowItem(name?.let { "Active: $it" } ?: "Profiles", "Ultimate Battery Saver, Balanced, Gaming and more", Icons.Rounded.Tune) } }
        val s = snap
        if (s == null) item { Loading("Reading live data") } else {
            item {
                NeonCard {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Gauge(s.battery.level, if (s.battery.charging) "Charging" else "Battery", size = 78.dp, color = if (s.battery.level <= 20) Neon.bad else a.main)
                        Gauge(s.ramUsedPct, "RAM", size = 78.dp, color = a.second)
                        Gauge(s.diskUsedPct, "Storage", size = 78.dp, color = a.third)
                        Gauge(s.cpuLoad, "CPU", size = 78.dp, color = Neon.warn)
                    }
                    if (s.cpuLoad == null && !shell.rootGranted && !shell.shizukuGranted) Body("On Android, CPU load can only be read through Shizuku or root.", Modifier.padding(top = 8.dp))
                }
            }
            item {
                NeonCard {
                    KeyValue("Battery temperature", "${s.battery.tempC} °C")
                    KeyValue("Free memory", "${s.ramAvail.asBytes()} of ${s.ramTotal.asBytes()}")
                    KeyValue("Free storage", "${s.diskFree.asBytes()} of ${s.diskTotal.asBytes()}")
                    KeyValue("Processor", "${DeviceInfo.soc}, ${s.coreMhz.size} cores")
                    s.coreMhz.maxOrNull()?.takeIf { it > 0 }?.let { KeyValue("Fastest core now", "$it MHz") }
                    KeyValue("Display", "%.0f Hz".format(s.refreshHz))
                    KeyValue("Network", s.network + if (s.online) "" else ", no internet")
                    KeyValue("Thermal status", DeviceInfo.thermalLabel(s.thermal))
                    KeyValue("Up since", s.uptimeMs.asDuration())
                    KeyValue("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
                    KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    KeyValue("Mode", shell.label)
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
            "Performance and power" to listOfNotNull(
                Link("redmagic", "REDMAGIC", "144 Hz, fan and device data", Icons.Rounded.SportsEsports).takeIf { RedMagic.detected },
                Link("presets", "Presets", "All modes and custom presets", Icons.Rounded.Tune),
                Link("performance", "Performance", "RAM, CPU, GPU and startup apps", Icons.Rounded.Speed),
                Link("battery", "Battery Lab", "Drain, charging and temperature", Icons.Rounded.BatteryChargingFull),
                Link("savings", "Savings test", "Measure what a profile really saves", Icons.Rounded.Science),
                Link("drain", "Battery use per app", "Find and restrict the biggest users", Icons.Rounded.BarChart),
                Link("benchmark", "Benchmark", "Measure CPU, memory and storage", Icons.Rounded.Timer),
            ),
            "System" to listOf(
                Link("settings", "Settings center", "All Android settings in one place", Icons.Rounded.Settings),
                Link("automation", "Automation", "Rules, schedules and alerts", Icons.Rounded.AutoMode),
                Link("advanced", "Advanced", "Shizuku, ADB and root", Icons.Rounded.Terminal),
                Link("permissions", "Access for this app", "What the app may do and why", Icons.Rounded.Key),
                Link("backup", "Backup and restore", "Export, import and restore", Icons.Rounded.SettingsBackupRestore),
                Link("themes", "Themes", "Colors and animated backgrounds", Icons.Rounded.Palette),
            ),
            "Checks" to listOf(
                Link("history", "Changes", "Old and new value, revert one by one", Icons.Rounded.History),
                Link("reports", "Reports", "Earlier optimizations", Icons.Rounded.Assessment),
                Link("cleanups", "Cleanup reports", "Exactly what was deleted", Icons.Rounded.CleaningServices),
                Link("diagnostics", "Diagnostics", "Device data and automatic checks", Icons.Rounded.MonitorHeart),
                Link("hardware", "Hardware test", "Display, touch, sound and sensors", Icons.Rounded.Smartphone),
                Link("privacy", "Privacy dashboard", "Permissions and trackers per app", Icons.Rounded.PrivacyTip),
            ),
            "Tools" to listOf(
                Link("network", "Network", "Speed test, Wi-Fi analysis and DNS", Icons.Rounded.Wifi),
                Link("files", "File manager", "Browse, copy and share", Icons.Rounded.Folder),
                Link("screenshots", "Screenshots", "View and clean up by month", Icons.Rounded.Photo),
                Link("clipboard", "Clipboard", "Save and restore texts", Icons.Rounded.ContentPaste),
                Link("qr", "QR codes", "Scan and create", Icons.Rounded.QrCodeScanner),
                Link("quick", "Quick actions", "Flashlight, screen recording and shortcuts", Icons.Rounded.FlashOn),
            ),
        )
    }
    Page("All", back = false) {
        groups.forEach { (t, links) ->
            item { Head(t) }
            item { NeonCard { links.forEach { l -> RowItem(l.title, l.sub, l.icon) { nav(l.route) } } } }
        }
    }
}
