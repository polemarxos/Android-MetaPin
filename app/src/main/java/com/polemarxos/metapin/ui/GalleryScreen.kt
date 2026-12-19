package com.polemarxos.metapin.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.media.MediaItem

/** Permission and device state the screens show. */
data class Status(
    val media: Boolean = true,
    val partial: Boolean = false,
    val mediaLocation: Boolean = true,
    val manageMedia: Boolean = false,
    val language: String = "",
    val version: String = "1.0.0",
)

fun filtered(m: AppModel, all: List<MediaItem>): List<MediaItem> {
    @Suppress("UNUSED_VARIABLE") val v = GeoIndex.changes.value
    return all.filter { item ->
        (m.kind == KindFilter.ALL || (m.kind == KindFilter.VIDEOS) == item.isVideo) &&
            (m.album == null || (m.album == OPENED && !item.inGallery) || (m.album != OPENED && item.bucket == m.album && item.inGallery)) &&
            when (m.gps) {
                GpsFilter.ANY -> true
                GpsFilter.WITH -> GeoIndex.get(item) != null
                GpsFilter.WITHOUT -> GeoIndex.known(item) && GeoIndex.get(item) == null
            }
    }
}

const val OPENED = "\u0000opened"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    m: AppModel,
    status: Status,
    actions: Actions,
    onOpen: (MediaItem) -> Unit,
    pickFor: List<MediaItem>? = null,
    onPick: (MediaItem) -> Unit = {},
    onClosePick: () -> Unit = {},
) {
    val geoVersion by GeoIndex.changes.collectAsState()
    val scan by GeoIndex.progress.collectAsState()
    val list = remember(m.items, m.opened, m.kind, m.gps, m.album, geoVersion) { filtered(m, m.all()) }
    val selecting = m.selection.isNotEmpty() && pickFor == null

    Scaffold(
        topBar = {
            when {
                pickFor != null -> TopAppBar(
                    title = { Text(stringResource(R.string.pick_source_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onClosePick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                )
                selecting -> TopAppBar(
                    title = { Text(pluralStringResource(R.plurals.selected_n, m.selection.size, m.selection.size)) },
                    navigationIcon = { IconButton(onClick = { m.selection = emptySet() }) { Icon(Icons.Default.Close, stringResource(R.string.clear_selection)) } },
                    actions = {
                        IconButton(onClick = { m.selection = list.map { it.key }.toSet() }) { Icon(Icons.Default.SelectAll, stringResource(R.string.select_all)) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                )
                else -> TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        IconButton(onClick = actions::openFiles) { Icon(Icons.Default.FolderOpen, stringResource(R.string.open_files)) }
                    },
                )
            }
        },
        bottomBar = { if (selecting) SelectionBar(m, actions) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!status.media && m.opened.isEmpty()) {
                EmptyState(Icons.Default.PhotoLibrary, stringResource(R.string.need_media_title), stringResource(R.string.need_media_text)) {
                    Button(onClick = actions::requestMedia) { Text(stringResource(R.string.allow_access)) }
                    OutlinedButton(onClick = actions::openFiles) { Text(stringResource(R.string.open_files)) }
                }
                return@Column
            }
            if (status.media && !status.mediaLocation) {
                Banner(stringResource(R.string.need_location_access), stringResource(R.string.allow), actions::requestMedia)
            } else if (status.partial) {
                Banner(stringResource(R.string.partial_access), stringResource(R.string.select_more), actions::requestMedia)
            }
            Filters(m, pickFor != null)
            scan?.let { (done, total) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(stringResource(R.string.reading_locations, done, total), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
            if (m.loading && list.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }
                return@Column
            }
            if (list.isEmpty()) {
                EmptyState(Icons.Default.ImageSearch, stringResource(R.string.nothing_here), stringResource(R.string.nothing_here_text))
                return@Column
            }
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp),
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 3.dp, end = 3.dp, top = 3.dp, bottom = 80.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(list, key = { it.key }) { item ->
                    val sel = item.key in m.selection && pickFor == null
                    Box(
                        Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                            .combinedClickable(
                                onClick = {
                                    when {
                                        pickFor != null -> onPick(item)
                                        selecting -> m.selection = if (sel) m.selection - item.key else m.selection + item.key
                                        else -> onOpen(item)
                                    }
                                },
                                onLongClick = { if (pickFor == null) m.selection = m.selection + item.key },
                            ),
                    ) {
                        Thumb(item, Modifier.fillMaxSize(), hasGps = GeoIndex.get(item) != null)
                        if (sel) {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                                .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)))
                            Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopStart).padding(5.dp).size(22.dp)
                                .clip(CircleShape).background(Color.White), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Banner(text: String, button: String?, onClick: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Text(text, Modifier.weight(1f).padding(horizontal = 10.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer)
            if (button != null) TextButton(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
private fun Filters(m: AppModel, picking: Boolean) {
    var albumMenu by remember { mutableStateOf(false) }
    var gpsMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(m.kind == KindFilter.ALL, { m.kind = KindFilter.ALL }, { Text(stringResource(R.string.filter_all)) })
        FilterChip(m.kind == KindFilter.PHOTOS, { m.kind = KindFilter.PHOTOS }, { Text(stringResource(R.string.filter_photos)) })
        FilterChip(m.kind == KindFilter.VIDEOS, { m.kind = KindFilter.VIDEOS }, { Text(stringResource(R.string.filter_videos)) })
        Box {
            FilterChip(m.gps != GpsFilter.ANY, { gpsMenu = true }, {
                Text(when (m.gps) {
                    GpsFilter.ANY -> stringResource(R.string.filter_location)
                    GpsFilter.WITH -> stringResource(R.string.filter_with_location)
                    GpsFilter.WITHOUT -> stringResource(R.string.filter_without_location)
                })
            }, leadingIcon = { Icon(Icons.Default.Place, null, Modifier.size(18.dp)) },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
            DropdownMenu(gpsMenu, { gpsMenu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.filter_any_location)) }, { m.gps = GpsFilter.ANY; gpsMenu = false })
                DropdownMenuItem({ Text(stringResource(R.string.filter_with_location)) }, { m.gps = GpsFilter.WITH; gpsMenu = false })
                if (!picking) DropdownMenuItem({ Text(stringResource(R.string.filter_without_location)) }, { m.gps = GpsFilter.WITHOUT; gpsMenu = false })
            }
        }
        Box {
            FilterChip(m.album != null, { albumMenu = true }, {
                Text(when (m.album) { null -> stringResource(R.string.filter_albums); OPENED -> stringResource(R.string.opened_files); else -> m.album!!.ifEmpty { "—" } },
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null, Modifier.size(18.dp)) },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
            DropdownMenu(albumMenu, { albumMenu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.filter_all_albums)) }, { m.album = null; albumMenu = false })
                if (m.opened.isNotEmpty()) DropdownMenuItem({ Text(stringResource(R.string.opened_files) + "  (${m.opened.size})") }, { m.album = OPENED; albumMenu = false })
                com.polemarxos.metapin.media.MediaRepo.albums(m.items).forEach { a ->
                    DropdownMenuItem({ Text("${a.name.ifEmpty { "—" }}  (${a.count})") }, { m.album = a.name; albumMenu = false })
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(m: AppModel, actions: Actions) {
    var more by remember { mutableStateOf(false) }
    val t = m.selected()
    BottomAppBar {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        BarAction(Icons.Default.Place, stringResource(R.string.act_location), Modifier.weight(1f)) { m.push(Screen.Picker(t, null)) }
        BarAction(Icons.Default.ContentPaste, stringResource(R.string.act_paste), Modifier.weight(1f)) { actions.pasteLocation(t) }
        BarAction(Icons.Default.Event, stringResource(R.string.act_date), Modifier.weight(1f)) { m.dialog = Dialog.Date(t) }
        BarAction(Icons.Default.EditNote, stringResource(R.string.act_info), Modifier.weight(1f)) { m.dialog = Dialog.Text(t) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            BarAction(Icons.Default.MoreVert, stringResource(R.string.more), Modifier.fillMaxWidth()) { more = true }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.act_from_photo)) }, { more = false; m.push(Screen.PickSource(t)) },
                    leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) })
                DropdownMenuItem({ Text(stringResource(R.string.act_gpx)) }, { more = false; m.push(Screen.Gpx(t)) },
                    leadingIcon = { Icon(Icons.Default.Route, null) })
                DropdownMenuItem({ Text(stringResource(R.string.act_share_clean)) }, { more = false; m.dialog = Dialog.ShareClean(t) },
                    leadingIcon = { Icon(Icons.Default.Share, null) })
                DropdownMenuItem({ Text(stringResource(R.string.act_remove_location)) }, { more = false; m.dialog = Dialog.RemoveGps(t) },
                    leadingIcon = { Icon(Icons.Default.LocationOff, null) })
                DropdownMenuItem({ Text(stringResource(R.string.act_strip)) }, { more = false; m.dialog = Dialog.Strip(t) },
                    leadingIcon = { Icon(Icons.Default.DeleteSweep, null) })
            }
        }
        }
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label)
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
