package com.adone.app.feature.places.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.SavedPlace
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.places.data.PlacesRepository
import com.adone.app.feature.places.domain.Geo
import com.adone.app.feature.places.domain.MapUris
import com.adone.app.feature.places.domain.PlaceKind
import com.adone.app.feature.places.domain.PlaceLinkParser
import kotlinx.coroutines.launch

/** Starts an external activity. Returns false when no installed app can handle it. */
private fun launch(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

private fun view(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

private const val NO_MAPS = "No maps app on this phone can open this. Install a maps app and try again."

@Composable
fun PlacesScreen(onBack: () -> Unit) {
    val vm = adViewModel { PlacesViewModel(PlacesRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun say(text: String) { scope.launch { snackbar.showSnackbar(text) } }

    var query by rememberSaveable { mutableStateOf("") }
    var pasted by rememberSaveable { mutableStateOf("") }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var prefillName by rememberSaveable { mutableStateOf("") }
    var prefillLat by rememberSaveable { mutableStateOf("") }
    var prefillLng by rememberSaveable { mutableStateOf("") }
    var prefillNote by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    fun openCreate(name: String = "", lat: String = "", lng: String = "", note: String = "") {
        prefillName = name; prefillLat = lat; prefillLng = lng; prefillNote = note
        showCreate = true
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it } || vm.hasLocationPermission()) vm.locate() else vm.locationDenied()
    }

    // A GPS fix opens the form pre-filled; the user names the place and decides whether to save it.
    LaunchedEffect(state.found) {
        state.found?.let { spot ->
            val detail = listOfNotNull(
                if (spot.approximate) "Approximate location (precise location was not allowed)" else null,
                spot.accuracyMeters?.let { "Accuracy about $it m" },
            ).joinToString(". ")
            openCreate(lat = Geo.number(spot.latitude), lng = Geo.number(spot.longitude), note = detail)
            vm.foundHandled()
        }
    }

    fun search(text: String) {
        val q = text.trim()
        if (q.isEmpty()) { say("Type an address or place name first"); return }
        vm.rememberSearch(q)
        if (!launch(context, view(MapUris.geoSearch(q)))) say(NO_MAPS)
    }

    fun navigate(p: SavedPlace) {
        val nav = MapUris.navigation(p.latitude, p.longitude, p.address)
        val geo = MapUris.geo(p.latitude, p.longitude, p.address, p.name)
        // Google Maps understands google.navigation: and starts turn-by-turn directly; any other maps app gets the place.
        if (nav != null && launch(context, view(nav).setPackage(MapUris.GOOGLE_MAPS_PACKAGE))) return
        if (geo == null || !launch(context, view(geo))) say(NO_MAPS)
    }

    fun openInMaps(p: SavedPlace) {
        val geo = MapUris.geo(p.latitude, p.longitude, p.address, p.name)
        if (geo == null || !launch(context, view(geo))) say(NO_MAPS)
    }

    fun share(p: SavedPlace) {
        val text = MapUris.shareText(p.name, p.latitude, p.longitude, p.address) ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (!launch(context, Intent.createChooser(send, "Share location"))) say("No app can share this.")
    }

    fun copyCoordinates(p: SavedPlace) {
        val lat = p.latitude ?: return
        val lng = p.longitude ?: return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) { say("Copying is not available on this device."); return }
        clipboard.setPrimaryClip(ClipData.newPlainText("Coordinates", Geo.pair(lat, lng)))
        say("Coordinates copied")
    }

    ScreenScaffold(
        title = "Places & Navigation", onBack = onBack, snackbar = snackbar,
        fab = { AddFab("New place") { openCreate() } },
    ) { padding ->
        if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 96.dp),
        ) {
            item(key = "about") {
                Text(
                    "AD ONE does not contain maps or routing. It keeps your places on this phone and hands them to the maps app you already have.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
            item(key = "search") {
                SearchCard(query, { query = it }, state.recent, onSearch = { search(it) }, onRecent = { query = it; search(it) }, onClear = { vm.clearRecent() })
            }
            item(key = "paste") {
                PasteCard(pasted, { pasted = it }) { lat, lng, label ->
                    openCreate(name = label ?: "", lat = Geo.number(lat), lng = Geo.number(lng))
                    pasted = ""
                }
            }
            item(key = "here") {
                Column(Modifier.padding(top = 8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (vm.hasLocationPermission()) vm.locate()
                            else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        },
                        enabled = !state.locating, modifier = Modifier.fillMaxWidth().testTag("places_here"),
                    ) { Text(if (state.locating) "Finding your location…" else "Save my current location") }
                    state.locationNote?.let { note ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(note, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.noteShown() }) { Text("OK") }
                        }
                    }
                }
            }
            item(key = "saved_header") { SectionHeader("Saved places (${state.rows.size})") }
            if (state.rows.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.Filled.Place, "No saved places yet", "Add home, work or anywhere you go often, then navigate there with one tap.") }
            }
            items(state.rows, key = { it.place.id }) { row ->
                PlaceCard(
                    row, onNavigate = { navigate(row.place) }, onOpen = { openInMaps(row.place) }, onShare = { share(row.place) },
                    onCopy = { copyCoordinates(row.place) }, onEdit = { editingId = row.place.id }, onDelete = { deletingId = row.place.id },
                )
            }
        }
    }

    if (showCreate) PlaceForm(null, prefillName, prefillLat, prefillLng, prefillNote, vm, onClose = { showCreate = false })
    state.rows.firstOrNull { it.place.id == editingId }?.let { row -> PlaceForm(row.place, "", "", "", "", vm, onClose = { editingId = null }) }
    state.rows.firstOrNull { it.place.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete place?", text = "\"${row.place.name}\" will be deleted.",
            onConfirm = { vm.delete(row.place.id); deletingId = null }, onDismiss = { deletingId = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchCard(
    query: String, onQuery: (String) -> Unit, recent: List<String>,
    onSearch: (String) -> Unit, onRecent: (String) -> Unit, onClear: () -> Unit,
) {
    AdCard(Modifier.padding(top = 8.dp)) {
        Text("Find any place", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.Top) {
            TextInput(query, onQuery, "Address or place name", maxLength = 200, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button(onClick = { onSearch(query) }, modifier = Modifier.padding(top = 8.dp).testTag("places_search")) { Text("Open") }
        }
        Text("Opens the search in your maps app.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Recent (this session only)", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Clear") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.forEach { r -> AssistChip(onClick = { onRecent(r) }, label = { Text(r, maxLines = 1) }) }
            }
        }
    }
}

@Composable
private fun PasteCard(text: String, onText: (String) -> Unit, onSave: (Double, Double, String?) -> Unit) {
    val found = remember(text) { PlaceLinkParser.parse(text) }
    AdCard(Modifier.padding(top = 8.dp)) {
        Text("Paste a maps link or coordinates", style = MaterialTheme.typography.titleSmall)
        TextInput(text, onText, "Link or \"lat, lng\"", maxLength = 2000, keyboardType = KeyboardType.Uri, placeholder = "12.9716, 77.5946")
        when {
            text.isBlank() -> Text("Works with geo: links, map links that contain coordinates, and plain \"latitude, longitude\".", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            found != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Found ${Geo.format(found.latitude, found.longitude)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Button(onClick = { onSave(found.latitude, found.longitude, PlaceLinkParser.label(text)) }, modifier = Modifier.testTag("places_paste_save")) { Text("Save as place") }
            }
            else -> Text(
                "No valid coordinates found in this text. Short links (such as maps.app.goo.gl) do not contain coordinates; open the link, then copy the full address or the coordinates.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
            )
        }
    }
}

private fun kindIcon(kind: String) = when (kind) {
    PlaceKind.HOME -> Icons.Filled.Home
    PlaceKind.WORK -> Icons.Filled.Work
    PlaceKind.FAVOURITE -> Icons.Filled.Star
    else -> Icons.Filled.Place
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceCard(
    row: PlaceRow, onNavigate: () -> Unit, onOpen: () -> Unit, onShare: () -> Unit,
    onCopy: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
) {
    val p = row.place
    val lat = p.latitude
    val lng = p.longitude
    var menu by remember { mutableStateOf(false) }
    AdCard(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(kindIcon(p.kind), contentDescription = null, tint = AdColors.Blue, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium)
                Text(listOfNotNull(p.kind, row.distance).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft)
                if (p.address.isNotBlank()) Text(p.address, style = MaterialTheme.typography.bodyMedium)
                if (lat != null && lng != null) Text(Geo.format(lat, lng), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                if (p.note.isNotBlank()) Text(p.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for ${p.name}" }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    if (lat != null && lng != null) DropdownMenuItem(text = { Text("Copy coordinates") }, onClick = { menu = false; onCopy() })
                    DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onNavigate, modifier = Modifier.testTag("place_navigate_${p.name}")) { Text("Navigate") }
            OutlinedButton(onClick = onOpen) { Text("Open in maps") }
            TextButton(onClick = onShare) { Text("Share location") }
        }
    }
}

@Composable
private fun PlaceForm(
    existing: SavedPlace?, prefillName: String, prefillLat: String, prefillLng: String, prefillNote: String,
    vm: PlacesViewModel, onClose: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: prefillName) }
    var address by rememberSaveable { mutableStateOf(existing?.address ?: "") }
    var latitude by rememberSaveable { mutableStateOf(existing?.latitude?.let { Geo.number(it) } ?: prefillLat) }
    var longitude by rememberSaveable { mutableStateOf(existing?.longitude?.let { Geo.number(it) } ?: prefillLng) }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: PlaceKind.FAVOURITE) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: prefillNote) }
    var errors by remember { mutableStateOf(PlaceFormErrors()) }

    FormDialog(
        title = if (existing == null) "New place" else "Edit place", onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, name, address, latitude, longitude, kind, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, maxLength = 80)
        DropdownInput("Kind", (PlaceKind.all + listOfNotNull(existing?.kind)).distinct(), kind, { kind = it })
        TextInput(address, { address = it }, "Address", error = errors.address, singleLine = false, maxLength = 300)
        TextInput(latitude, { latitude = it }, "Latitude (optional)", error = errors.latitude, keyboardType = KeyboardType.Ascii, maxLength = 20, placeholder = "12.9716")
        TextInput(longitude, { longitude = it }, "Longitude (optional)", error = errors.longitude, keyboardType = KeyboardType.Ascii, maxLength = 20, placeholder = "77.5946")
        Text("With coordinates, navigation goes to the exact spot. Without them, your maps app searches for the address.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, maxLength = 1000)
    }
}
