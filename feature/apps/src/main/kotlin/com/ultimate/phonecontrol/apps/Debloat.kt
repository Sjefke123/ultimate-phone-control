package com.ultimate.phonecontrol.apps

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.design.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

/** Removes system apps by profile or by hand. The owner sees what each one does and what this combination breaks; every removal can be undone. */
@Composable
fun DebloatScreen() {
    val tick = rememberResumeTick()
    val scope = Core.actions
    val nav = LocalNav.current
    val c = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    val list by produceState<List<Suggestion>?>(null, tick, reload) { value = Debloat.suggestions() }
    val removed by produceState<List<RemovedApp>>(emptyList(), tick, reload) { value = AppsRepo.removed() }
    val own by remember { Core.prefs.flow(Prefs.DEBLOAT) }.collectAsState(emptySet())
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var profile by remember { mutableStateOf<DebloatProfile?>(null) }
    var results by remember { mutableStateOf<List<Outcome>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf<List<RemovedApp>?>(null) }
    val l = list
    val open = l.orEmpty().filter { !it.known.risky && !it.known.never }
    val chosen = open.filter { it.app.pkg in picked }
    val broken by produceState<List<String>?>(null, l, picked) { value = null; value = Debloat.check(chosen.map { it.app.pkg }.toSet(), l.orEmpty().map { it.app }) }
    fun run(work: List<suspend () -> Outcome>) {
        busy = true; results = emptyList()
        scope.launch { try { work.forEach { results = results + it() } } finally { busy = false; picked = emptySet(); profile = null; reload++ } }
    }
    if (ask) Confirm(tr(S.remove_system_app, tr(S.apps_count, chosen.size)) + "?", tr(S.remove_warning), tr(S.remove), danger = true, onDismiss = { ask = false }, extra = {
        Spacer(Modifier.height(8.dp)); chosen.forEach { Body("\u2022 " + it.app.label) }
        broken.orEmpty().forEach { Spacer(Modifier.height(8.dp)); Text(it, color = Neon.warn) }
        Spacer(Modifier.height(8.dp)); Body(tr(S.restart_hint))
    }) { run(chosen.map { s -> suspend { AppsRepo.removeSystem(s.app) } }) }
    back?.let { r -> Confirm(tr(S.reinstall_app, if (r.size == 1) r[0].label else tr(S.apps_count, r.size)) + "?", tr(S.reinstall_note), tr(S.reinstall), onDismiss = { back = null }) {
        run(r.map { a -> suspend { AppsRepo.reinstall(a) } }) } }
    Page(tr(S.unneeded_apps)) {
        item { NeonCard { Body(tr(S.debloat_intro)) } }
        listOf(Access.SHELL, Access.USAGE).filterNot { it.granted() }.forEach { a -> item { AccessCard(a, tick) } }
        if (results.isNotEmpty()) item { NeonCard(glow = true) { results.forEach { OutcomeRow(it) } } }
        if (l == null) { item { Loading(tr(S.loading_apps)) }; return@Page }
        item {
            NeonCard {
                Chips(DebloatProfile.entries, profile, { it.title }) { p -> profile = p; picked = open.filter { p.takes(it.known) }.map { it.app.pkg }.toSet() }
                profile?.let { Body(it.text) }
                Title(if (chosen.isEmpty()) tr(S.nothing_selected) else tr(S.selected_n, chosen.size))
                val b = broken
                if (chosen.isNotEmpty() && b != null) {
                    if (b.isEmpty()) Body(tr(S.check_ok)) else { Text(tr(S.check_warn), color = Neon.warn); b.forEach { Body(it) } }
                }
                Spacer(Modifier.height(8.dp))
                NeonButton(tr(S.remove_selected, chosen.size), Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty() && b != null && !busy && Access.SHELL.granted()) { ask = true }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chosen.isNotEmpty()) GhostButton(tr(S.save_selection)) { val now = picked; scope.launch { Core.prefs.set(Prefs.DEBLOAT, now); c.toast(tr(S.selection_saved)) } }
                    if (own.isNotEmpty()) GhostButton(tr(S.d_own)) { profile = null; picked = own }
                }
            }
        }
        if (l.isEmpty()) item { NeonCard { Body(tr(S.no_suggestions)) } }
        listOf(1 to S.grp1, 2 to S.grp2, 3 to S.grp3, 0 to S.grp0, 8 to S.grp8, 9 to S.grp9).forEach { (level, head) ->
            val part = l.filter { it.known.level == level }
            if (part.isNotEmpty()) item { Head(tr(head)) }
            items(part, { it.app.pkg }) { s ->
                val on = s.app.pkg in picked
                val free = level < 8
                fun flip() { profile = null; picked = if (on) picked - s.app.pkg else picked + s.app.pkg }
                NeonCard(onClick = { if (free) flip() else nav("app/${s.app.pkg}") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(s.app.pkg); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Title(s.app.label); Body(s.known.what); Body(tr(S.you_lose, s.known.lose)) }
                        if (free) Checkbox(on, { flip() }, Modifier.semantics { contentDescription = s.app.label })
                        else Icon(if (level == 9) Icons.Rounded.Shield else Icons.Rounded.Warning, tr(head), tint = if (level == 9) Neon.dim else Neon.warn)
                    }
                }
            }
        }
        if (removed.isNotEmpty()) {
            item { Head(tr(S.removed)) }
            item { NeonCard { removed.forEach { a -> RowItem(a.label, a.pkg) { if (!busy) back = listOf(a) } }; if (removed.size > 1) GhostButton(tr(S.reinstall_all), Modifier.fillMaxWidth(), enabled = !busy) { back = removed } } }
        }
        item { NeonCard { Body(tr(S.source_note)) } }
    }
}
