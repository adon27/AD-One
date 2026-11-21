package com.adone.app.feature.weather.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dehaze
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.WeatherLocation
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.weather.data.WeatherError
import com.adone.app.feature.weather.data.WeatherRepository
import com.adone.app.feature.weather.domain.DayWeather
import com.adone.app.feature.weather.domain.Forecast
import com.adone.app.feature.weather.domain.HourWeather
import com.adone.app.feature.weather.domain.WeatherCodes
import com.adone.app.feature.weather.domain.WeatherIcon
import com.adone.app.feature.weather.domain.WeatherText

private fun iconFor(icon: WeatherIcon, isDay: Boolean = true): ImageVector = when (icon) {
    WeatherIcon.CLEAR -> if (isDay) Icons.Filled.WbSunny else Icons.Filled.NightsStay
    WeatherIcon.PARTLY_CLOUDY -> Icons.Filled.WbCloudy
    WeatherIcon.CLOUDY -> Icons.Filled.Cloud
    WeatherIcon.FOG -> Icons.Filled.Dehaze
    WeatherIcon.DRIZZLE, WeatherIcon.SHOWERS -> Icons.Filled.Grain
    WeatherIcon.RAIN -> Icons.Filled.WaterDrop
    WeatherIcon.SNOW -> Icons.Filled.AcUnit
    WeatherIcon.THUNDER -> Icons.Filled.FlashOn
    WeatherIcon.UNKNOWN -> Icons.Filled.HelpOutline
}

