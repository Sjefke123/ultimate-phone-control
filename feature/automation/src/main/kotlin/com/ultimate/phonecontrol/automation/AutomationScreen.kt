package com.ultimate.phonecontrol.automation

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

@Composable
fun AutomationScreen() {
    val tick = rememberResumeTick()
    val rows by Core.db.dao().rules().collectAsStateWithLifecycle(null)
    val scope = Core.actions
    val c = LocalContext.current
    val nav = LocalNav.current
    var time by remember { mutableStateOf<Pair<Rule, Boolean>?>(null) }
    var pick by remember { mutableStateOf<Rule?>(null) }
    var askClean by remember { mutableStateOf<Rule?>(null) }
    fun save(r: Rule) { scope.launch { Core.db.dao().put(r); Automation.schedule(c) } }
    askClean?.let { r -> Confirm(tr(S.allow_automatic_cleanup), tr(S.the_app_will_then_delete_temporary), tr(S.allow), onDismiss = { askClean = null }) { save(r.copy(enabled = true)) } }
    time?.let { (r, start) -> TimeDialog(if (start) r.startMin else r.endMin, { time = null }) { m -> save(if (start) r.copy(startMin = m) else r.copy(endMin = m)) } }
    pick?.let { r ->
        AlertDialog({ pick = null }, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(tr(S.choose_a_preset), color = Neon.text) }, confirmButton = { TextButton({ pick = null }) { Text(tr(S.close)) } }, text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp)) { items(Presets.all.filter { it.group != PresetGroup.REDMAGIC || RedMagic.detected }) { p -> RowItem(p.name, p.group.title) { save(r.copy(presetId = p.id)); pick = null } } }
        })
    }
    Page(tr(S.automation)) {
        listOf(Access.NOTIFICATIONS).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        item { NeonCard { Body(tr(S.the_app_plans_one_check_at)); if (RedMagic.detected) Body(tr(S.redmagic_os_sometimes_stops_background_apps), Modifier.padding(top = 6.dp)) } }
        val map = rows ?: return@Page
        items(RuleType.entries, { it.name }) { t ->
            val r = map.find { it.type == t.name } ?: Rule(t.name, false, t.default, t.preset, 22 * 60, 7 * 60)
            NeonCard(glow = r.enabled) {
                Toggle(t.title, t.desc, r.enabled) { on -> if (on && t == RuleType.CLEANUP) askClean = r else save(r.copy(enabled = on)) }
                if (r.enabled) {
                    if (t.options.isNotEmpty()) Chips(t.options, r.threshold, { "$it${t.unit}" }) { save(r.copy(threshold = it)) }
                    if (t.preset.isNotEmpty()) { val name by produceState("", r.presetId) { value = PresetEngine.find(r.presetId)?.name ?: tr(S.deleted_preset) }; RowItem(tr(S.preset), name, Icons.Rounded.Tune) { pick = r } }
                    if (t == RuleType.NIGHT) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { GhostButton(tr(S.from, r.startMin.clock())) { time = r to true }; GhostButton(tr(S.until, r.endMin.clock())) { time = r to false } }
                    if (t == RuleType.CLEANUP && !Access.ALL_FILES.granted()) GhostButton(tr(S.grant_file_access_2)) { nav("permissions") }
                }
            }
        }
        item { NeonCard { RowItem(tr(S.gaming_mode_when_a_game_starts), tr(S.set_up_in_the_gaming_hub), Icons.Rounded.SportsEsports) { nav("gaming") } } }
    }
}

private fun Int.clock() = "%02d:%02d".format(this / 60, this % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(min: Int, close: () -> Unit, ok: (Int) -> Unit) {
    val s = rememberTimePickerState(min / 60, min % 60, true)
    AlertDialog(close, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), confirmButton = { TextButton({ ok(s.hour * 60 + s.minute); close() }) { Text(tr(S.save)) } }, dismissButton = { TextButton(close) { Text(tr(S.cancel)) } }, text = { TimePicker(s) })
}
