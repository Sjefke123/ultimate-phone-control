package com.ultimate.phonecontrol.design

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.tr
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ultimate.phonecontrol.core.Core
import com.ultimate.phonecontrol.core.Outcome
import com.ultimate.phonecontrol.core.Plan
import com.ultimate.phonecontrol.core.Preset
import com.ultimate.phonecontrol.core.PresetEngine
import com.ultimate.phonecontrol.core.Status
import kotlinx.coroutines.launch

/** Shows what a preset will change, applies it after a yes, and then shows the real result with an undo. */
@Composable
fun rememberPresetApply(onDone: () -> Unit = {}): (Preset) -> Unit {
    var ask by remember { mutableStateOf<Preset?>(null) }
    var plan by remember { mutableStateOf<List<Plan>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, List<Outcome>>?>(null) }
    val nav = LocalNav.current
    val accent = LocalAccent.current.main
    fun run(title: String, work: suspend () -> List<Outcome>) {
        busy = true
        // Runs on after this dialog closes, so a change is never left half done.
        Core.actions.launch { try { result = title to work(); onDone() } finally { busy = false; ask = null } }
    }
    LaunchedEffect(ask) { plan = null; ask?.let { plan = PresetEngine.plan(it) } }

    ask?.let { p ->
        val l = plan
        val go = l?.count { it.status == Status.DONE } ?: 0
        AlertDialog({ if (!busy) ask = null }, containerColor = Color(0xFF0A100E), title = { Text(p.name, color = Neon.text) },
            text = {
                if (l == null || busy) Loading(if (busy) tr(S.applying) else tr(S.checking_your_current_settings))
                else LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    if (p.cost.isNotEmpty()) item { Body(tr(S.what_you_give_up, p.cost), Modifier.padding(bottom = 6.dp), Neon.warn) }
                    if (go > 0) { item { Title(tr(S.will_change, go)) }; items(l.filter { it.status == Status.DONE }) { RowItem(it.knob.label, it.note, Icons.Rounded.Tune) } }
                    val same = l.filter { it.status == Status.ALREADY }
                    if (same.isNotEmpty()) item { Title(tr(S.already_right, same.size), Modifier.padding(top = 8.dp)); Body(same.joinToString { it.knob.label }) }
                    val lock = l.filter { it.status == Status.NEEDS_ACCESS }
                    if (lock.isNotEmpty()) { item { Title(tr(S.skipped_needs_permission, lock.size), Modifier.padding(top = 8.dp)) }
                        items(lock.groupBy { it.note }.toList()) { (why, k) -> RowItem(why, k.joinToString { it.knob.label }, Icons.Rounded.Lock, Neon.warn) { ask = null; nav("permissions") } } }
                    val no = l.filter { it.status == Status.UNSUPPORTED }
                    if (no.isNotEmpty()) { item { Title(tr(S.not_on_this_device, no.size), Modifier.padding(top = 8.dp)) }; items(no) { RowItem(it.knob.label, it.note, Icons.Rounded.Block, Neon.dim) } }
                }
            },
            confirmButton = { TextButton({ run(p.name) { PresetEngine.apply(p) } }, enabled = l != null && !busy && l.any { it.status == Status.DONE || it.status == Status.ALREADY }) { Text(if (go == 0) tr(S.mark_as_active) else tr(S.apply_changes, go)) } },
            dismissButton = { TextButton({ ask = null }, enabled = !busy) { Text(tr(S.cancel), color = Neon.dim) } })
    }
    result?.let { (name, r) ->
        AlertDialog({ if (!busy) result = null }, containerColor = Color(0xFF0A100E), title = { Text(name, color = Neon.text) },
            text = {
                if (busy) Loading(tr(S.restoring)) else LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    item { Body(tr(S.of_settings_are_now_set, r.count { it.status == Status.DONE || it.status == Status.ALREADY }, r.size)) }
                    items(r.sortedBy { it.status == Status.ALREADY }) { OutcomeRow(it) }
                }
            },
            confirmButton = { TextButton({ result = null }, enabled = !busy) { Text(tr(S.keep), color = accent) } },
            dismissButton = { if (name != RESTORED) Row { TextButton({ run(RESTORED) { PresetEngine.restore() } }, enabled = !busy) { Text(tr(S.undo_everything), color = Neon.bad) } } })
    }
    return { ask = it }
}

private val RESTORED get() = tr(S.restored)
