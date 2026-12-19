package com.polemarxos.metapin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.HistoryEntry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(actions: Actions) {
    val c = LocalContext.current
    val list by History.flow.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf<HistoryEntry?>(null) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.tab_history)) }, actions = {
            if (list.isNotEmpty()) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.clear_history)) }, { menu = false; confirmClear = true },
                        leadingIcon = { Icon(Icons.Default.DeleteSweep, null) })
                }
            }
        })
    }) { pad ->
        if (list.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Default.History, stringResource(R.string.history_empty), stringResource(R.string.history_empty_text))
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(stringResource(R.string.backups_used, size(c, History.backupBytes())), Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(list, key = { it.id }) { e ->
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val (icon, label) = when (e.action) {
                            "GPS" -> Icons.Default.Place to R.string.h_location
                            "NOGPS" -> Icons.Default.LocationOff to R.string.h_location_removed
                            "DATE" -> Icons.Default.Event to R.string.h_date
                            "TEXT" -> Icons.Default.EditNote to R.string.h_info
                            "STRIP" -> Icons.Default.DeleteSweep to R.string.h_strip
                            else -> Icons.Default.EditNote to R.string.h_edit
                        }
                        Box(Modifier.size(40.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = if (e.action == "GPS") pinColor() else MaterialTheme.colorScheme.primary)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(label) + if (e.copy) " · " + stringResource(R.string.as_copy) else "",
                                style = MaterialTheme.typography.bodySmall)
                            Text(dateText(e.time, loc()) + if (e.undone) " · " + stringResource(R.string.undone) else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when {
                            e.copy -> Icon(Icons.Default.FileCopy, null, Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.outline)
                            e.backup != null && !e.undone -> IconButton(onClick = { undoing = e }) {
                                Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.clear_history)) },
        text = { Text(stringResource(R.string.clear_history_text)) },
        confirmButton = { TextButton(onClick = { History.clear(); confirmClear = false }) { Text(stringResource(R.string.clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
    )
    undoing?.let { e ->
        AlertDialog(
            onDismissRequest = { undoing = null },
            title = { Text(stringResource(R.string.undo_title)) },
            text = { Text(stringResource(R.string.undo_text, e.name)) },
            confirmButton = { TextButton(onClick = { undoing = null; actions.undo(e) }) { Text(stringResource(R.string.undo)) } },
            dismissButton = { TextButton(onClick = { undoing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
