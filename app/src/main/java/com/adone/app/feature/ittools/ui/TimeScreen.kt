package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.ittools.domain.Cron
import com.adone.app.feature.ittools.domain.ForeignClock
import com.adone.app.feature.ittools.domain.TimeTool
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", Locale.ENGLISH)
private val RUN_TIME = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)

@Composable
fun TimeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    val systemZone = remember { safelyOrNull { ZoneId.systemDefault() } ?: ZoneId.of("UTC") }
    var zoneId by rememberSaveable { mutableStateOf(systemZone.id) }
    val zone = remember(zoneId) { TimeTool.zoneOrNull(zoneId) ?: systemZone }
    var pickingZone by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf("Convert") }
    var input by rememberSaveable { mutableStateOf("") }
    var clockName by rememberSaveable { mutableStateOf(ForeignClock.FILETIME.name) }
    var foreign by rememberSaveable { mutableStateOf("") }
    var first by rememberSaveable { mutableStateOf("") }
    var second by rememberSaveable { mutableStateOf("") }
    var base by rememberSaveable { mutableStateOf("") }
    var span by rememberSaveable { mutableStateOf("") }
    var sign by rememberSaveable { mutableStateOf("Add") }
    var cron by rememberSaveable { mutableStateOf("") }

    // The live clock: one tick a second while the screen is shown.
    val now by produceState(Instant.now()) { while (true) { delay(1000 - System.currentTimeMillis() % 1000); value = Instant.now() } }
    val beat by pulse(1000, rest = 1f)

    ItScreen("Date & timestamp", onBack, snackbar) {
        AdCard(Modifier.testTag("it_time_now"), onClick = { notify(context.itCopy(now.epochSecond.toString())) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).graphicsLayer { alpha = 0.35f + 0.65f * beat }.clip(CircleShape).background(AdColors.Good))
                Spacer(Modifier.width(8.dp))
                Text("Now", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
            }
            Text(now.epochSecond.toString(), fontFamily = Mono, fontSize = 26.sp, color = AdColors.Blue)
            Text(CLOCK.format(now.atZone(zone)) + "  " + TimeTool.offsetLabel(now, zone), style = MaterialTheme.typography.bodyMedium)
            Text("Tap to copy the Unix time", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        ItChip("Time zone: $zoneId", Icons.Filled.Public, { pickingZone = true }, Modifier.testTag("it_time_zone"))
        ChipRow(listOf("Convert", "Other clocks", "Difference", "Add / subtract", "Cron"), tab, { tab = it })

        var copyText = ""
        when (tab) {
            "Convert" -> {
                ItInput(input, { input = it }, "Timestamp or date", tag = "it_time_input", maxLength = 80, placeholder = "1704110400 or 2024-01-01 17:30")
                ItChip("Use now", Icons.Filled.Schedule, { input = now.epochSecond.toString() }, Modifier.testTag("it_time_run"))
                val parsed = remember(input, zone) { TimeTool.parse(input, zone) }
                if (input.isBlank()) ItNote("Accepts Unix seconds, milliseconds, microseconds or nanoseconds, ISO-8601, RFC 1123 / 2822 (email and HTTP dates), LDAP time, or a plain date and time in the chosen zone.")
                else if (parsed == null) ItStatus("That is not a timestamp or a date this tool can read.", Tone.BAD)
                else {
                    ItStatus("Read as: ${parsed.readAs}", Tone.INFO, tag = "it_time_readas")
                    val rows = remember(parsed.instant, zone) { TimeTool.describe(parsed.instant, zone) }
                    ItRows(rows, notify, Modifier.enterStagger(0, key = parsed.readAs), tag = "it_time_result")
                    copyText = rows.joinToString("\n") { "${it.first}: ${it.second}" }
                }
            }
            "Other clocks" -> {
                val clock = ForeignClock.entries.firstOrNull { it.name == clockName } ?: ForeignClock.FILETIME
                ChipRow(ForeignClock.entries.toList(), clock, { clockName = it.name }, label = { it.label })
                ItNote(clock.hint)
                ItInput(foreign, { foreign = it.trim() }, clock.label + " value", tag = "it_time_foreign", maxLength = 40, placeholder = TimeTool.toForeign(now, clock, zone))
                val instant = remember(foreign, clock, zone) { TimeTool.fromForeign(foreign, clock, zone) }
                if (foreign.isNotEmpty() && instant == null) ItStatus("That is not a valid ${clock.label} value.", Tone.BAD)
                if (instant != null) {
                    val rows = remember(instant, zone) { TimeTool.describe(instant, zone) }
                    ItRows(rows, notify, tag = "it_time_result")
                    copyText = rows.joinToString("\n") { "${it.first}: ${it.second}" }
                }
            }
            "Difference" -> {
                ItInput(first, { first = it }, "First moment", tag = "it_time_first", maxLength = 80, placeholder = "2024-01-01 09:00")
                ItInput(second, { second = it }, "Second moment", tag = "it_time_second", maxLength = 80, placeholder = "1704110400")
                val a = remember(first, zone) { TimeTool.parse(first, zone) }
                val b = remember(second, zone) { TimeTool.parse(second, zone) }
                if ((first.isNotBlank() && a == null) || (second.isNotBlank() && b == null)) ItStatus("One of the two could not be read as a timestamp or date.", Tone.BAD)
                if (a != null && b != null) {
                    val rows = TimeTool.difference(a.instant, b.instant)
                    ItRows(rows, notify, tag = "it_time_result")
                    copyText = rows.joinToString("\n") { "${it.first}: ${it.second}" }
                }
            }
            "Add / subtract" -> {
                ItInput(base, { base = it }, "Starting moment (empty = now)", tag = "it_time_base", maxLength = 80)
                ChipRow(listOf("Add", "Subtract"), sign, { sign = it })
                ItInput(span, { span = it }, "Duration", tag = "it_time_span", maxLength = 60, placeholder = "1d 2h 30m")
                val start = if (base.isBlank()) now else remember(base, zone) { TimeTool.parse(base, zone) }?.instant
                val d = remember(span) { TimeTool.parseDuration(span) }
                if (base.isNotBlank() && start == null) ItStatus("The starting moment could not be read.", Tone.BAD)
                if (span.isNotBlank() && d == null) ItStatus("Write the duration with w, d, h, m and s, for example 2w 3d or 90m.", Tone.BAD)
                if (start != null && d != null) {
                    val result = safelyOrNull { if (sign == "Add") start.plus(d) else start.minus(d) }
                    if (result == null) ItStatus("That is outside the range of dates.", Tone.BAD)
                    else {
                        val rows = remember(result.epochSecond, zone) { TimeTool.describe(result, zone).take(8) }
                        ItRows(rows, notify, tag = "it_time_result")
                        copyText = rows.joinToString("\n") { "${it.first}: ${it.second}" }
                    }
                }
            }
            else -> {
                ItInput(cron, { cron = it }, "Cron line (5 fields)", tag = "it_time_cron", maxLength = 200, placeholder = "*/15 9-17 * * 1-5")
                ItNote("minute  hour  day-of-month  month  weekday. Also @hourly, @daily, @weekly, @monthly, @yearly.")
                if (cron.isNotBlank()) when (val p = remember(cron) { Cron.parse(cron) }) {
                    is Cron.Parsed.Error -> ItStatus(p.message, Tone.BAD, tag = "it_time_cron_error")
                    is Cron.Parsed.Ok -> {
                        val meaning = remember(p) { Cron.explain(p.spec) }
                        ItStatus(meaning, Tone.GOOD, tag = "it_time_cron_meaning")
                        // Recomputed each minute so the list never shows a run that has already passed.
                        val runs = remember(p, zone, now.epochSecond / 60) { Cron.next(p.spec, now.atZone(zone), 5) }
                        SectionHeader("Next runs in $zoneId")
                        if (runs.isEmpty()) ItStatus("This line never runs (for example the 30th of February).", Tone.WARN)
                        else ItRows(runs.mapIndexed { i, r -> "Run ${i + 1}" to RUN_TIME.format(r) + "  (in " + TimeTool.spell(java.time.Duration.between(now, r.toInstant())) + ")" }, notify, tag = "it_time_cron_runs")
                        copyText = meaning + "\n" + runs.joinToString("\n") { RUN_TIME.format(it) }
                    }
                }
            }
        }
        val text = copyText
        ItActions(
            "time", { text }, notify,
            onPaste = { v -> when (tab) { "Convert" -> input = v.trim().take(80); "Other clocks" -> foreign = v.trim().take(40); "Difference" -> if (first.isBlank()) first = v.trim().take(80) else second = v.trim().take(80); "Add / subtract" -> base = v.trim().take(80); else -> cron = v.trim().take(200) } },
            onClear = { input = ""; foreign = ""; first = ""; second = ""; base = ""; span = ""; cron = "" },
            pasteMax = 200,
        )
    }

    if (pickingZone) ZonePicker(zoneId, { zoneId = it; pickingZone = false }, { pickingZone = false })
}

/** A searchable list: the phone knows several hundred zones, far too many for a menu. */
@Composable
private fun ZonePicker(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val all = remember { TimeTool.zoneIds() }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(query) { val q = query.trim().replace(' ', '_'); if (q.isEmpty()) all else all.filter { it.contains(q, ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.tagsAsIds(),
        containerColor = AdColors.Surface2,
        title = { Text("Time zone") },
        text = {
            Column {
                ItInput(query, { query = it }, "Search", tag = "it_time_zone_search", maxLength = 40, mono = false, paste = false, placeholder = "City or region")
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(shown, key = { it }) { id ->
                        Text(
                            id, color = if (id == current) AdColors.Blue else AdColors.Text,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(id) }.heightIn(min = 48.dp).padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
