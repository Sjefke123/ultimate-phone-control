package com.ultimate.phonecontrol.performance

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
import kotlinx.coroutines.flow.map
import java.util.UUID

private fun iconFor(p: Preset) = when (p.group) {
    PresetGroup.PROFILE -> when (p.id) { "p_ultra" -> Icons.Rounded.BatteryChargingFull; "p_saver" -> Icons.Rounded.BatterySaver; "p_balanced" -> Icons.Rounded.Balance; "p_gaming" -> Icons.Rounded.SportsEsports; else -> Icons.Rounded.Speed }
    PresetGroup.REDMAGIC -> Icons.Rounded.SportsEsports
    PresetGroup.PERFORMANCE -> Icons.Rounded.Speed
    PresetGroup.BATTERY -> Icons.Rounded.BatterySaver
    PresetGroup.DAILY -> Icons.Rounded.WbSunny
    PresetGroup.CUSTOM -> Icons.Rounded.Tune
}

@Composable
fun PresetsScreen(start: PresetGroup? = null) {
    val customs by remember { Core.db.dao().presets().map { l -> l.mapNotNull { runCatching { Preset.fromJson(it.json) }.getOrNull() } } }.collectAsStateWithLifecycle(emptyList())
    val active by Core.prefs.flow(Prefs.ACTIVE_PRESET).collectAsStateWithLifecycle("")
    val changed by remember { PresetEngine.changed }.collectAsStateWithLifecycle(emptyMap())
    val apply = rememberPresetApply()
    val scope = Core.actions
    val groups = remember { PresetGroup.entries.filter { it != PresetGroup.REDMAGIC || RedMagic.detected } }
    var tab by remember { mutableStateOf(start ?: groups.first()) }
    var results by remember { mutableStateOf<Pair<String, List<Outcome>>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Preset?>(null) }
    val a = LocalAccent.current
    edit?.let { p -> Editor(p, { edit = null }) }
    results?.let { (name, r) ->
        AlertDialog({ results = null }, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(name, color = Neon.text) },
            text = { LazyOutcomes(r) }, confirmButton = { TextButton({ results = null }) { Text(tr(S.close)) } })
    }
    Page(tr(S.presets), actions = { IconButton({ edit = Preset("c_" + UUID.randomUUID(), "", "", PresetGroup.CUSTOM, emptyMap()) }) { Icon(Icons.Rounded.Add, tr(S.new_preset), tint = a.main) } }) {
        item { Chips(groups, tab, { it.title }) { tab = it } }
        if (changed.isNotEmpty()) item {
            NeonCard(glow = true) {
                Title(tr(S.revert_changes))
                Body(tr(S.settings_can_go_back_to_their, changed.size), Modifier.padding(vertical = 6.dp))
                GhostButton(tr(S.restore), enabled = busy == null) { busy = "restore"; scope.launch { results = tr(S.restored) to PresetEngine.restore(); busy = null } }
            }
        }
        val list = when (tab) {
            PresetGroup.PROFILE -> Presets.profiles; PresetGroup.REDMAGIC -> Presets.redmagic; PresetGroup.PERFORMANCE -> Presets.performance
            PresetGroup.BATTERY -> Presets.battery; PresetGroup.DAILY -> Presets.daily; PresetGroup.CUSTOM -> customs
        }
        if (list.isEmpty()) item { NeonCard { Body(tr(S.no_custom_presets_yet_create_one)) } }
        items(list, { it.id }) { p ->
            NeonCard(glow = active == p.id) {
                RowItem(p.name + if (active == p.id) tr(S.active_4) else "", p.desc, iconFor(p), trailing = {
                    IconButton({ edit = if (p.group == PresetGroup.CUSTOM) p else p.copy(id = "c_" + UUID.randomUUID(), name = p.name + tr(S.copy_2), group = PresetGroup.CUSTOM) }) {
                        Icon(if (p.group == PresetGroup.CUSTOM) Icons.Rounded.Edit else Icons.Rounded.ContentCopy, tr(S.edit, p.name), tint = Neon.dim)
                    }
                })
                if (p.cost.isNotEmpty()) Body(p.cost, Modifier.padding(top = 4.dp), Neon.warn)
                Text(p.relevant().entries.joinToString(" · ") { "${it.key.label} ${it.key.format(it.value).replaceFirstChar(Char::lowercase)}" }, Modifier.padding(vertical = 8.dp), color = Neon.dim, style = MaterialTheme.typography.bodySmall,
                    // The full list is in the preview before applying.
                    maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                NeonButton(if (active == p.id) tr(S.check_again) else tr(S.apply), Modifier.fillMaxWidth(), busy == null) { apply(p) }
            }
        }
    }
}

@Composable
private fun LazyOutcomes(r: List<Outcome>) = androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
    item { Body(tr(S.of_settings_are_now_set, r.count { it.status == Status.DONE || it.status == Status.ALREADY }, r.size)) }
    items(r) { OutcomeRow(it) }
}

@Composable
private fun Editor(p: Preset, close: () -> Unit) {
    val scope = Core.actions
    var name by remember { mutableStateOf(p.name) }
    val v = remember { mutableStateMapOf<Knob, Int>().apply { putAll(p.values) } }
    AlertDialog(close, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(tr(S.custom_preset), color = Neon.text) }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) {
            item { OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text(tr(S.name)) }, singleLine = true) }
            items(Knob.entries.filter { SystemControl.unsupported(it) == null }) { k ->
                Column(Modifier.padding(top = 12.dp)) {
                    Text(k.label, color = Neon.text)
                    Chips(listOf<Int?>(null) + k.range, v[k], { it?.let(k::format) ?: tr(S.do_not_change) }) { if (it == null) v.remove(k) else v[k] = it }
                }
            }
        }
    }, confirmButton = {
        TextButton({ scope.launch { val n = p.copy(name = name.trim(), values = Knob.entries.filter { it in v }.associateWith { v[it]!! }); Core.db.dao().put(CustomPreset(n.id, n.toJson().toString())); close() } },
            enabled = name.isNotBlank() && v.isNotEmpty()) { Text(tr(S.save)) }
    }, dismissButton = {
        Row { TextButton({ scope.launch { Core.db.dao().deletePreset(p.id); close() } }) { Text(tr(S.delete), color = Neon.bad) }; TextButton(close) { Text(tr(S.cancel)) } }
    })
}
