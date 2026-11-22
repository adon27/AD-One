package com.adone.app.feature.nettools.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.pulse
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.domain.HostList
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.SpeedMath
import kotlinx.coroutines.launch

/** Base of the view models that offer favourite hosts. The list is shared by ping, multi-ping, traceroute and the port checker. */
internal open class NetViewModel(protected val store: NetStore) : ViewModel() {
    var favourites by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        viewModelScope.launch { favourites = safelyOrNull { store.favourites() } ?: emptyList() }
    }

    fun toggleFavourite(host: String) {
        val clean = HostRules.normalise(host)
        if (HostRules.kind(clean) == null) return
        favourites = HostList.toggle(favourites, clean)
        val snapshot = favourites
        viewModelScope.launch { safelyOrNull { store.saveFavourites(snapshot) } }
    }
}

/** Frame of every tool screen: title bar with Back, and one scrolling column with even spacing. */
@Composable
internal fun NetScreen(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    ScreenScaffold(title = title, onBack = onBack, actions = actions, snackbar = snackbar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** Keeps the display awake while a measurement runs: a phone that dozes throttles the network and spoils the result. */
@Composable
internal fun KeepScreenOn(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(active) {
        if (active) view.keepScreenOn = true
        onDispose { if (active) view.keepScreenOn = false }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    var hops = 0
    while (c != null && hops++ < 12) {
        if (c is Activity) return c
        c = (c as? ContextWrapper)?.baseContext
    }
    return null
}

/**
 * Calls [onHidden] when the app goes to the background (not when the screen merely rotates). Android limits
 * the network of apps that are not visible, so a test that kept running there would report nonsense.
 * Leaving the screen with Back ends its view model, which stops the test by itself.
 */
@Composable
internal fun StopWhenHidden(onHidden: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val current by rememberUpdatedState(onHidden)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && context.findActivity()?.isChangingConfigurations != true) current()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Runs [block] for as long as the screen is actually visible, restarting it when the app returns from the
 * background. For the once-a-second readers (signal strength, traffic counters): nothing is sampled while
 * nobody can see it.
 */
@Composable
internal fun WhileVisible(block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(block)
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { current() }
    }
}

internal fun Context.copyText(label: String, text: String): Boolean = try {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text)) != null
} catch (e: RuntimeException) {
    false
}

/** Small explanatory text under or between controls. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, color: Color = AdColors.TextDim) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

/** A result or an error in a card; errors carry the warning colour and are announced by their text, not colour alone. */
@Composable
internal fun MessageCard(text: String, bad: Boolean = false, modifier: Modifier = Modifier) {
    AdCard(modifier) {
        Text(if (bad) "Problem" else "Result", style = MaterialTheme.typography.labelMedium, color = if (bad) AdColors.Bad else AdColors.BlueSoft)
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Start while idle, Stop while running: one place, so the thumb never has to look for the other button. */
@Composable
internal fun RunButton(
    running: Boolean, onStart: () -> Unit, onStop: () -> Unit, startTag: String, stopTag: String,
    modifier: Modifier = Modifier, startLabel: String = "Start", stopLabel: String = "Stop", enabled: Boolean = true,
) {
    if (running) {
        OutlinedButton(onClick = onStop, modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(stopTag)) {
            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stopLabel)
        }
    } else {
        Button(onClick = onStart, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(startTag)) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(startLabel)
        }
    }
}

/**
 * The host entry used by every probing tool. Free text in, but nothing typed here reaches a tool before
 * [HostRules] has accepted it. The star saves or removes the host as a favourite; saved hosts are one tap below.
 */
@Composable
internal fun HostField(
    value: String, onChange: (String) -> Unit, tag: String,
    modifier: Modifier = Modifier, label: String = "Host name or IP address", error: String? = null, enabled: Boolean = true,
    favourites: List<String> = emptyList(), onToggleFavourite: ((String) -> Unit)? = null, onGo: (() -> Unit)? = null,
) {
    val clean = HostRules.normalise(value)
    val saved = clean in favourites
    val star: (@Composable () -> Unit)? = if (onToggleFavourite == null) null else ({
        IconButton(onClick = { onToggleFavourite(clean) }, enabled = HostRules.kind(clean) != null) {
            Icon(
                if (saved) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = if (saved) "Remove from favourites" else "Save as favourite",
                tint = if (saved) AdColors.Warn else AdColors.TextDim,
            )
        }
    })
    val errorText: (@Composable () -> Unit)? = if (error == null) null else ({ Text(error, color = AdColors.Bad) })
    Column(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { text -> if (text.length <= 260) onChange(text.filter { it.code >= 32 }) },
            label = { Text(label) },
            singleLine = true,
            enabled = enabled,
            isError = error != null,
            supportingText = errorText,
            trailingIcon = star,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { onGo?.invoke() }),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
        if (favourites.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                favourites.forEach { host ->
                    AssistChip(onClick = { onChange(host) }, label = { Text(host, maxLines = 1) }, enabled = enabled)
                }
            }
        }
    }
}

/** Up to four number tiles in a row. */
@Composable
internal fun StatRow(vararg items: Pair<String, String>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, value) -> StatTile(label, value, Modifier.weight(1f)) }
    }
}

