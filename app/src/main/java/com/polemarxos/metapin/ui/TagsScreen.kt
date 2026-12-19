package com.polemarxos.metapin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.core.TagGroup
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsScreen(m: AppModel, item: MediaItem, actions: Actions, preset: List<TagGroup>? = null) {
    val c = LocalContext.current
    var groups by remember(item.key) { mutableStateOf(preset) }
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val closed = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(item.key, m.revision) {
        if (preset != null) return@LaunchedEffect
        groups = withContext(Dispatchers.IO) { runCatching { MediaRepo.openRead(c, item).use { MetaReader.allTags(it, item.name) } }.getOrDefault(emptyList()) }
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.all_tags)) },
            navigationIcon = { IconButton(onClick = { m.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                Box {
                    IconButton(onClick = { menu = true }, enabled = !groups.isNullOrEmpty()) { Icon(Icons.Default.IosShare, stringResource(R.string.export)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.export_txt)) }, { menu = false; actions.exportTags(item, false) })
                        DropdownMenuItem({ Text(stringResource(R.string.export_json)) }, { menu = false; actions.exportTags(item, true) })
                    }
                }
            },
        )
    }) { pad ->
        val g = groups
        if (g == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val q = query.trim().lowercase()
        val shown = if (q.isEmpty()) g else g.mapNotNull { gr ->
            val t = gr.tags.filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) || gr.name.lowercase().contains(q) }
            if (t.isEmpty()) null else TagGroup(gr.name, t)
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search_tags)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, shape = RoundedCornerShape(16.dp))
                Text(stringResource(R.string.tags_count, g.sumOf { it.tags.size }, g.size), Modifier.padding(top = 6.dp, start = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (g.isEmpty()) item { Text(stringResource(R.string.no_tags), Modifier.padding(16.dp)) }
            items(shown, key = { it.name }) { gr ->
                val open = q.isNotEmpty() || closed[gr.name] != true
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(Modifier.fillMaxWidth().clickable { closed[gr.name] = open }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(gr.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary)
                        Text("${gr.tags.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((k, v) in gr.tags) Row {
                            Text(k, Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(v, Modifier.weight(0.55f), style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
