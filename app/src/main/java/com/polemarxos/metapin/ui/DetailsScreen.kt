package com.polemarxos.metapin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.Coords
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.core.Summary
import com.polemarxos.metapin.core.TextField
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.geo.Geo
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.views.overlay.Marker
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(m: AppModel, item: MediaItem, actions: Actions, preset: Summary? = null, presetAddress: String? = null) {
    val c = LocalContext.current
    var summary by remember(item.key) { mutableStateOf(preset) }
    var error by remember(item.key) { mutableStateOf<String?>(null) }
    var address by remember(item.key) { mutableStateOf(presetAddress) }
    var menu by remember { mutableStateOf(false) }
    val settings by Prefs.flow.collectAsState()

    LaunchedEffect(item.key, m.revision) {
        if (preset != null) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) {
            runCatching { MediaRepo.openRead(c, item).use { MetaReader.summary(it, item.name) } }
        }
        summary = r.getOrNull()
        error = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
    }
    val gps = summary?.gps
    LaunchedEffect(gps) {
        if (preset != null) return@LaunchedEffect
        address = null
        if (gps != null) address = Geo.address(c, gps)
    }
    val writable = summary?.format?.writable == true
    val list = listOf(item)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = { m.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                IconButton(onClick = { m.dialog = Dialog.ShareClean(list) }, enabled = writable) {
                    Icon(Icons.Default.Share, stringResource(R.string.act_share_clean))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.all_tags)) }, { menu = false; m.push(Screen.Tags(item)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) })
                        if (writable) {
                            DropdownMenuItem({ Text(stringResource(R.string.act_gpx)) }, { menu = false; m.push(Screen.Gpx(list)) },
                                leadingIcon = { Icon(Icons.Default.Route, null) })
                            DropdownMenuItem({ Text(stringResource(R.string.act_strip)) }, { menu = false; m.dialog = Dialog.Strip(list) },
                                leadingIcon = { Icon(Icons.Default.DeleteSweep, null) })
                        }
                    }
                }
            },
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Thumb(item, Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(20.dp)), px = 1024, crop = false)
            val s = summary
            if (s == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    if (error != null) Text(stringResource(R.string.cant_read, error!!), color = MaterialTheme.colorScheme.error)
                    else CircularProgressIndicator()
                }
                return@Column
            }
            FileLine(c, item, s)
            if (!s.format.writable) {
                Banner(stringResource(R.string.read_only_format, s.format.label), null) {}
            }

            // Location
            SectionCard(stringResource(R.string.location), Icons.Default.Place, tint = pinColor()) {
                if (gps != null) {
                    MiniMap(gps, settings.mapStyle) { actions.openMap(gps) }
                    Text(Coords.format(gps), style = MaterialTheme.typography.titleMedium)
                    Text(Coords.formatDms(gps), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    address?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    InfoRow(stringResource(R.string.altitude), gps.alt?.let { String.format(Locale.getDefault(), "%.1f m", it) })
                    InfoRow(stringResource(R.string.direction), gps.direction?.let { String.format(Locale.getDefault(), "%.0f° %s", it, compass(it)) })
                } else {
                    Text(stringResource(R.string.no_location), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (s.format.writable) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = { m.push(Screen.Picker(list, gps)) }) {
                        Icon(Icons.Default.EditLocationAlt, null, Modifier.size(18.dp))
                        Text(stringResource(if (gps != null) R.string.edit_on_map else R.string.add_on_map), Modifier.padding(start = 6.dp))
                    }
                    if (gps != null) AssistChip({ actions.copyLocation(gps) }, { Text(stringResource(R.string.copy)) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp)) })
                    AssistChip({ actions.pasteLocation(list) }, { Text(stringResource(R.string.paste)) },
                        leadingIcon = { Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp)) })
                    AssistChip({ m.push(Screen.PickSource(list)) }, { Text(stringResource(R.string.from_photo)) },
                        leadingIcon = { Icon(Icons.Default.PhotoLibrary, null, Modifier.size(18.dp)) })
                    if (gps != null) AssistChip({ m.dialog = Dialog.RemoveGps(list) }, { Text(stringResource(R.string.remove)) },
                        leadingIcon = { Icon(Icons.Default.LocationOff, null, Modifier.size(18.dp)) })
                }
            }

            // Date
            SectionCard(stringResource(R.string.date_taken), Icons.Default.Event, action = {
                if (s.format.writable) TextButton(onClick = { m.dialog = Dialog.Date(list) }) { Text(stringResource(R.string.edit)) }
            }) {
                if (s.taken != null) {
                    Text(dateText(s.taken!!, loc()), style = MaterialTheme.typography.titleMedium)
                    s.offset?.let { Text(stringResource(R.string.time_zone_x, "UTC" + if (it.totalSeconds == 0) "" else it.id),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else Text(stringResource(R.string.no_date), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // Text fields (images)
            if (s.format.kind == com.polemarxos.metapin.core.Kind.IMAGE) {
                SectionCard(stringResource(R.string.info), Icons.Default.Person, action = {
                    if (s.format.supportsText) TextButton(onClick = { m.dialog = Dialog.Text(list) }) { Text(stringResource(R.string.edit)) }
                }) {
                    if (s.text.isEmpty()) Text(stringResource(R.string.no_info), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    InfoRow(stringResource(R.string.f_author), s.text[TextField.AUTHOR])
                    InfoRow(stringResource(R.string.f_copyright), s.text[TextField.COPYRIGHT])
                    InfoRow(stringResource(R.string.f_description), s.text[TextField.DESCRIPTION])
                    InfoRow(stringResource(R.string.f_make), s.text[TextField.MAKE])
                    InfoRow(stringResource(R.string.f_model), s.text[TextField.MODEL])
                }
            }

            // Camera
            if (listOf(s.lens, s.iso, s.exposure, s.fNumber, s.focal, s.software).any { it != null }) {
                SectionCard(stringResource(R.string.camera), Icons.Default.CameraAlt, tint = MaterialTheme.colorScheme.secondary) {
                    InfoRow(stringResource(R.string.lens), s.lens)
                    InfoRow(stringResource(R.string.aperture), s.fNumber)
                    InfoRow(stringResource(R.string.exposure), s.exposure)
                    InfoRow("ISO", s.iso)
                    InfoRow(stringResource(R.string.focal_length), s.focal)
                    InfoRow(stringResource(R.string.software), s.software)
                }
            }
            TextButton(onClick = { m.push(Screen.Tags(item)) }, Modifier.align(Alignment.CenterHorizontally)) {
                Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(18.dp))
                Text(stringResource(R.string.all_tags), Modifier.padding(start = 6.dp))
            }
            Box(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FileLine(c: android.content.Context, item: MediaItem, s: Summary) {
    val parts = listOfNotNull(
        s.format.label,
        item.size.takeIf { it > 0 }?.let { size(c, it) },
        if (s.width != null && s.height != null) "${s.width} × ${s.height}" else null,
        s.durationMs?.let { duration(it) },
    )
    Text(parts.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun MiniMap(p: GeoPoint, style: com.polemarxos.metapin.data.MapStyle, onClick: () -> Unit) {
    val c = LocalContext.current
    val holder = remember { arrayOfNulls<Marker>(1) }
    Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(14.dp))) {
        OsmMap(Modifier.fillMaxSize(), style, p, 15.0, interactive = false, onTap = { onClick() }, update = { v ->
            val mk = holder[0] ?: Marker(v).also {
                it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); it.icon = MapIcons.pin(c); it.setInfoWindow(null)
                v.overlays.add(it); holder[0] = it
            }
            mk.position = p.o()
            v.controller.setCenter(p.o())
        })
        IconButton(onClick = onClick, Modifier.align(Alignment.TopEnd)) {
            Icon(Icons.Default.Map, stringResource(R.string.open_in_maps), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

fun compass(deg: Double): String {
    val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    return dirs[(((deg % 360) + 360) % 360 / 45 + 0.5).toInt() % 8]
}