@Composable
fun WeatherScreen(onBack: () -> Unit) {
    val vm = adViewModel { WeatherViewModel(WeatherRepository(it)) }
    val state by vm.state.collectState()

    var query by rememberSaveable { mutableStateOf("") }
    var saving by rememberSaveable { mutableStateOf(false) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted || vm.hasLocationPermission()) vm.useCurrentLocation() else vm.locationDenied()
    }

    ScreenScaffold(
        title = "Weather", onBack = onBack,
        actions = {
            if (state.shown != null) {
                IconButton(onClick = { vm.refresh() }, enabled = !state.refreshing, modifier = Modifier.testTag("weather_refresh")) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh forecast")
                }
            }
        },
    ) { padding ->
        if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
        val forecast = state.forecast
        val shown = state.shown
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 32.dp),
        ) {
            item(key = "about") {
                Text(
                    "Weather is the one tool that needs the internet; everything else in AD ONE works offline. " +
                        "Forecasts come from Open-Meteo. Only the place name you search for, or coordinates rounded to about 1 km, are sent.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
            item(key = "search") {
                Column {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        TextInput(
                            query, { query = it }, "Search a place", error = state.searchError, maxLength = 80,
                            placeholder = "City, town or village", modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { vm.search(query) }, enabled = !state.searching, modifier = Modifier.padding(top = 8.dp).testTag("weather_search")) {
                            Text(if (state.searching) "…" else "Search")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                if (vm.hasLocationPermission()) vm.useCurrentLocation()
                                else locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                            },
                            enabled = !state.locating,
                        ) { Text(if (state.locating) "Finding your location…" else "Use my current location") }
                    }
                    state.locationNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn) }
                    ChipRow(listOf(false, true), state.fahrenheit, { vm.setFahrenheit(it) }, label = { WeatherText.unitLabel(it) })
                }
            }

            state.results?.let { results ->
                item(key = "results_header") { SectionHeader("Places found (${results.size})", actionLabel = "Close", onAction = { vm.closeResults() }) }
                items(results, key = { "r:${it.latitude}:${it.longitude}:${it.name}" }) { place ->
                    ListRow(title = place.name, subtitle = place.region.ifBlank { "Tap to see the forecast" }, onClick = { vm.pick(place) })
                }
            }

            if (state.locations.isNotEmpty()) {
                item(key = "saved_header") { SectionHeader("Saved places") }
                items(state.locations, key = { "s:${it.id}" }) { location ->
                    val current = shown?.savedId == location.id
                    ListRow(
                        title = location.name,
                        subtitle = listOf(location.region, if (location.isDefault) "Default" else "", if (current) "Showing" else "")
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { vm.show(location) },
                        onEdit = { renamingId = location.id }, onDelete = { deletingId = location.id },
                        extraMenu = if (location.isDefault) emptyList() else listOf("Set as default" to { vm.setDefault(location) }),
                    )
                }
            }

            if (shown == null) {
                item(key = "empty") {
                    EmptyState(Icons.Filled.WbSunny, "No place chosen", "Search for a place or use your current location to see its forecast.")
                }
            } else {
                item(key = "place_header") {
                    SectionHeader(
                        listOf(shown.name, shown.region).filter { it.isNotBlank() }.joinToString(", "),
                        actionLabel = if (shown.savedId == null) "Save place" else null,
                        onAction = if (shown.savedId == null) ({ saving = true }) else null,
                    )
                }
                if (state.refreshing) {
                    item(key = "progress") { LinearProgressIndicator(Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2) }
                }
                state.error?.let { error ->
                    item(key = "error") { ErrorCard(error, state.errorDetail, hasCached = forecast != null, onRetry = { vm.refresh() }) }
                }
                if (forecast != null) {
                    item(key = "updated") {
                        val stamp = "Last updated ${Dates.formatDateTime(forecast.fetchedAt)} (${WeatherText.age(forecast.fetchedAt, System.currentTimeMillis())})"
                        Text(
                            when (state.error) {
                                null -> stamp
                                WeatherError.OFFLINE -> "$stamp · offline"
                                else -> "$stamp · not refreshed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.error == null) AdColors.TextDim else AdColors.Warn,
                            modifier = Modifier.padding(vertical = 4.dp).testTag("weather_updated"),
                        )
                    }
                    item(key = "current") { CurrentCard(forecast, state.fahrenheit) }
                    val hours = forecast.next24Hours()
                    if (hours.isNotEmpty()) {
                        item(key = "hourly_header") { SectionHeader("Next 24 hours") }
                        item(key = "hourly") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(hours, key = { it.time }) { HourCell(it, state.fahrenheit) }
                            }
                        }
                    }
                    if (forecast.daily.isNotEmpty()) {
                        item(key = "daily_header") { SectionHeader("7-day forecast") }
                        val todayIso = forecast.current.time.take(10)
                        items(forecast.daily, key = { "d:${it.date}" }) { DayRow(it, todayIso, state.fahrenheit) }
                    }
                } else if (!state.refreshing && state.error == null) {
                    item(key = "nothing") { Text("No forecast yet.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 16.dp)) }
                }
            }
        }
    }

    if (saving) {
        state.shown?.let { place -> SaveForm(place.name, showDefault = state.locations.isNotEmpty(), onSave = { name, def -> vm.saveShown(name, def) }, onClose = { saving = false }) }
    }
    state.locations.firstOrNull { it.id == renamingId }?.let { location ->
        SaveForm(location.name, showDefault = false, heading = "Rename place", onSave = { name, _ -> vm.rename(location, name) }, onClose = { renamingId = null })
    }
    state.locations.firstOrNull { it.id == deletingId }?.let { location: WeatherLocation ->
        ConfirmDialog(
            title = "Remove saved place?", text = "\"${location.name}\" and its cached forecast will be removed.", confirmLabel = "Remove",
            onConfirm = { vm.delete(location); deletingId = null }, onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun SaveForm(initial: String, showDefault: Boolean, heading: String = "Save place", onSave: (String, Boolean) -> String?, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    var makeDefault by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = heading, onDismiss = onClose,
        onSave = {
            error = onSave(name, makeDefault)
            if (error == null) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = error, maxLength = 60)
        if (showDefault) SwitchRow("Make this my default place", makeDefault, { makeDefault = it }, description = "Shown first when you open Weather")
    }
}

@Composable
private fun ErrorCard(error: WeatherError, detail: String?, hasCached: Boolean, onRetry: () -> Unit) {
    AdCard(Modifier.padding(vertical = 4.dp)) {
        Text(
            when (error) {
                WeatherError.OFFLINE -> "Offline"
                WeatherError.TIMEOUT -> "Timed out"
                WeatherError.NOT_FOUND -> "Not found"
                WeatherError.RATE_LIMITED -> "Too many requests"
                WeatherError.SERVICE -> "Service problem"
            },
            style = MaterialTheme.typography.titleSmall, color = AdColors.Warn,
        )
        Text(detail ?: error.message, style = MaterialTheme.typography.bodyMedium)
        if (hasCached) Text("Showing the last forecast that was downloaded.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun CurrentCard(f: Forecast, fahrenheit: Boolean) {
    val kind = WeatherCodes.describe(f.current.code)
    val today = f.daily.firstOrNull()
    AdCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Icon(iconFor(kind.icon, f.current.isDay), contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(56.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    WeatherText.temp(f.current.temperatureC, fahrenheit) + WeatherText.unitLabel(fahrenheit).drop(1),
                    style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold,
                )
                Text(kind.text, style = MaterialTheme.typography.titleMedium)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(WeatherText.summary(f, fahrenheit), style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Feels like", WeatherText.temp(f.current.feelsLikeC, fahrenheit), Modifier.weight(1f))
        StatTile("Humidity", WeatherText.percent(f.current.humidityPercent), Modifier.weight(1f))
        StatTile("Wind", WeatherText.wind(f.current.windKmh), Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Rain now", WeatherText.precipitation(f.current.precipitationMm), Modifier.weight(1f))
        StatTile("UV index", WeatherText.uvLabel(today?.uvMax), Modifier.weight(1f), sub = "Today's peak")
        StatTile("Sun", today?.sunrise?.ifBlank { "–" } ?: "–", Modifier.weight(1f), sub = "Sets ${today?.sunset?.ifBlank { "–" } ?: "–"}")
    }
}

@Composable
private fun HourCell(h: HourWeather, fahrenheit: Boolean) {
    val kind = WeatherCodes.describe(h.code)
    val label = WeatherText.hourLabel(h.time)
    val temp = WeatherText.temp(h.temperatureC, fahrenheit)
    AdCard(Modifier.width(84.dp).semantics { contentDescription = "$label: $temp, ${kind.text}, rain chance ${WeatherText.percent(h.rainChance)}" }) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Icon(iconFor(kind.icon), contentDescription = null, tint = AdColors.BlueSoft, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text(temp, style = MaterialTheme.typography.titleMedium)
            Text(WeatherText.percent(h.rainChance), style = MaterialTheme.typography.labelSmall, color = AdColors.BlueSoft, maxLines = 1)
        }
    }
}

@Composable
private fun DayRow(d: DayWeather, todayIso: String, fahrenheit: Boolean) {
    val kind = WeatherCodes.describe(d.code)
    ListRow(
        title = "${WeatherText.dayLabel(d.date, todayIso)} · ${kind.text}",
        subtitle = "Rain ${WeatherText.percent(d.rainChance)} · Sunrise ${d.sunrise.ifBlank { "–" }} · Sunset ${d.sunset.ifBlank { "–" }} · UV ${WeatherText.uvLabel(d.uvMax)}",
        leading = { Icon(iconFor(kind.icon), contentDescription = null, tint = AdColors.Blue) },
        trailing = {
            Text(
                "${WeatherText.temp(d.maxC, fahrenheit)} / ${WeatherText.temp(d.minC, fahrenheit)}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { contentDescription = "High ${WeatherText.temp(d.maxC, fahrenheit)}, low ${WeatherText.temp(d.minC, fahrenheit)}" },
            )
        },
    )
}
