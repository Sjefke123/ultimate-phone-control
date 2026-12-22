package com.ultimate.phonecontrol.performance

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
    val baseline by Core.prefs.flow(Prefs.BASELINE).collectAsStateWithLifecycle("{}")
    val scope = rememberCoroutineScope()
    val groups = remember { PresetGroup.entries.filter { it != PresetGroup.REDMAGIC || RedMagic.detected } }
    var tab by remember { mutableStateOf(start ?: groups.first()) }
    var results by remember { mutableStateOf<Pair<String, List<Outcome>>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Preset?>(null) }
    val a = LocalAccent.current
    edit?.let { p -> Editor(p, { edit = null }) }
    results?.let { (name, r) ->
        AlertDialog({ results = null }, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text(name, color = Neon.text) },
            text = { LazyOutcomes(r) }, confirmButton = { TextButton({ results = null }) { Text("Sluiten") } })
    }
    Page("Presets", actions = { IconButton({ edit = Preset("c_" + UUID.randomUUID(), "", "", PresetGroup.CUSTOM, emptyMap()) }) { Icon(Icons.Rounded.Add, "Nieuwe preset", tint = a.main) } }) {
        item { Chips(groups, tab, { it.title }) { tab = it } }
        if (decodeKnobs(baseline).isNotEmpty()) item {
            NeonCard(glow = true) {
                Title("Wijzigingen terugdraaien")
                Body("${decodeKnobs(baseline).size} instellingen kunnen terug naar hun oude waarde.", Modifier.padding(vertical = 6.dp))
                GhostButton("Herstellen", enabled = busy == null) { busy = "restore"; scope.launch { results = "Hersteld" to PresetEngine.restore(); busy = null } }
            }
        }
        val list = when (tab) {
            PresetGroup.REDMAGIC -> Presets.redmagic; PresetGroup.PERFORMANCE -> Presets.performance
            PresetGroup.BATTERY -> Presets.battery; PresetGroup.DAILY -> Presets.daily; PresetGroup.CUSTOM -> customs
        }
        if (list.isEmpty()) item { NeonCard { Body("Nog geen eigen presets. Maak er een met het plusteken, of kopieer een bestaande.") } }
        items(list, { it.id }) { p ->
            NeonCard(glow = active == p.id) {
                RowItem(p.name + if (active == p.id) " (actief)" else "", p.desc, iconFor(p), trailing = {
                    IconButton({ edit = if (p.group == PresetGroup.CUSTOM) p else p.copy(id = "c_" + UUID.randomUUID(), name = p.name + " (kopie)", group = PresetGroup.CUSTOM) }) {
                        Icon(if (p.group == PresetGroup.CUSTOM) Icons.Rounded.Edit else Icons.Rounded.ContentCopy, "${p.name} aanpassen", tint = Neon.dim)
                    }
                })
                Text(p.values.entries.joinToString(" · ") { "${it.key.label} ${it.key.format(it.value).lowercase()}" }, Modifier.padding(vertical = 8.dp), color = Neon.dim, style = MaterialTheme.typography.bodySmall)
                NeonButton(if (busy == p.id) "Bezig" else "Toepassen", Modifier.fillMaxWidth(), busy == null) { busy = p.id; scope.launch { results = p.name to PresetEngine.apply(p); busy = null } }
            }
        }
    }
}

@Composable
private fun LazyOutcomes(r: List<Outcome>) = androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
    item { Body("${r.count { it.status == Status.DONE || it.status == Status.ALREADY }} van ${r.size} instellingen staan nu goed.") }
    items(r) { OutcomeRow(it) }
}

@Composable
private fun Editor(p: Preset, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(p.name) }
    val v = remember { mutableStateMapOf<Knob, Int>().apply { putAll(p.values) } }
    AlertDialog(close, containerColor = androidx.compose.ui.graphics.Color(0xFF0A100E), title = { Text("Eigen preset", color = Neon.text) }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) {
            item { OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Naam") }, singleLine = true) }
            items(Knob.entries.filter { SystemControl.unsupported(it) == null }) { k ->
                Column(Modifier.padding(top = 12.dp)) {
                    Text(k.label, color = Neon.text)
                    Chips(listOf<Int?>(null) + k.range, v[k], { it?.let(k::format) ?: "Niet wijzigen" }) { if (it == null) v.remove(k) else v[k] = it }
                }
            }
        }
    }, confirmButton = {
        TextButton({ scope.launch { val n = p.copy(name = name.trim(), values = Knob.entries.filter { it in v }.associateWith { v[it]!! }); Core.db.dao().put(CustomPreset(n.id, n.toJson().toString())); close() } },
            enabled = name.isNotBlank() && v.isNotEmpty()) { Text("Opslaan") }
    }, dismissButton = {
        Row { TextButton({ scope.launch { Core.db.dao().deletePreset(p.id); close() } }) { Text("Verwijderen", color = Neon.bad) }; TextButton(close) { Text("Annuleren") } }
    })
}
