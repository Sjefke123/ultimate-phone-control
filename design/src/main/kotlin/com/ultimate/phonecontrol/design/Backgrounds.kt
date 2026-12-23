package com.ultimate.phonecontrol.design

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.tr
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class Backdrop(@param:androidx.annotation.StringRes val titleId: Int) {
    AMOLED(S.amoled_black), GALAXY(S.dark_galaxy), WAVES(S.neon_waves), CYBER(S.cyberpunk), AURORA(S.aurora), MINIMAL(S.minimal_black), CUSTOM(S.custom_image);
    val title get() = tr(titleId)
}

private class Dot(val x: Float, val y: Float, val r: Float, val speed: Float, val phase: Float, val tint: Int)

fun decodeSampled(path: String, maxPx: Int): ImageBitmap? = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / s > maxPx) s *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
}.getOrNull()

/** False while nobody touches the display, in battery saver or when animations are off: then nothing may move just for decoration. */
val LocalMotion = compositionLocalOf { true }

/** Clock for decorative motion in seconds, about 30 frames per second. Read it only while drawing, so nothing recomposes. Stands still if [run] is false or the app is not visible. */
@Composable
fun motionClock(run: Boolean, start: Float = 0f): FloatState {
    val t = remember { mutableFloatStateOf(start) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (run) LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { delay(33); t.floatValue += 0.033f } } }
    return t
}

@Composable
fun AnimatedBackdrop(kind: Backdrop, motion: Boolean, wallpaper: String, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val t = motionClock(motion && kind != Backdrop.MINIMAL && kind != Backdrop.CUSTOM, 12f)
    val dots = remember(kind) {
        val rnd = Random(7)
        List(if (kind == Backdrop.GALAXY) 130 else 42) {
            Dot(rnd.nextFloat(), rnd.nextFloat(), .6f + rnd.nextFloat() * 1.6f, .2f + rnd.nextFloat(), rnd.nextFloat() * 6.28f, rnd.nextInt(3))
        }
    }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (kind == Backdrop.CUSTOM) {
            val img by produceState<ImageBitmap?>(null, wallpaper) {
                value = withContext(Dispatchers.IO) { if (wallpaper.isEmpty()) null else decodeSampled(wallpaper.substringBefore('?'), 2000) }
            }
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)))
        } else Canvas(Modifier.fillMaxSize()) {
            val time = t.floatValue
            when (kind) {
                Backdrop.AMOLED -> { glow(accent.main, .85f, .1f, .16f, time); glow(accent.second, .1f, .75f, .12f, time + 9); waves(accent, time, 2, .16f); particles(dots, accent, time) }
                Backdrop.GALAXY -> { glow(accent.third, .3f, .3f, .28f, time * .5f); glow(accent.second, .75f, .65f, .22f, time * .5f + 5); particles(dots, accent, time * .3f, twinkle = true) }
                Backdrop.WAVES -> { waves(accent, time, 6, .42f); particles(dots, accent, time) }
                Backdrop.CYBER -> { glow(accent.third, .5f, .55f, .3f, 0f); grid(accent, time) }
                Backdrop.AURORA -> aurora(accent, time)
                else -> Unit
            }
        }
    }
}

private fun DrawScope.glow(c: Color, x: Float, y: Float, a: Float, t: Float) {
    val center = Offset(size.width * (x + .07f * sin(t * .22f)), size.height * (y + .05f * cos(t * .17f)))
    drawRect(Brush.radialGradient(listOf(c.copy(alpha = a), Color.Transparent), center, size.maxDimension * .5f))
}

private fun DrawScope.particles(dots: List<Dot>, a: Accent, t: Float, twinkle: Boolean = false) {
    val cs = listOf(a.main, a.second, a.third)
    for (d in dots) {
        val y = ((d.y - t * d.speed * .012f) % 1f + 1f) % 1f
        val x = d.x + .012f * sin(t * .4f + d.phase)
        val alpha = (if (twinkle) .5f else .3f) * (.55f + .45f * sin(t * (if (twinkle) 4f else 1f) * d.speed + d.phase))
        val p = Offset(x * size.width, y * size.height)
        drawCircle(cs[d.tint].copy(alpha = alpha * .25f), d.r.dp.toPx() * 3, p)
        drawCircle(cs[d.tint].copy(alpha = alpha), d.r.dp.toPx(), p)
    }
}

private fun DrawScope.waves(a: Accent, t: Float, n: Int, alpha: Float) {
    val cs = listOf(a.main, a.second, a.third)
    repeat(n) { i ->
        val base = size.height * (.35f + .5f * (i + 1f) / (n + 1))
        val path = Path()
        var x = 0f
        while (x <= size.width + 24) {
            val u = x / size.width
            val y = base + size.height * .035f * sin(u * 2 * PI.toFloat() * (1 + i * .22f) + t * (.35f + i * .06f) + i) +
                size.height * .015f * sin(u * 9f - t * .5f + i * 2)
            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            x += 24f
        }
        val c = cs[i % 3]
        drawPath(path, c.copy(alpha = alpha * .18f), style = Stroke(9.dp.toPx()))
        drawPath(path, c.copy(alpha = alpha), style = Stroke(1.2.dp.toPx()))
    }
}

private fun DrawScope.grid(a: Accent, t: Float) {
    val horizon = size.height * .55f
    val h = size.height - horizon
    repeat(14) { i ->
        val f = ((i + t * .35f) % 14f) / 14f
        val y = horizon + h * f * f
        drawLine(a.main.copy(alpha = .45f * f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    }
    for (i in -9..9) drawLine(a.second.copy(alpha = .22f), Offset(size.width / 2 + i * size.width * .035f, horizon), Offset(size.width / 2 + i * size.width * .35f, size.height), 1.dp.toPx())
    drawLine(a.third.copy(alpha = .8f), Offset(0f, horizon), Offset(size.width, horizon), 1.5.dp.toPx())
}

private fun DrawScope.aurora(a: Accent, t: Float) {
    listOf(a.main, a.second, a.third).forEachIndexed { i, c ->
        val path = Path().apply { moveTo(0f, 0f) }
        var x = 0f
        while (x <= size.width + 32) {
            val u = x / size.width
            path.lineTo(x, size.height * (.28f + i * .13f + .09f * sin(u * 4f + t * .25f + i * 2) + .04f * sin(u * 11f - t * .33f)))
            x += 32f
        }
        path.lineTo(size.width, 0f); path.close()
        drawPath(path, Brush.verticalGradient(listOf(Color.Transparent, c.copy(alpha = .26f), Color.Transparent), 0f, size.height * (.6f + i * .12f)), blendMode = BlendMode.Plus)
    }
}
