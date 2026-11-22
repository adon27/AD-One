package com.adone.app.core.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Motion used across the app. Two rules:
 *  - movement explains something (where a screen came from, that a number changed, that something is running);
 *  - when the phone has animations turned off (Settings > Accessibility > Remove animations), everything
 *    here shows its end state immediately and the ambient loops stand still.
 */
object Motion {
    const val QUICK = 180
    const val STANDARD = 320
    const val SLOW = 700
}

/** True when the user has switched animations off system-wide. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/**
 * Fades and lifts an item into place the first time it appears, later items slightly after earlier ones.
 * It plays once per screen visit (not again when a list item scrolls back in).
 */
fun Modifier.enterStagger(index: Int, key: Any? = Unit): Modifier = composed {
    val reduced = rememberReducedMotion()
    var played by rememberSaveable(key) { mutableStateOf(false) }
    val progress = remember(key) { Animatable(if (played || reduced) 1f else 0f) }
    LaunchedEffect(key) {
        if (!played && !reduced) {
            kotlinx.coroutines.delay((index.coerceIn(0, 10) * 45).toLong())
            progress.animateTo(1f, tween(Motion.STANDARD + 100, easing = FastOutSlowInEasing))
        }
        played = true
    }
    val lift = with(LocalDensity.current) { 18.dp.toPx() }
    graphicsLayer { alpha = progress.value; translationY = (1f - progress.value) * lift }
}

/** A number that counts to its value instead of jumping. */
@Composable
fun animatedInt(target: Int): State<Int> {
    val reduced = rememberReducedMotion()
    return animateIntAsState(target, if (reduced) tween(0) else tween(Motion.SLOW, easing = FastOutSlowInEasing), label = "count")
}

/** A fraction (0..1) that eases to its value; used by bars and rings. */
@Composable
fun animatedFraction(target: Float): State<Float> {
    val reduced = rememberReducedMotion()
    return animateFloatAsState(
        target.coerceIn(0f, 1f),
        if (reduced) tween(0) else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessVeryLow),
        label = "fraction",
    )
}

/** Value that goes 0 to 1 and back for ever (or stays at [rest] when animations are off). */
@Composable
fun pulse(periodMs: Int = 1400, rest: Float = 1f): State<Float> {
    if (rememberReducedMotion()) return remember { mutableStateOf(rest) }
    return rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(periodMs, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulseValue",
    )
}

/** Value that runs 0 to 1 at constant speed for ever (or stays at 0 when animations are off). */
@Composable
fun cycle(periodMs: Int): State<Float> {
    if (rememberReducedMotion()) return remember { mutableStateOf(0f) }
    return rememberInfiniteTransition(label = "cycle").animateFloat(
        0f, 1f, infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart), label = "cycleValue",
    )
}

/**
 * Slow drifting glow in the accent colour: the moving backdrop of the dashboard header and the About screen.
 * Three soft lights travel on different loops; it costs three gradient fills per frame and nothing else.
 */
@Composable
fun AuroraBox(modifier: Modifier = Modifier, corner: Dp = 28.dp, content: @Composable BoxScope.() -> Unit) {
    val t by cycle(24_000)
    val accent = AdColors.Blue; val soft = AdColors.BlueSoft; val base = AdColors.Surface1; val light = AdColors.isLight
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .background(base)
            .drawBehind {
                val a = (t * 2f * Math.PI).toFloat()
                val strength = if (light) 0.30f else 0.42f
                fun glow(color: Color, cx: Float, cy: Float, radius: Float, alpha: Float) {
                    drawCircle(
                        Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), center = Offset(cx, cy), radius = radius),
                        radius = radius, center = Offset(cx, cy),
                    )
                }
                val w = size.width; val h = size.height; val r = maxOf(w, h)
                glow(accent, w * (0.22f + 0.16f * cos(a)), h * (0.30f + 0.30f * sin(a)), r * 0.62f, strength)
                glow(soft, w * (0.80f + 0.14f * cos(a * 2f + 1.3f)), h * (0.20f + 0.22f * sin(a * 2f + 0.4f)), r * 0.46f, strength * 0.55f)
                glow(accent, w * (0.62f + 0.22f * sin(a + 2.1f)), h * (0.95f + 0.18f * cos(a + 0.7f)), r * 0.55f, strength * 0.7f)
            },
        content = content,
    )
}

/** One arc of a ring: how full it is (0..1) and its colour. */
data class RingArc(val fraction: Float, val color: Color)

/**
 * Concentric progress rings that sweep to their values. The outermost arc is first in [arcs].
 * Decorative by itself: the numbers it shows are also written as text next to it by the caller.
 */
@Composable
fun ProgressRings(arcs: List<RingArc>, modifier: Modifier = Modifier, diameter: Dp = 96.dp, stroke: Dp = 9.dp, gap: Dp = 4.dp, content: @Composable BoxScope.() -> Unit = {}) {
    val animated = arcs.map { animatedFraction(it.fraction) }
    val track = AdColors.Surface2
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val s = stroke.toPx(); val g = gap.toPx()
            arcs.forEachIndexed { i, arc ->
                val inset = s / 2f + i * (s + g)
                val d = size.minDimension - inset * 2f
                if (d <= s) return@forEachIndexed
                val topLeft = Offset(inset, inset); val box = Size(d, d)
                drawArc(track, 0f, 360f, false, topLeft, box, style = Stroke(s))
                val sweep = 360f * animated[i].value
                if (sweep > 0.5f) drawArc(arc.color, -90f, sweep, false, topLeft, box, style = Stroke(s, cap = StrokeCap.Round))
            }
        }
        content()
    }
}

/** A thick rounded bar split in two parts that grow to their share (for example income against spending). */
@Composable
fun SplitBar(leftShare: Float, left: Color, right: Color, modifier: Modifier = Modifier) {
    val share by animatedFraction(leftShare)
    val track = AdColors.Surface2
    Canvas(modifier.fillMaxWidth().height(12.dp)) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        val gap = 3.dp.toPx()
        val lw = (size.width * share - gap / 2f).coerceAtLeast(0f)
        val rw = (size.width * (1f - share) - gap / 2f).coerceAtLeast(0f)
        if (lw > size.height / 2f) drawRoundRect(left, size = Size(lw, size.height), cornerRadius = r)
        if (rw > size.height / 2f) drawRoundRect(right, topLeft = Offset(size.width - rw, 0f), size = Size(rw, size.height), cornerRadius = r)
    }
}

/** A light band sweeping across a placeholder while content loads. */
@Composable
fun ShimmerBlock(modifier: Modifier = Modifier, height: Dp = 72.dp) {
    val t by cycle(1300)
    val base = AdColors.Surface1; val shine = AdColors.Surface2
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp)).drawBehind {
            val x = size.width * (t * 2f - 0.5f)
            drawRect(Brush.linearGradient(listOf(base, shine, base), start = Offset(x - size.width * 0.4f, 0f), end = Offset(x + size.width * 0.4f, size.height)))
        }
    )
}
