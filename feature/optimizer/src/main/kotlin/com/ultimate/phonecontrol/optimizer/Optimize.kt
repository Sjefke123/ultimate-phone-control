package com.ultimate.phonecontrol.optimizer

import android.content.Intent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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

/** Leeft buiten het scherm, zodat een analyse doorloopt als je ergens anders kijkt. */
object OptimizeRunner {
    val state = MutableStateFlow(RunState())
    fun start() {
        if (state.value.running) return
        state.value = RunState(running = true, step = "Starten")
        Core.scope.launch {
            try {
                Optimizer.run().collect { e ->
                    state.value = when (e) {
                        is OptEvent.Step -> state.value.copy(step = e.title, progress = (e.index + 1f) / e.total)
                        is OptEvent.Done -> RunState(report = e.report, scan = e.scan)
                    }
                }
            } catch (e: Exception) { state.value = RunState(error = e.message ?: "Onbekende fout") }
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
        val tr = rememberInfiniteTransition(label = "hero")
        val spin by tr.animateFloat(0f, 360f, infiniteRepeatable(tween(if (st.running) 1600 else 9000, easing = LinearEasing)), label = "spin")
        val pulse by tr.animateFloat(.5f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "pulse")
        Box(Modifier.size(232.dp).clip(CircleShape).clickable(enabled = !st.running, role = Role.Button) { if (consent) OptimizeRunner.start() else ask = true }, Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(14.dp)) {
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
                    Text("OPTIMIZE EVERYTHING", color = Neon.text, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                }
            }
        }
        st.error?.let { Body("Analyse gestopt: $it", color = Neon.bad) }
        st.report?.let { r ->
            NeonCard(glow = true, onClick = { nav("result") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Gauge(r.scoreAfter, "Score", size = 74.dp, center = "${r.scoreAfter}")
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Title("${r.actions.count { it.status == Status.DONE }} acties uitgevoerd")
                        Body("${r.findings.size} bevindingen. Tik voor het rapport.")
                    }
                }
            }
        }
        TextButton({ ask = true }) { Text("Kies wat de knop mag doen") }
    }
}

@Composable
private fun ConsentDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored by Core.prefs.flow(Prefs.ACTIONS).collectAsStateWithLifecycle(null)
    val current = stored ?: return
    var pick by remember { mutableStateOf(current) }
    Confirm("Wat mag met één klik?", "De app onthoudt dit. Wijzigingen aan instellingen zijn terug te draaien bij Presets.", "Opslaan en starten", onDismiss = onDismiss, extra = {
        OneClick.entries.forEach { o ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { pick = if (o.name in pick) pick - o.name else pick + o.name }.padding(vertical = 8.dp)) {
                Checkbox(o.name in pick, null)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(o.title, color = Neon.text)
                    Text(o.desc + if (o.access?.granted() == false) " Nog nodig: ${o.access!!.title}." else "", color = Neon.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }) { scope.launch { Core.prefs.set(Prefs.ACTIONS, pick); Core.prefs.set(Prefs.CONSENT, true); onStart() } }
}

@Composable
fun ResultScreen() {
    val st by OptimizeRunner.state.collectAsStateWithLifecycle()
    val r = st.report
    Page("Resultaat") {
        if (r == null) item { NeonCard { Body("Nog geen analyse in deze sessie. Eerdere rapporten staan bij Rapporten.") } }
        else reportItems(r)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.reportItems(r: Report) {
    item {
        NeonCard(glow = true) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                Gauge(r.scoreBefore, "Voor", center = "${r.scoreBefore}", color = LocalAccent.current.second)
                Gauge(r.scoreAfter, "Na", center = "${r.scoreAfter}")
            }
            KeyValue("Vrije opslag", "${r.freeBefore.asBytes()} → ${r.freeAfter.asBytes()}")
            KeyValue("Beschikbaar RAM", "${r.ramBefore.asBytes()} → ${r.ramAfter.asBytes()}")
            Body("RAM schommelt vanzelf; de app claimt daar geen winst op.")
        }
    }
    item { Head("Uitgevoerde acties") }
    item { NeonCard { if (r.actions.isEmpty()) Body("Je hebt geen acties gekozen.") else r.actions.forEach { OutcomeRow(it) } } }
    if (r.findings.isNotEmpty()) {
        item { Head("Voorstellen") }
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
        GhostButton("Rapport delen", Modifier.fillMaxWidth()) {
            c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r.toText()), "Rapport delen"))
        }
    }
}

@Composable
fun ReportsScreen() {
    val rows by Core.db.dao().reports().collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<Report?>(null) }
    var clear by remember { mutableStateOf(false) }
    if (clear) Confirm("Alle rapporten wissen?", "Dit kan niet ongedaan worden gemaakt.", "Wissen", true, { clear = false }) { scope.launch { Core.db.dao().clearReports() } }
    val shown = open
    androidx.activity.compose.BackHandler(shown != null) { open = null }
    val back = LocalBack.current
    CompositionLocalProvider(LocalBack provides { if (open != null) open = null else back() }) {
        Page(if (shown == null) "Rapporten" else "Rapport", actions = {
            if (shown == null && rows.isNotEmpty()) IconButton({ clear = true }) { Icon(Icons.Rounded.Delete, "Alles wissen", tint = Neon.dim) }
        }) {
            if (shown != null) reportItems(shown)
            else if (rows.isEmpty()) item { NeonCard { Body("Nog geen rapporten. Druk op Home op de grote knop.") } }
            else items(rows, { it.id }) { row ->
                val r = remember(row.id) { runCatching { Report.fromJson(row.json) }.getOrNull() }
                if (r != null) NeonCard(onClick = { open = r }) {
                    Title(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(row.time)))
                    Body("Score ${r.scoreBefore} → ${r.scoreAfter}, ${r.actions.count { it.status == Status.DONE }} acties, ${r.findings.size} bevindingen")
                }
            }
        }
    }
}
