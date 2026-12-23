package com.ultimate.phonecontrol.design

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.tr
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ultimate.phonecontrol.core.Access
import com.ultimate.phonecontrol.core.Outcome
import com.ultimate.phonecontrol.core.Shell
import com.ultimate.phonecontrol.core.Status
import com.ultimate.phonecontrol.core.openFirst

/** Base layout of every screen: title bar plus scrolling content. */
@Composable
fun Page(title: String, back: Boolean = true, actions: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    val goBack = LocalBack.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (back) 4.dp else 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back) IconButton(goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr(S.back), tint = Neon.text) }
            Text(title, Modifier.weight(1f).semantics { heading() }, color = Neon.text, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun NeonCard(modifier: Modifier = Modifier, glow: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val a = LocalAccent.current
    val shape = RoundedCornerShape(20.dp)
    val border = if (glow) Brush.linearGradient(listOf(a.main, a.second.copy(alpha = .5f), a.third.copy(alpha = .7f)))
        else Brush.verticalGradient(listOf(Color(0xFF2B3B35), Color(0xFF141C19)))
    Column(
        modifier.fillMaxWidth().clip(shape).background(Neon.card)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .035f), Color.Transparent)))
            .border(1.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(16.dp),
        content = content,
    )
}

@Composable fun Head(text: String) = Text(text, Modifier.padding(top = 10.dp, start = 4.dp).semantics { heading() }, color = Neon.text, style = MaterialTheme.typography.titleMedium)
@Composable fun Body(text: String, modifier: Modifier = Modifier, color: Color = Neon.dim) = Text(text, modifier, color = color, style = MaterialTheme.typography.bodyMedium)
@Composable fun Title(text: String, modifier: Modifier = Modifier, color: Color = Neon.text) = Text(text, modifier, color = color, style = MaterialTheme.typography.titleMedium)

@Composable
fun NeonButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Color(0xFF18211D), disabledContentColor = Color(0xFF7C8B84))) {
        icon?.let { Icon(it, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (danger) Neon.bad.copy(alpha = .6f) else Color(0xFF34453D)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (danger) Neon.bad else Neon.text)) { Text(text, textAlign = TextAlign.Center) }

@Composable
fun KeyValue(k: String, v: String) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
    Text(k, Modifier.weight(1f), color = Neon.dim, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.width(12.dp))
    Text(v, Modifier.weight(1.2f), color = Neon.text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
}

@Composable
fun RowItem(title: String, sub: String = "", icon: ImageVector? = null, tint: Color = LocalAccent.current.main, modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (onClick != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        icon?.let {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = .13f)), Alignment.Center) { Icon(it, null, Modifier.size(20.dp), tint) }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = Neon.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (sub.isNotEmpty()) Text(sub, color = Neon.dim, style = MaterialTheme.typography.bodySmall)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (onClick != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Neon.dim)
    }
}

@Composable
fun Toggle(title: String, sub: String = "", checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    RowItem(title, sub, trailing = { Switch(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = title }) },
        onClick = if (enabled) ({ onChange(!checked) }) else null)

/** Row of choices; scrolls horizontally when it does not fit. */
@Composable
fun <T> Chips(options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(label(it)) }) }
    }

@Composable
fun Gauge(pct: Int?, label: String, modifier: Modifier = Modifier, size: Dp = 92.dp, color: Color = LocalAccent.current.main, center: String = pct?.let { "$it%" } ?: "n/a") {
    val v by animateFloatAsState((pct ?: 0) / 100f, tween(900), label = "gauge")
    Column(modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                val w = 7.dp.toPx()
                drawArc(Color(0xFF1A2420), 135f, 270f, false, style = Stroke(w, cap = StrokeCap.Round))
                if (v > 0) {
                    drawArc(color.copy(alpha = .22f), 135f, 270f * v, false, style = Stroke(w * 2.1f, cap = StrokeCap.Round))
                    drawArc(color, 135f, 270f * v, false, style = Stroke(w, cap = StrokeCap.Round))
                }
            }
            Text(center, color = Neon.text, fontWeight = FontWeight.Bold, fontSize = (size.value / 5).sp)
        }
        Text(label, color = Neon.dim, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun Bar(fraction: Float, color: Color = LocalAccent.current.main, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color(0xFF1A2420))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).clip(CircleShape).background(color))
    }
}