/** Label and value on one line; with [copy], tapping copies the value. */
@Composable
internal fun InfoRow(label: String, value: String, copy: Boolean = false, onCopied: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val shown = value.ifBlank { "–" }
    val base = Modifier.fillMaxWidth().heightIn(min = if (copy) 48.dp else 32.dp)
    Row(
        if (copy && value.isNotBlank()) base.clickable(onClickLabel = "Copy $label") {
            if (context.copyText(label, value)) onCopied?.invoke("$label copied")
        } else base,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.width(120.dp))
        Text(shown, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (copy && value.isNotBlank()) Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = AdColors.TextDim, modifier = Modifier.size(18.dp))
    }
}

/** One series of a [LineChart]. A null value is a gap (a lost probe, a failed sample) and gets a mark on the baseline. */
internal data class ChartLine(val values: List<Float?>, val color: Color, val fill: Boolean = false)

/**
 * Line chart drawn directly on a canvas. The vertical scale follows the largest value shown (never below
 * [minTop]) and eases when it changes, so a single spike does not make the whole chart jump.
 * [slots] reserves room for that many points, so a live series grows from left to right instead of stretching.
 */
@Composable
internal fun LineChart(
    lines: List<ChartLine>, modifier: Modifier = Modifier, height: Dp = 140.dp, minTop: Float = 1f, slots: Int = 0,
    grid: Boolean = true, description: String = "Chart",
) {
    val peak = lines.maxOfOrNull { line -> line.values.maxOfOrNull { it ?: 0f } ?: 0f } ?: 0f
    val top by animateFloatAsState(maxOf(peak * 1.15f, minTop, 0.0001f), label = "chartTop")
    val gridColor = AdColors.Hairline
    val gapColor = AdColors.Bad
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val h = size.height
        val w = size.width
        if (grid) for (i in 0..3) {
            val y = h * i / 3f
            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        val stroke = 2.dp.toPx()
        lines.forEach { line ->
            val n = maxOf(slots, line.values.size)
            if (line.values.isEmpty()) return@forEach
            val step = if (n > 1) w / (n - 1) else 0f
            val path = Path()
            var open = false
            var firstX = 0f
            var lastX = 0f
            var points = 0
            var gaps = false
            line.values.forEachIndexed { i, v ->
                val x = i * step
                if (v == null) {
                    open = false
                    gaps = true
                    drawLine(gapColor, Offset(x, h), Offset(x, h - 8.dp.toPx()), strokeWidth = stroke)
                } else {
                    val y = h - (v / top).coerceIn(0f, 1f) * (h - stroke) - stroke / 2f
                    if (!open) {
                        path.moveTo(x, y)
                        open = true
                        if (points == 0) firstX = x
                    } else path.lineTo(x, y)
                    lastX = x
                    points++
                    // A reply between two losses is a single point: a line needs two, so it gets a dot.
                    if (line.values.getOrNull(i - 1) == null && line.values.getOrNull(i + 1) == null) drawCircle(line.color, stroke, Offset(x, y))
                }
            }
            if (points >= 2) {
                if (line.fill && !gaps) {
                    val area = Path().apply { addPath(path); lineTo(lastX, h); lineTo(firstX, h); close() }
                    drawPath(area, Brush.verticalGradient(listOf(line.color.copy(alpha = 0.30f), Color.Transparent), startY = 0f, endY = h))
                }
                drawPath(path, line.color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Coloured dot and name for each series of a chart, so the lines are told apart by label and not by colour alone. */
@Composable
internal fun ChartLegend(vararg items: Pair<String, Color>) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(10.dp)) { drawCircle(color) }
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            }
        }
    }
}

/**
 * The speed dial: a 240 degree arc that sweeps to the current rate on a logarithmic scale, with marks at
 * 1, 10, 100 and 1000 Mbps. While a test runs the arc carries a soft pulsing halo.
 */
@Composable
internal fun SpeedGauge(mbps: Double, caption: String, running: Boolean, modifier: Modifier = Modifier) {
    val fraction by animatedFraction(SpeedMath.gaugeFraction(mbps))
    val beat by pulse(1100, rest = 0f)
    val track = AdColors.Surface2
    val accent = AdColors.Blue
    val soft = AdColors.BlueSoft
    val mark = AdColors.Outline
    Box(modifier.size(232.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val inset = stroke / 2f + 10.dp.toPx()
            val box = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)
            val start = 150f
            val sweep = 240f
            drawArc(track, start, sweep, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
            if (running) drawArc(accent.copy(alpha = 0.10f + 0.14f * beat), start, sweep * fraction, false, topLeft, box, style = Stroke(stroke + 12.dp.toPx(), cap = StrokeCap.Round))
            if (fraction > 0.003f) drawArc(accent, start, sweep * fraction, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
            val radius = box.width / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            listOf(1.0, 10.0, 100.0, 1000.0).forEach { value ->
                val angle = Math.toRadians((start + sweep * SpeedMath.gaugeFraction(value)).toDouble())
                val cos = Math.cos(angle).toFloat()
                val sin = Math.sin(angle).toFloat()
                val inner = radius - stroke / 2f - 9.dp.toPx()
                val outer = radius - stroke / 2f - 3.dp.toPx()
                drawLine(mark, Offset(center.x + cos * inner, center.y + sin * inner), Offset(center.x + cos * outer, center.y + sin * outer), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
            if (fraction > 0.003f) {
                val angle = Math.toRadians((start + sweep * fraction).toDouble())
                drawCircle(soft, 5.dp.toPx(), Offset(center.x + Math.cos(angle).toFloat() * radius, center.y + Math.sin(angle).toFloat() * radius))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(SpeedMath.formatMbps(mbps), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            Text("Mbps", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
            Spacer(Modifier.height(4.dp))
            Text(caption, style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
