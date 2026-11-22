package com.adone.app.feature.webadmin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse
import com.adone.app.feature.webadmin.domain.Check
import com.adone.app.feature.webadmin.domain.Kv
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.Mono
import com.adone.app.feature.webadmin.domain.Note
import com.adone.app.feature.webadmin.domain.Report
import com.adone.app.feature.webadmin.domain.ReportRow
import com.adone.app.feature.webadmin.domain.SiteStatus

internal fun levelColor(level: Level?): Color = when (level) {
    Level.PASS -> AdColors.Good
    Level.WARN -> AdColors.Warn
    Level.FAIL -> AdColors.Bad
    Level.INFO -> AdColors.BlueSoft
    null -> AdColors.TextDim
}

internal fun levelWord(level: Level): String = when (level) { Level.PASS -> "Passed"; Level.WARN -> "Warning"; Level.FAIL -> "Failed"; Level.INFO -> "Information" }

/** Icon with a different shape per level and a spoken label, so the result never depends on colour alone. */
@Composable
internal fun LevelIcon(level: Level, modifier: Modifier = Modifier) {
    val icon = when (level) { Level.PASS -> Icons.Filled.CheckCircle; Level.WARN -> Icons.Filled.Warning; Level.FAIL -> Icons.Filled.Error; Level.INFO -> Icons.Filled.Info }
    Icon(icon, contentDescription = levelWord(level), tint = levelColor(level), modifier = modifier.size(20.dp))
}

internal fun statusColor(status: SiteStatus): Color = when (status) {
    SiteStatus.UP -> AdColors.Good
    SiteStatus.SLOW -> AdColors.Warn
    SiteStatus.DOWN -> AdColors.Bad
    SiteStatus.UNKNOWN -> AdColors.Outline
}

internal fun statusWord(status: SiteStatus): String = when (status) { SiteStatus.UP -> "Up"; SiteStatus.SLOW -> "Slow"; SiteStatus.DOWN -> "Down"; SiteStatus.UNKNOWN -> "Not checked yet" }

/** Status dot. A site with a problem gets a slow pulse around the dot (still when animations are switched off). */
@Composable
internal fun StatusDot(status: SiteStatus, modifier: Modifier = Modifier, dot: Dp = 12.dp) {
    val color = statusColor(status)
    val problem = status == SiteStatus.DOWN || status == SiteStatus.SLOW
    val beat = if (problem) pulse(periodMs = 1100, rest = 0f).value else 0f
    val word = statusWord(status)
    Canvas(modifier.size(dot * 2).semantics { contentDescription = word }) {
        val r = dot.toPx() / 2f
        if (problem) drawCircle(color.copy(alpha = 0.40f * (1f - beat)), radius = r + r * beat, center = center)
        drawCircle(color, radius = r, center = center)
    }
}

/** Response times as a line, oldest on the left. [limit] draws the site's "slow" threshold as a dashed line. */
@Composable
internal fun Sparkline(values: List<Long>, modifier: Modifier = Modifier, limit: Long? = null, height: Dp = 36.dp) {
    val line = AdColors.Blue; val threshold = AdColors.Warn; val track = AdColors.Surface2
    val description = if (values.isEmpty()) "No response times yet" else "Response times of the last ${values.size} checks, latest ${values.last()} milliseconds, slowest ${values.max()} milliseconds"
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val pad = 3.dp.toPx()
        if (values.size < 2) {
            drawLine(track, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            return@Canvas
        }
        val top = maxOf(values.max(), limit ?: 0L, 1L).toFloat()
        fun y(v: Long) = size.height - pad - (v / top) * (size.height - 2 * pad)
        val stepX = size.width / (values.size - 1)
        if (limit != null) drawLine(threshold, Offset(0f, y(limit)), Offset(size.width, y(limit)), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        val path = Path()
        values.forEachIndexed { i, v -> if (i == 0) path.moveTo(0f, y(v)) else path.lineTo(i * stepX, y(v)) }
        drawPath(path, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(line, radius = 3.dp.toPx(), center = Offset(size.width, y(values.last())))
    }
}

/** The big letter or number of a report inside a ring that sweeps to its value. */
@Composable
internal fun BadgeRing(text: String, fraction: Float, level: Level?, modifier: Modifier = Modifier) {
    ProgressRings(listOf(RingArc(fraction.coerceIn(0f, 1f), levelColor(level ?: Level.INFO))), modifier, diameter = 84.dp, stroke = 8.dp) {
        Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = AdColors.Text)
    }
}

@Composable
private fun ReportRowView(row: ReportRow) {
    when (row) {
        is Kv -> Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
            val level = row.level
            if (level != null) { LevelIcon(level); Spacer(Modifier.width(10.dp)) }
            Column(Modifier.weight(1f)) {
                Text(row.label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                Text(row.value, style = MaterialTheme.typography.bodyMedium, color = AdColors.Text)
            }
        }
        is Check -> Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
            val f = row.finding
            LevelIcon(f.level)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(f.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = AdColors.Text)
                val severity = f.severity
                if (severity != null) Text("Severity: ${severity.label}", style = MaterialTheme.typography.labelMedium, color = levelColor(f.level))
                if (f.detail.isNotEmpty()) Text(f.detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                if (f.fix.isNotEmpty()) Text("Fix: ${f.fix}", style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft, modifier = Modifier.padding(top = 2.dp))
            }
        }
        is Note -> Text(
            row.text, style = MaterialTheme.typography.bodySmall, color = if (row.level == null || row.level == Level.INFO) AdColors.TextDim else levelColor(row.level),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
        )
        is Mono -> Text(
            row.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = if (row.level == null) AdColors.TextDim else levelColor(row.level),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        )
    }
}

/** Adds a report to a LazyColumn: headline card (with ring when the report has a badge), then each section. */
internal fun LazyListScope.reportItems(report: Report) {
    item(key = "report_head") {
        AdCard(Modifier.enterStagger(0)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (report.badge.isNotEmpty() && report.badgeFraction >= 0f) {
                    BadgeRing(report.badge, report.badgeFraction, report.headlineLevel)
                    Spacer(Modifier.width(16.dp))
                } else {
                    val level = report.headlineLevel
                    if (level != null) { LevelIcon(level, Modifier.size(28.dp)); Spacer(Modifier.width(12.dp)) }
                }
                Text(report.headline, style = MaterialTheme.typography.titleMedium, color = AdColors.Text, modifier = Modifier.weight(1f))
            }
        }
    }
    report.sections.forEachIndexed { si, section ->
        if (section.rows.isEmpty()) return@forEachIndexed
        item(key = "report_s$si") { SectionHeader(section.title) }
        items(section.rows.size, key = { "report_r${si}_$it" }) { i ->
            // Rows of a section read as one card: rounded at both ends, a hairline between rows.
            val last = i == section.rows.size - 1
            val shape = RoundedCornerShape(
                topStart = if (i == 0) 16.dp else 0.dp, topEnd = if (i == 0) 16.dp else 0.dp,
                bottomStart = if (last) 16.dp else 0.dp, bottomEnd = if (last) 16.dp else 0.dp,
            )
            Column(Modifier.fillMaxWidth().clip(shape).background(AdColors.Surface1)) {
                ReportRowView(section.rows[i])
                if (!last && section.rows[i] !is Mono) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(AdColors.Hairline))
            }
        }
    }
}
