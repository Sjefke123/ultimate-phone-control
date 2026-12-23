package com.ultimate.phonecontrol.backup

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
    fun run(block: suspend () -> String) { scope.launch { msg = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { tr(S.failed_2, e.message) }; recovery = Backup.hasRecovery } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) run { c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(Backup.export(parts).toByteArray()) }; tr(S.backup_saved) }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    pending?.let { u -> Confirm(tr(S.restore_backup), tr(S.this_replaces_your_current_configuration_the), tr(S.restore), onDismiss = { pending = null }) {
        run { tr(S.restored_2) + Backup.import(c.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }).joinToString() }
    } }
    if (reset) Confirm(tr(S.reset_the_app), tr(S.presets_automations_and_theme_are_erased), tr(S.reset), true, { reset = false }) { run { Backup.factoryReset(); tr(S.the_app_is_back_to_its) } }
    Page(tr(S.backup_and_restore)) {
        msg?.let { item { NeonCard(glow = true) { Body(it, color = Neon.text) } } }
        item { Head(tr(S.what_goes_into_the_backup)) }
        item {
            NeonCard {
                BackupPart.entries.forEach { p -> Toggle(p.title, if (p.private) tr(S.may_be_personal_only_if_you) else "", p in parts) { parts = if (it) parts + p else parts - p } }
                Body(tr(S.the_file_is_not_encrypted_keep), Modifier.padding(vertical = 8.dp))
                NeonButton(tr(S.export_as_json), Modifier.fillMaxWidth(), parts.isNotEmpty(), Icons.Rounded.Upload) { export.launch("ultimate-phone-control-${LocalDate.now()}.json") }
            }
        }
        item { NeonCard { Title(tr(S.import_)); Body(tr(S.choose_a_backup_you_made_earlier), Modifier.padding(vertical = 6.dp)); GhostButton(tr(S.choose_file), Modifier.fillMaxWidth()) { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } } }
        item { Head(tr(S.recovery_mode)) }
        item {
            NeonCard {
                RowItem(tr(S.undo_the_last_import_or_reset), if (recovery) tr(S.restore_point_available) else tr(S.no_restore_point_yet), Icons.Rounded.Restore, onClick = if (recovery) ({ run { tr(S.restored_2) + Backup.undoImport().joinToString() } }) else null)
                RowItem(tr(S.restore_android_settings), tr(S.reverts_everything_presets_changed), Icons.Rounded.SettingsBackupRestore) { run { val r = PresetEngine.restore(); if (r.isEmpty()) tr(S.there_was_nothing_to_restore) else tr(S.of_settings_restored, r.count { it.status == Status.DONE || it.status == Status.ALREADY }, r.size) } }
                RowItem(tr(S.reset_the_app_2), icon = Icons.Rounded.DeleteForever, tint = Neon.bad) { reset = true }
            }
        }
    }
}