/** Line chart with a fixed or automatic scale. */
@Composable
fun LineChart(values: List<Float>, modifier: Modifier = Modifier, min: Float? = null, max: Float? = null, color: Color = LocalAccent.current.main, desc: String) {
    Canvas(modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = desc }) {
        val lo = min ?: values.minOrNull() ?: 0f
        val hi = (max ?: values.maxOrNull() ?: 1f).coerceAtLeast(lo + 1f)
        for (i in 0..3) { val y = size.height * i / 3; drawLine(Color(0xFF1B2521), Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
        if (values.size < 2) return@Canvas
        val line = Path()
        values.forEachIndexed { i, v ->
            val p = Offset(size.width * i / (values.size - 1), size.height * (1 - (v - lo) / (hi - lo)))
            if (i == 0) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
        }
        val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = .28f), Color.Transparent)))
        drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun StackedBar(parts: List<Pair<Float, Color>>) = Canvas(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
    drawRect(Color(0xFF1A2420))
    var x = 0f
    parts.forEach { (f, c) -> drawRect(c, Offset(x, 0f), Size((size.width * f - 2.dp.toPx()).coerceAtLeast(0f), size.height)); x += size.width * f }
}

@Composable
fun Loading(text: String) = NeonCard {
    Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp); Spacer(Modifier.width(14.dp)); Body(text) }
}

@Composable
fun Confirm(title: String, text: String, ok: String, danger: Boolean = false, onDismiss: () -> Unit, extra: @Composable ColumnScope.() -> Unit = {}, onOk: () -> Unit) =
    AlertDialog(onDismiss, containerColor = Color(0xFF0A100E),
        title = { Text(title, color = Neon.text) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { if (text.isNotEmpty()) Body(text); extra() } },
        confirmButton = { TextButton({ onDismiss(); onOk() }) { Text(ok, color = if (danger) Neon.bad else LocalAccent.current.main, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(S.cancel), color = Neon.dim) } })

@Composable
fun OutcomeRow(o: Outcome) {
    val a = LocalAccent.current
    val nav = LocalNav.current
    val (icon, tint, word) = when (o.status) {
        Status.DONE -> Triple(Icons.Rounded.Check, a.main, tr(S.done))
        Status.ALREADY -> Triple(Icons.Rounded.Check, Neon.dim, tr(S.not_needed))
        Status.NEEDS_ACCESS -> Triple(Icons.Rounded.Lock, Neon.warn, tr(S.access_needed))
        Status.UNSUPPORTED -> Triple(Icons.Rounded.Block, Neon.dim, tr(S.not_supported))
        Status.FAILED -> Triple(Icons.Rounded.Close, Neon.bad, tr(S.failed))
    }
    RowItem(o.label, listOf(word, o.detail).filter { it.isNotEmpty() }.joinToString(": "), icon, tint,
        onClick = if (o.status == Status.NEEDS_ACCESS) ({ nav(if (o.needs == Access.SHELL || o.needs == Access.SECURE) "advanced" else "permissions") }) else null)
}

/** Increments on every return to the app, so screens read access and data again. */
@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val lc = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lc) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lc.addObserver(o)
        onDispose { lc.removeObserver(o) }
    }
    return tick
}

/** Returns a function that requests access through a dialog, settings or the Advanced screen. */
@Composable
fun rememberAccessRequest(onResult: () -> Unit = {}): (Access) -> Unit {
    val c = LocalContext.current
    val nav = LocalNav.current
    val activity = androidx.activity.compose.LocalActivity.current
    var asked by remember { mutableStateOf<Access?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val a = asked
        if (a != null && !a.granted(c)) {
            // Without a rationale Android will not show its dialog again: the user can then only change it in settings.
            val final = activity != null && r.filterValues { !it }.keys.none { activity.shouldShowRequestPermissionRationale(it) }
            if (final && c.openFirst(*a.intents(c).toTypedArray())) c.toast(tr(S.android_no_longer_asks, a.title))
            else c.toast(if (r.values.any { it }) tr(S.choose_precise, a.title) else tr(S.denied_you_can_change_this_under))
        }
        onResult()
    }
    return { a ->
        when {
            a == Access.SHELL || a == Access.SECURE -> { Shell.refresh(); nav("advanced") }
            a.runtimePermissions().isNotEmpty() -> { asked = a; launcher.launch(a.runtimePermissions().toTypedArray()) }
            else -> if (!c.openFirst(*a.intents(c).toTypedArray())) Toast.makeText(c, tr(S.this_device_has_no_settings_screen), Toast.LENGTH_LONG).show()
        }
    }
}

/** Card that only appears when access is missing. */
@Composable
fun AccessCard(a: Access, tick: Int) {
    var local by remember { mutableIntStateOf(0) }
    val granted = remember(tick, local) { a.granted() }
    val ask = rememberAccessRequest { local++ }
    if (!granted) NeonCard(Modifier.animateContentSize(), glow = true) {
        Title(a.title)
        Body(a.why, Modifier.padding(vertical = 6.dp))
        NeonButton(if (a == Access.SHELL || a == Access.SECURE) tr(S.set_up) else tr(S.grant_access)) { ask(a) }
    }
}

fun android.content.Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
