package com.polemarxos.metapin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HighlightOff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.Coords
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.Gpx
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** One photo against the track. */
data class GpxMatch(val item: MediaItem, val taken: LocalDateTime?, val point: GeoPoint?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GpxScreen(m: AppModel, targets: List<MediaItem>, actions: Actions, preset: List<GpxMatch>? = null) {
    val c = LocalContext.current
    val settings by Prefs.flow.collectAsState()
    val track = m.track
    var zone by remember { mutableStateOf(ZoneId.systemDefault().rules.getOffset(Instant.now())) }
    var zoneMenu by remember { mutableStateOf(false) }
    var clockMin by remember { mutableStateOf(0) }
    var gap by remember { mutableStateOf(settings.gpxGapMin) }
    var times by remember(targets, track) { mutableStateOf<List<Pair<MediaItem, Pair<LocalDateTime?, ZoneOffset?>>>?>(null) }

    // Which photos: the ones given, or (opened from a GPX file) the gallery photos taken during the track.
    val photos = remember(targets, track, m.items) {
        if (targets.isNotEmpty() || track == null) targets else {
            val s = track.start?.toEpochMilli() ?: 0; val e = track.end?.toEpochMilli() ?: 0
            m.items.filter { !it.isVideo && it.taken != null && it.taken in (s - 86_400_000)..(e + 86_400_000) }
        }
    }
    LaunchedEffect(photos) {
        if (preset != null) return@LaunchedEffect
        times = withContext(Dispatchers.IO) {
            photos.map { p ->
                p to runCatching { MediaRepo.openRead(c, p).use { MetaReader.summary(it, p.name) }.let { it.taken to it.offset } }.getOrDefault(null to null)
            }
        }
    }
    val matches: List<GpxMatch>? = preset ?: times?.let { list ->
        list.map { (item, t) ->
            val (taken, off) = t
            val pt = if (taken == null || track == null) null else {
                val inst = taken.toInstant(off ?: zone).minusSeconds(clockMin * 60L)
                Gpx.locate(track, inst, gap * 60L)
            }
            GpxMatch(item, taken, pt)
        }
    }
    val found = matches?.filter { it.point != null }.orEmpty()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.gpx_title)) },
            navigationIcon = { IconButton(onClick = { m.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = { IconButton(onClick = actions::pickGpx) { Icon(Icons.Default.FolderOpen, stringResource(R.string.gpx_choose)) } },
        )
    }, bottomBar = {
        if (track != null && found.isNotEmpty()) Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            Button(onClick = {
                m.pop()
                actions.editEach(found.map { it.item to MetaEdit(gps = GpsChange.Set(it.point!!)) })
            }, Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Place, null, Modifier.size(18.dp))
                Text(pluralStringResource(R.plurals.save_location_n, found.size, found.size), Modifier.padding(start = 8.dp))
            }
        }
    }) { pad ->
        if (track == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Default.Route, stringResource(R.string.gpx_title), stringResource(R.string.gpx_intro)) {
                    Button(onClick = actions::pickGpx) { Text(stringResource(R.string.gpx_choose)) }
                }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                val color = pinColor().toArgb()
                val primary = MaterialTheme.colorScheme.primary.toArgb()
                Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(18.dp))) {
                    val first = track.points.firstOrNull()?.let { GeoPoint(it.lat, it.lon) }
                    OsmMap(Modifier.fillMaxSize(), settings.mapStyle, first, 12.0, update = { v ->
                        if (v.overlays.none { it is Polyline }) {
                            val line = Polyline(v).apply {
                                setPoints(track.points.map { org.osmdroid.util.GeoPoint(it.lat, it.lon) })
                                outlinePaint.color = primary; outlinePaint.strokeWidth = 8f
                            }
                            v.overlays.add(line)
                            if (track.points.size > 1) v.post { runCatching { v.zoomToBoundingBox(line.bounds.increaseByScale(1.2f), false) } }
                        }
                        v.overlays.removeAll { it is Marker }
                        for (f in found) v.overlays.add(Marker(v).apply {
                            position = f.point!!.o(); icon = MapIcons.pin(c); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); setInfoWindow(null)
                        })
                        @Suppress("UNUSED_EXPRESSION") color
                    })
                }
            }
            item {
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(track.name ?: stringResource(R.string.gpx_track), style = MaterialTheme.typography.titleMedium)
                        Text(pluralStringResource(R.plurals.gpx_points, track.points.size, track.points.size), style = MaterialTheme.typography.bodySmall)
                        if (track.start != null) Text(dateText(track.start!!.toEpochMilli(), loc()) + "  →  " + dateText(track.end!!.toEpochMilli(), loc()),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                FilterChip(true, { zoneMenu = true }, { Text(stringResource(R.string.camera_zone, "UTC" + zone.id.replace("Z", "+00:00"))) })
                                DropdownMenu(zoneMenu, { zoneMenu = false }) {
                                    for (h in -12..14) for (q in listOf(0, 30)) {
                                        if (q == 30 && h !in listOf(-4, -3, 3, 4, 5, 6, 9, 10)) continue
                                        val o = ZoneOffset.ofHoursMinutes(h, if (h < 0) -q else q)
                                        DropdownMenuItem({ Text("UTC" + o.id.replace("Z", "+00:00")) }, { zone = o; zoneMenu = false })
                                    }
                                }
                            }
                        }
                        Text(stringResource(R.string.camera_zone_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.clock_offset), style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilledTonalButton(onClick = { clockMin -= 1 }) { Text("−1") }
                            Text(String.format(java.util.Locale.US, "%+d min", clockMin), style = MaterialTheme.typography.labelLarge)
                            FilledTonalButton(onClick = { clockMin += 1 }) { Text("+1") }
                        }
                        Text(stringResource(R.string.s_gpx_gap), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (g in listOf(2, 10, 30)) FilterChip(gap == g, { gap = g }, { Text(stringResource(R.string.minutes_n, g)) })
                        }
                    }
                }
            }
            if (matches == null) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            else {
                item {
                    Text(stringResource(R.string.gpx_found, found.size, matches.size), Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                if (matches.isEmpty()) item { Text(stringResource(R.string.gpx_no_photos), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(matches, key = { it.item.key }) { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Thumb(r.item, Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(r.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(r.taken?.let { dateText(it, loc()) } ?: stringResource(R.string.no_date), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(r.point?.let { Coords.format(it) } ?: stringResource(if (r.taken == null) R.string.gpx_no_time else R.string.gpx_outside),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(if (r.point != null) Icons.Default.CheckCircle else Icons.Default.HighlightOff, null,
                            tint = if (r.point != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}
