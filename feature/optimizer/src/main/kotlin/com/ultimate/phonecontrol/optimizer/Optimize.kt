package com.ultimate.phonecontrol.optimizer

import com.ultimate.phonecontrol.core.R.string as S
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

data class RunState(val running: Boolean = false, val step: String = "", val progress: Float = 0f, val report: Report? = null, val scan: ScanResult? = null, val error: String? = null)

/** Lives outside the screen, so an analysis continues while you look elsewhere. */
object OptimizeRunner {
    val state = MutableStateFlow(RunState())
    fun start() {
        if (state.value.running) return
        state.value = RunState(running = true, step = tr(S.start))
        Core.scope.launch {
            try {
                Optimizer.run().collect { e ->
                    state.value = when (e) {
                        is OptEvent.Step -> state.value.copy(step = e.title, progress = (e.index + 1f) / e.total)
                        is OptEvent.Done -> RunState(report = e.report, scan = e.scan)
                    }
                }
            } catch (e: Exception) { state.value = RunState(error = e.message ?: tr(S.unknown_error)) }
        }
    }
}

@Composable
fun OptimizeHero() {
    val st by OptimizeRunner.state.collectAsStateWithLifecycle()
    val consent by Core.prefs.flow(Prefs.CONSENT).collectAsStateWithLifecycle(false)
    val a = LocalAccent.current
    val nav = LocalNav.current
    var ask by remember { mutableStateOf(false) }
    if (ask) ConsentDialog({ ask = false }) { OptimizeRunner.start() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val clock = motionClock(st.running || LocalMotion.current)
        Box(Modifier.size(232.dp).clip(CircleShape).clickable(enabled = !st.running, role = Role.Button) { if (consent) OptimizeRunner.start() else ask = true }, Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(14.dp)) {
                val time = clock.floatValue
                val spin = time * (if (st.running) 225f else 40f) % 360f
                val pulse = .75f - .25f * kotlin.math.cos(time * 1.75f)
                drawCircle(Brush.radialGradient(listOf(a.main.copy(alpha = .30f * pulse), Color.Transparent)))
                val sweep = Brush.sweepGradient(listOf(a.main, a.second, a.third, a.main))
                val w = 5.dp.toPx()
                drawCircle(Color(0xFF14201B), size.minDimension / 2 - w, style = Stroke(w))
                if (st.running) drawArc(sweep, -90f, 360 * st.progress, false, style = Stroke(w * 1.6f, cap = StrokeCap.Round))
                else {
                    drawArc(sweep, spin, 250f, false, style = Stroke(w * 2.6f, cap = StrokeCap.Round), alpha = .22f)
                    drawArc(sweep, spin, 250f, false, style = Stroke(w, cap = StrokeCap.Round))
                }
                if (st.running) drawArc(a.main.copy(alpha = .5f), spin, 40f, false, topLeft = center.copy(center.x * .16f, center.y * .16f), size = size * .84f, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            Column(Modifier.padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (st.running) {
                    Text("${(st.progress * 100).toInt()}%", color = Neon.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text(st.step, color = Neon.dim, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                } else {
                    Icon(Icons.Rounded.Bolt, null, Modifier.size(34.dp), a.main)
                    Text(tr(S.optimize_everything), color = Neon.text, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                }
            }
        }
        st.error?.let { Body(tr(S.analysis_stopped, it), color = Neon.bad) }
        st.report?.let { r ->
            NeonCard(glow = true, onClick = { nav("result") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(r.scoreAfter, tr(S.score_2), size = 74.dp, center = "${r.scoreAfter}")
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Title(tr(S.actions_completed, r.actions.count { it.status == Status.DONE }))
                        Body(tr(S.findings_tap_for_the_report, r.findings.size))
                    }
                }
            }
        }
        TextButton({ ask = true }) { Text(tr(S.choose_what_the_button_may_do)) }
    }
}

@Composable
private fun ConsentDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    val scope = Core.actions
    val stored by Core.prefs.flow(Prefs.ACTIONS).collectAsStateWithLifecycle(null)
    val current = stored ?: return
    var pick by remember { mutableStateOf(current) }
    Confirm(tr(S.what_may_one_click_do), tr(S.the_app_remembers_this_settings_changes), tr(S.save_and_start), onDismiss = onDismiss, extra = {
        OneClick.entries.forEach { o ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { pick = if (o.name in pick) pick - o.name else pick + o.name }.padding(vertical = 8.dp)) {
                Checkbox(o.name in pick, null)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(o.title, color = Neon.text)
                    Text(o.desc + if (o.access?.granted() == false) tr(S.still_needed, o.access!!.title) else "", color = Neon.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }) { scope.launch { Core.prefs.set(Prefs.ACTIONS, pick); Core.prefs.set(Prefs.CONSENT, true); onStart() } }
}

@Composable
fun ResultScreen() {
    val st by OptimizeRunner.state.collectAsStateWithLifecycle()
    val r = st.report
    Page(tr(S.result)) {
        if (r == null) item { NeonCard { Body(tr(S.no_analysis_in_this_session_yet)) } }
        else reportItems(r)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.reportItems(r: Report) {
    item {
        NeonCard(glow = true) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                Gauge(r.scoreBefore, tr(S.before), center = "${r.scoreBefore}", color = LocalAccent.current.second)
                Gauge(r.scoreAfter, tr(S.after), center = "${r.scoreAfter}")
            }
            KeyValue(tr(S.free_storage), "${r.freeBefore.asBytes()} → ${r.freeAfter.asBytes()}")
            KeyValue(tr(S.available_ram), "${r.ramBefore.asBytes()} → ${r.ramAfter.asBytes()}")
            Body(tr(S.ram_fluctuates_on_its_own_the))
        }
    }
    item { Head(tr(S.completed_actions)) }
    item { NeonCard { if (r.actions.isEmpty()) Body(tr(S.you_chose_no_actions)) else r.actions.forEach { OutcomeRow(it) } } }
    if (r.findings.isNotEmpty()) {
        item { Head(tr(S.suggestions)) }
        item {
            val nav = LocalNav.current
            NeonCard {
                r.findings.forEach { f ->
                    RowItem(f.title, f.detail, if (f.severity >= 2) Icons.Rounded.Warning else Icons.Rounded.Lightbulb,
                        if (f.severity >= 2) Neon.bad else if (f.severity == 1) Neon.warn else Neon.dim) { nav(f.route) }
                }
            }
        }
    }
    item {
        val c = LocalContext.current
        GhostButton(tr(S.share_report), Modifier.fillMaxWidth()) {
            c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r.toText()), tr(S.share_report)))
        }
    }
}

@Composable
fun ReportsScreen() {
    val rows by Core.db.dao().reports().collectAsStateWithLifecycle(emptyList())
    val scope = Core.actions
    var open by remember { mutableStateOf<Report?>(null) }
    var clear by remember { mutableStateOf(false) }
    if (clear) Confirm(tr(S.clear_all_reports), tr(S.this_cannot_be_undone), tr(S.clear), true, { clear = false }) { scope.launch { Core.db.dao().clearReports() } }
    val shown = open
    androidx.activity.compose.BackHandler(shown != null) { open = null }
    val back = LocalBack.current
    CompositionLocalProvider(LocalBack provides { if (open != null) open = null else back() }) {
        Page(if (shown == null) tr(S.reports) else tr(S.report), actions = {
            if (shown == null && rows.isNotEmpty()) IconButton({ clear = true }) { Icon(Icons.Rounded.Delete, tr(S.clear_all), tint = Neon.dim) }
        }) {
            if (shown != null) reportItems(shown)
            else if (rows.isEmpty()) item { NeonCard { Body(tr(S.no_reports_yet_press_the_big)) } }
            else items(rows, { it.id }) { row ->
                val r = remember(row.id) { runCatching { Report.fromJson(row.json) }.getOrNull() }
                if (r != null) NeonCard(onClick = { open = r }) {
                    Title(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(row.time)))
                    Body(tr(S.score_actions_findings, r.scoreBefore, r.scoreAfter, r.actions.count { it.status == Status.DONE }, r.findings.size))
                }
            }
        }
    }
}
