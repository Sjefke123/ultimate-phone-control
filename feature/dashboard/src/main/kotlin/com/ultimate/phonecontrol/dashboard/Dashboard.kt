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
            NeonCard(glow = true, onClick = { nav("redmagic") }) { RowItem(RedMagic.name, "144 Hz, ventilator en eigen presets", Icons.Rounded.SportsEsports, Color(0xFFFF4D5E)) }
        }
        item { NeonCard(onClick = { nav("presets") }) { RowItem(name?.let { "Actief: $it" } ?: "Presets", "Performance-, batterij- en dagelijkse modi", Icons.Rounded.Tune) } }
        val s = snap
        if (s == null) item { Loading("Live gegevens lezen") } else {
            item {
                NeonCard {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Gauge(s.battery.level, if (s.battery.charging) "Laadt" else "Batterij", size = 78.dp, color = if (s.battery.level <= 20) Neon.bad else a.main)
                        Gauge(s.ramUsedPct, "RAM", size = 78.dp, color = a.second)
                        Gauge(s.diskUsedPct, "Opslag", size = 78.dp, color = a.third)
                        Gauge(s.cpuLoad, "CPU", size = 78.dp, color = Neon.warn)
                    }
                    if (s.cpuLoad == null && !shell.rootGranted && !shell.shizukuGranted) Body("CPU-belasting is op Android alleen leesbaar via Shizuku of root.", Modifier.padding(top = 8.dp))
                }
            }
            item {
                NeonCard {
                    KeyValue("Batterijtemperatuur", "${s.battery.tempC} °C")
                    KeyValue("Vrij werkgeheugen", "${s.ramAvail.asBytes()} van ${s.ramTotal.asBytes()}")
                    KeyValue("Vrije opslag", "${s.diskFree.asBytes()} van ${s.diskTotal.asBytes()}")
                    KeyValue("Processor", "${DeviceInfo.soc}, ${s.coreMhz.size} kernen")
                    s.coreMhz.maxOrNull()?.takeIf { it > 0 }?.let { KeyValue("Snelste kern nu", "$it MHz") }
                    KeyValue("Scherm", "%.0f Hz".format(s.refreshHz))
                    KeyValue("Netwerk", s.network + if (s.online) "" else ", geen internet")
                    KeyValue("Thermische status", DeviceInfo.thermalLabel(s.thermal))
                    KeyValue("Aan sinds", s.uptimeMs.asDuration())
                    KeyValue("Toestel", "${Build.MANUFACTURER} ${Build.MODEL}")
                    KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    KeyValue("Modus", shell.label)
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
            "Prestaties en energie" to listOfNotNull(
                Link("redmagic", "REDMAGIC", "144 Hz, ventilator en toestelgegevens", Icons.Rounded.SportsEsports).takeIf { RedMagic.detected },
                Link("presets", "Presets", "Alle modi en eigen presets", Icons.Rounded.Tune),
                Link("performance", "Performance", "RAM, CPU, GPU en opstart-apps", Icons.Rounded.Speed),
                Link("battery", "Battery Lab", "Verbruik, laden en temperatuur", Icons.Rounded.BatteryChargingFull),
                Link("benchmark", "Benchmark", "CPU, geheugen en opslag meten", Icons.Rounded.Timer),
            ),
            "Systeem" to listOf(
                Link("settings", "Instellingencentrum", "Alle Android-instellingen bij elkaar", Icons.Rounded.Settings),
                Link("automation", "Automatisering", "Regels, schema's en waarschuwingen", Icons.Rounded.AutoMode),
                Link("advanced", "Geavanceerd", "Shizuku, ADB en root", Icons.Rounded.Terminal),
                Link("permissions", "Toegang van deze app", "Wat de app mag en waarom", Icons.Rounded.Key),
                Link("backup", "Backup en herstel", "Exporteren, importeren en herstellen", Icons.Rounded.SettingsBackupRestore),
                Link("themes", "Thema's", "Kleuren en bewegende achtergronden", Icons.Rounded.Palette),
            ),
            "Controle" to listOf(
                Link("history", "Wijzigingen", "Oude en nieuwe waarde, terugdraaien per stuk", Icons.Rounded.History),
                Link("reports", "Rapporten", "Eerdere optimalisaties", Icons.Rounded.Assessment),
                Link("diagnostics", "Diagnose", "Toestelgegevens en automatische controle", Icons.Rounded.MonitorHeart),
                Link("hardware", "Hardwaretest", "Scherm, aanraking, geluid en sensoren", Icons.Rounded.Smartphone),
                Link("privacy", "Privacydashboard", "Permissies en trackers per app", Icons.Rounded.PrivacyTip),
            ),
            "Gereedschap" to listOf(
                Link("network", "Netwerk", "Snelheidstest, wifi-analyse en DNS", Icons.Rounded.Wifi),
                Link("files", "Bestandsbeheer", "Bladeren, kopiëren en delen", Icons.Rounded.Folder),
                Link("screenshots", "Screenshots", "Per maand bekijken en opruimen", Icons.Rounded.Photo),
                Link("clipboard", "Klembord", "Teksten bewaren en terugzetten", Icons.Rounded.ContentPaste),
                Link("qr", "QR-codes", "Scannen en maken", Icons.Rounded.QrCodeScanner),
                Link("quick", "Snelle acties", "Zaklamp, schermopname en snelkoppelingen", Icons.Rounded.FlashOn),
            ),
        )
    }
    Page("Alles", back = false) {
        groups.forEach { (t, links) ->
            item { Head(t) }
            item { NeonCard { links.forEach { l -> RowItem(l.title, l.sub, l.icon) { nav(l.route) } } } }
        }
    }
}
