package com.ultimate.phonecontrol.backup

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
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun BackupScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var parts by remember { mutableStateOf(BackupPart.entries.filter { !it.private }.toSet()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Uri?>(null) }
    var reset by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf(Backup.hasRecovery) }
    fun run(block: suspend () -> String) { scope.launch { msg = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { "Mislukt: ${e.message}" }; recovery = Backup.hasRecovery } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) run { c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(Backup.export(parts).toByteArray()) }; "Backup opgeslagen." }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    pending?.let { u -> Confirm("Backup terugzetten?", "Dit vervangt je huidige configuratie. De app maakt eerst een herstelpunt.", "Terugzetten", onDismiss = { pending = null }) {
        run { "Teruggezet: " + Backup.import(c.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }).joinToString() }
    } }
    if (reset) Confirm("App terugzetten naar begin?", "Presets, automatiseringen en thema worden gewist. De app maakt eerst een herstelpunt. Je Android-instellingen blijven zoals ze zijn.", "Terugzetten", true, { reset = false }) { run { Backup.factoryReset(); "De app staat weer op de standaardwaarden." } }
    Page("Backup en herstel") {
        msg?.let { item { NeonCard(glow = true) { Body(it, color = Neon.text) } } }
        item { Head("Wat komt in de backup") }
        item {
            NeonCard {
                BackupPart.entries.forEach { p -> Toggle(p.title, if (p.private) "Kan persoonlijk zijn; alleen als jij dit aanzet" else "", p in parts) { parts = if (it) parts + p else parts - p } }
                Body("Het bestand is niet versleuteld. Bewaar het op een plek die je vertrouwt.", Modifier.padding(vertical = 8.dp))
                NeonButton("Exporteren als JSON", Modifier.fillMaxWidth(), parts.isNotEmpty(), Icons.Rounded.Upload) { export.launch("ultimate-phone-control-${LocalDate.now()}.json") }
            }
        }
        item { NeonCard { Title("Importeren"); Body("Kies een eerder gemaakte backup.", Modifier.padding(vertical = 6.dp)); GhostButton("Bestand kiezen", Modifier.fillMaxWidth()) { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } } }
        item { Head("Herstelmodus") }
        item {
            NeonCard {
                RowItem("Laatste import of reset ongedaan maken", if (recovery) "Herstelpunt beschikbaar" else "Nog geen herstelpunt", Icons.Rounded.Restore, onClick = if (recovery) ({ run { "Teruggezet: " + Backup.undoImport().joinToString() } }) else null)
                RowItem("Android-instellingen herstellen", "Draait alles terug wat presets wijzigden", Icons.Rounded.SettingsBackupRestore) { run { val r = PresetEngine.restore(); if (r.isEmpty()) "Er was niets te herstellen." else "${r.count { it.status == Status.DONE || it.status == Status.ALREADY }} van ${r.size} instellingen hersteld." } }
                RowItem("App terugzetten naar begin", icon = Icons.Rounded.DeleteForever, tint = Neon.bad) { reset = true }
            }
        }
    }
}
