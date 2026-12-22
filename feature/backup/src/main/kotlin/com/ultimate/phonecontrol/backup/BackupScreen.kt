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
    val scope = Core.actions
    var parts by remember { mutableStateOf(BackupPart.entries.filter { !it.private }.toSet()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Uri?>(null) }
    var reset by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf(Backup.hasRecovery) }
    fun run(block: suspend () -> String) { scope.launch { msg = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { "Failed: ${e.message}" }; recovery = Backup.hasRecovery } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) run { c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(Backup.export(parts).toByteArray()) }; "Backup saved." }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    pending?.let { u -> Confirm("Restore backup?", "This replaces your current configuration. The app creates a restore point first.", "Restore", onDismiss = { pending = null }) {
        run { "Restored: " + Backup.import(c.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }).joinToString() }
    } }
    if (reset) Confirm("Reset the app?", "Presets, automations and theme are erased. The app creates a restore point first. Your Android settings stay as they are.", "Reset", true, { reset = false }) { run { Backup.factoryReset(); "The app is back to its default values." } }
    Page("Backup and restore") {
        msg?.let { item { NeonCard(glow = true) { Body(it, color = Neon.text) } } }
        item { Head("What goes into the backup") }
        item {
            NeonCard {
                BackupPart.entries.forEach { p -> Toggle(p.title, if (p.private) "May be personal; only if you turn this on" else "", p in parts) { parts = if (it) parts + p else parts - p } }
                Body("The file is not encrypted. Keep it somewhere you trust.", Modifier.padding(vertical = 8.dp))
                NeonButton("Export as JSON", Modifier.fillMaxWidth(), parts.isNotEmpty(), Icons.Rounded.Upload) { export.launch("ultimate-phone-control-${LocalDate.now()}.json") }
            }
        }
        item { NeonCard { Title("Import"); Body("Choose a backup you made earlier.", Modifier.padding(vertical = 6.dp)); GhostButton("Choose file", Modifier.fillMaxWidth()) { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } } }
        item { Head("Recovery mode") }
        item {
            NeonCard {
                RowItem("Undo the last import or reset", if (recovery) "Restore point available" else "No restore point yet", Icons.Rounded.Restore, onClick = if (recovery) ({ run { "Restored: " + Backup.undoImport().joinToString() } }) else null)
                RowItem("Restore Android settings", "Reverts everything presets changed", Icons.Rounded.SettingsBackupRestore) { run { val r = PresetEngine.restore(); if (r.isEmpty()) "There was nothing to restore." else "${r.count { it.status == Status.DONE || it.status == Status.ALREADY }} of ${r.size} settings restored." } }
                RowItem("Reset the app", icon = Icons.Rounded.DeleteForever, tint = Neon.bad) { reset = true }
            }
        }
    }
}
