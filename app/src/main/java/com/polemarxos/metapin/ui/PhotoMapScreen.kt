package com.polemarxos.metapin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.media.MediaItem
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import kotlin.math.floor
import kotlin.math.pow

/** Every photo with a location, grouped into bubbles that split up as you zoom in. */
@Composable
fun PhotoMapScreen(m: AppModel, status: Status, actions: Actions) {
    val c = LocalContext.current
    val settings by Prefs.flow.collectAsState()
    val geoVersion by GeoIndex.changes.collectAsState()
    val scan by GeoIndex.progress.collectAsState()
    var style by remember { mutableStateOf(settings.mapStyle) }
    var styleMenu by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(5.0) }
    var picked by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    val handle = remember { MapHandle() }
    val placed = remember(m.items, m.opened, geoVersion) {
        m.all().mapNotNull { it -> GeoIndex.get(it)?.let { l -> it to GeoPoint(l.lat, l.lon) } }
    }
    val start = remember { placed.firstOrNull()?.second }
    val clusterColor = MaterialTheme.colorScheme.primary.toArgb()
    val markers = remember { ArrayList<Marker>() }

    Box(Modifier.fillMaxSize()) {
        if (!status.media) {
            EmptyState(Icons.Default.Map, stringResource(R.string.need_media_title), stringResource(R.string.need_media_text), Modifier.align(Alignment.Center)) {
                Button(onClick = actions::requestMedia) { Text(stringResource(R.string.allow_access)) }
            }
            return@Box
        }
        OsmMap(Modifier.fillMaxSize(), style, start, if (start != null) 6.0 else 5.0, handle,
            onMove = { _, z -> if (floor(z) != floor(zoom)) zoom = z },
            onTap = { picked = emptyList() },
            update = { v -> drawClusters(v, c, placed, floor(zoom).toInt(), clusterColor, markers) { group, p ->
                if (group.size == 1 || zoom >= 18) picked = group
                else handle.moveTo(p, zoom + 2)
            } },
        )
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(pluralStringResource(R.plurals.photo_map_count, placed.size, placed.size), style = MaterialTheme.typography.titleSmall)
                    scan?.let { (d, t) ->
                        Text(stringResource(R.string.reading_locations, d, t), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { if (t > 0) d.toFloat() / t else 0f }, Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)) {
            SmallFloatingActionButton(onClick = { styleMenu = true }) { Icon(Icons.Default.Layers, stringResource(R.string.map_style)) }
            DropdownMenu(styleMenu, { styleMenu = false }) {
                for (st in com.polemarxos.metapin.data.MapStyle.entries) DropdownMenuItem({ Text(styleName(st)) }, { style = st; styleMenu = false })
            }
        }
        if (picked.isNotEmpty()) {
            Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                elevation = CardDefaults.cardElevation(8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.n_here, picked.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        IconButton(onClick = { picked = emptyList() }) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(picked, key = { it.key }) { item ->
                            Thumb(item, Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)).clickable { m.push(Screen.Details(item)) })
                        }
                    }
                }
            }
        }
    }
}

/** Groups points into a grid that gets finer with zoom, and puts one marker per group. */
private fun drawClusters(
    v: MapView, c: android.content.Context, placed: List<Pair<MediaItem, GeoPoint>>, zoom: Int, color: Int,
    markers: ArrayList<Marker>, onClick: (List<MediaItem>, GeoPoint) -> Unit,
) {
    v.overlays.removeAll(markers.toSet())
    markers.clear()
    val cell = 360.0 / 2.0.pow(zoom.coerceIn(1, 21)) * 0.35
    val groups = placed.groupBy { (_, p) -> floor(p.lat / cell).toLong() to floor(p.lon / cell).toLong() }
    for ((_, g) in groups) {
        val lat = g.sumOf { it.second.lat } / g.size
        val lon = g.sumOf { it.second.lon } / g.size
        val mk = Marker(v)
        mk.position = org.osmdroid.util.GeoPoint(lat, lon)
        mk.setInfoWindow(null)
        if (g.size == 1) {
            mk.icon = MapIcons.pin(c)
            mk.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        } else {
            mk.icon = MapIcons.cluster(c, g.size, color)
            mk.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
        val items = g.map { it.first }
        mk.setOnMarkerClickListener { _, _ -> onClick(items, GeoPoint(lat, lon)); true }
        markers += mk
    }
    v.overlays.addAll(markers)
}
