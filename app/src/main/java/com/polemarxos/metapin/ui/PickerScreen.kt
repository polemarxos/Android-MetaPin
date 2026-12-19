package com.polemarxos.metapin.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.Coords
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.data.MapStyle
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.geo.Geo
import com.polemarxos.metapin.media.MediaItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Location on a map: move the map under the pin, long-press, search or paste. */
@Composable
fun PickerScreen(
    m: AppModel,
    targets: List<MediaItem>,
    start: GeoPoint?,
    actions: Actions,
    myLocation: (suspend () -> GeoPoint?)? = null,
    presetAddress: String? = null,
) {
    val c = LocalContext.current
    val settings by Prefs.flow.collectAsState()
    val scope = rememberCoroutineScope()
    val handle = remember { MapHandle() }
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    val initial = start ?: settings.copied
    var center by remember { mutableStateOf(initial ?: GeoPoint(38.0, 23.7)) }
    var style by remember { mutableStateOf(settings.mapStyle) }
    var styleMenu by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(presetAddress) }
    var altText by remember { mutableStateOf(start?.alt?.let { String.format(Locale.US, "%.1f", it) } ?: "") }
    var direction by remember { mutableStateOf(start?.direction) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Geo.Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var coordText by remember { mutableStateOf(Coords.format(center)) }
    var editingCoords by remember { mutableStateOf(false) }
    var altBusy by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf<Job?>(null) }
    var showDir by remember { mutableStateOf(start?.direction != null) }

    // Address of the place under the pin, after the map stops moving.
    LaunchedEffect(center) {
        if (!editingCoords) coordText = Coords.format(center)
        if (presetAddress != null) return@LaunchedEffect
        delay(700)
        address = Geo.address(c, center)
    }

    fun jump(p: GeoPoint, zoom: Double? = null) {
        center = GeoPoint(p.lat, p.lon)
        handle.moveTo(p, zoom ?: maxOf(handle.zoom, 16.0))
        p.alt?.let { altText = String.format(Locale.US, "%.1f", it) }
    }

    fun applyText(t: String) {
        when (val r = Coords.parse(t)) {
            is Coords.Result.Ok -> { jump(r.point); editingCoords = false; focus.clearFocus() }
            is Coords.Result.Resolve -> scope.launch {
                val p = Geo.resolve(r.url)
                if (p != null) { jump(p); editingCoords = false; focus.clearFocus() } else actions.toast(c.getString(R.string.link_failed))
            }
            Coords.Result.Fail -> actions.toast(c.getString(R.string.not_a_place))
        }
    }

    Box(Modifier.fillMaxSize()) {
        OsmMap(
            Modifier.fillMaxSize(), style, initial, if (initial != null) 17.0 else 6.0, handle,
            onMove = { p, _ -> center = p },
            onLongPress = { p -> jump(p) },
        )
        // The pin: its tip is the point. The arrow under it shows the direction the camera faced.
        val pc = pinColor()
        if (showDir && direction != null) {
            Icon(Icons.Default.Navigation, null, Modifier.align(Alignment.Center).size(56.dp).rotate(direction!!.toFloat()),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        }
        Box(Modifier.align(Alignment.Center).size(6.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)))
        Icon(Icons.Default.Place, stringResource(R.string.location), Modifier.align(Alignment.Center).offset(y = (-22).dp).size(48.dp), tint = pc)

        // Top: back + search
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp)) {
            Surface(shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { m.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    TextField(
                        query, { query = it }, Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.search_place), maxLines = 1) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val q = query.trim()
                            if (q.isEmpty()) return@KeyboardActions
                            // Coordinates or links typed in the search box work too.
                            val r = Coords.parse(q)
                            if (r !is Coords.Result.Fail) { applyText(q); query = ""; return@KeyboardActions }
                            lookup?.cancel()
                            lookup = scope.launch {
                                searching = true
                                results = runCatching { Geo.search(q, center) }.getOrElse { actions.toast(c.getString(R.string.search_failed)); emptyList() }
                                if (results.isEmpty()) actions.toast(c.getString(R.string.no_results))
                                searching = false
                            }
                        }),
                        trailingIcon = {
                            if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else if (query.isNotEmpty()) IconButton(onClick = { query = ""; results = emptyList() }) { Icon(Icons.Default.Clear, null) }
                            else Icon(Icons.Default.Search, null)
                        },
                    )
                }
            }
            AnimatedVisibility(results.isNotEmpty()) {
                Card(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(max = 300.dp), shape = RoundedCornerShape(18.dp),
                    elevation = CardDefaults.cardElevation(6.dp)) {
                    LazyColumn {
                        items(results) { r ->
                            Column(Modifier.fillMaxWidth().clickable { jump(r.point, 16.0); results = emptyList(); query = ""; focus.clearFocus() }
                                .padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(r.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (r.detail.isNotBlank()) Text(r.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }

        // Right: map style and my location
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                SmallFloatingActionButton(onClick = { styleMenu = true }) { Icon(Icons.Default.Layers, stringResource(R.string.map_style)) }
                DropdownMenu(styleMenu, { styleMenu = false }) {
                    for (st in MapStyle.entries) DropdownMenuItem({ Text(styleName(st)) }, { style = st; styleMenu = false })
                }
            }
            if (myLocation != null) SmallFloatingActionButton(onClick = {
                actions.requestLocation {
                    scope.launch { myLocation()?.let { jump(it, 17.0) } ?: actions.toast(c.getString(R.string.no_fix)) }
                }
            }) { Icon(Icons.Default.MyLocation, stringResource(R.string.my_location)) }
        }

        // Bottom sheet
        Card(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(10.dp).shadow(10.dp, RoundedCornerShape(26.dp)),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        coordText, { coordText = it; editingCoords = true }, Modifier.weight(1f),
                        label = { Text(stringResource(R.string.coordinates)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { applyText(coordText) }),
                    )
                    IconButton(onClick = {
                        val t = clipboard.getText()?.text
                        if (t.isNullOrBlank()) actions.toast(c.getString(R.string.clipboard_empty)) else applyText(t)
                    }) { Icon(Icons.Default.ContentPaste, stringResource(R.string.paste)) }
                }
                Text(address ?: " ", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        altText, { v -> altText = v.filter { it.isDigit() || it == '.' || it == '-' || it == ',' } }, Modifier.weight(1f),
                        label = { Text(stringResource(R.string.altitude_m), maxLines = 1) }, singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Height, null) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    TextButton(onClick = {
                        scope.launch {
                            altBusy = true
                            Geo.elevation(center)?.let { altText = String.format(Locale.US, "%.1f", it) } ?: actions.toast(c.getString(R.string.no_altitude))
                            altBusy = false
                        }
                    }) { if (altBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.auto)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showDir, { showDir = !showDir; if (showDir && direction == null) direction = 0.0 }, { Text(stringResource(R.string.direction), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Explore, null, Modifier.size(18.dp)) })
                    if (showDir) {
                        val d = direction ?: 0.0
                        Text("${d.roundToInt()}° ${compass(d)}", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (showDir) Slider((direction ?: 0.0).toFloat(), { direction = it.toDouble() }, Modifier.fillMaxWidth(), valueRange = 0f..359f)
                Button(
                    onClick = {
                        val alt = altText.replace(',', '.').toDoubleOrNull()
                        val p = GeoPoint(center.lat, center.lon, alt, if (showDir) direction else null)
                        m.pop()
                        actions.edit(targets, MetaEdit(gps = GpsChange.Set(p)))
                    },
                    Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (targets.size == 1) stringResource(R.string.save_location) else pluralStringResource(R.plurals.save_location_n, targets.size, targets.size),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun styleName(s: MapStyle) = stringResource(when (s) {
    MapStyle.STREET -> R.string.style_street; MapStyle.SATELLITE -> R.string.style_satellite; MapStyle.TOPO -> R.string.style_topo
})
