package com.polemarxos.metapin.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.MapStyle
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.data.SaveMode
import com.polemarxos.metapin.data.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(status: Status, actions: Actions) {
    val c = LocalContext.current
    val s by Prefs.flow.collectAsState()
    val history by History.flow.collectAsState()
    var choice by remember { mutableStateOf<Choice?>(null) }
    var confirmBackups by remember { mutableStateOf(false) }
    val used = remember(history) { History.backupBytes() }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_settings)) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Group(stringResource(R.string.s_saving), Icons.Default.Save) {
                val modes = listOf(SaveMode.ASK to R.string.save_ask, SaveMode.OVERWRITE to R.string.save_overwrite, SaveMode.COPY to R.string.save_copy)
                Item(stringResource(R.string.s_save_mode), stringResource(modes.first { it.first == s.saveMode }.second)) {
                    choice = Choice(c.getString(R.string.s_save_mode), modes.map { c.getString(it.second) }, modes.indexOfFirst { it.first == s.saveMode }) { i ->
                        Prefs.update { it.copy(saveMode = modes[i].first) }
                    }
                }
            }
            Group(stringResource(R.string.s_backups), Icons.Default.Backup) {
                Toggle(stringResource(R.string.s_backups_on), stringResource(R.string.s_backups_on_text), s.backups) { v -> Prefs.update { it.copy(backups = v) } }
                val sizes = listOf(50, 100, 300, 1000, 4000)
                Item(stringResource(R.string.s_backup_max), size(c, s.backupMaxMb * 1024L * 1024L)) {
                    choice = Choice(c.getString(R.string.s_backup_max), sizes.map { size(c, it * 1024L * 1024L) }, sizes.indexOf(s.backupMaxMb)) { i ->
                        Prefs.update { it.copy(backupMaxMb = sizes[i]) }
                    }
                }
                val days = listOf(7, 30, 90, 365, 0)
                fun dayLabel(d: Int) = if (d == 0) c.getString(R.string.forever) else c.resources.getQuantityString(R.plurals.days, d, d)
                Item(stringResource(R.string.s_backup_keep), dayLabel(s.backupKeepDays)) {
                    choice = Choice(c.getString(R.string.s_backup_keep), days.map { dayLabel(it) }, days.indexOf(s.backupKeepDays)) { i ->
                        Prefs.update { it.copy(backupKeepDays = days[i]) }
                        History.cleanup(days[i])
                    }
                }
                Item(stringResource(R.string.s_backup_used, size(c, used)), stringResource(R.string.s_backup_delete)) { confirmBackups = true }
            }
            Group(stringResource(R.string.s_access), Icons.Default.Lock) {
                Access(stringResource(R.string.s_access_media), status.media && !status.partial,
                    if (status.partial) stringResource(R.string.s_partial) else null) { actions.requestMedia() }
                Access(stringResource(R.string.s_access_location), status.mediaLocation, stringResource(R.string.s_access_location_text)) { actions.requestMedia() }
                if (Build.VERSION.SDK_INT >= 31) {
                    Access(stringResource(R.string.s_manage_media), status.manageMedia, stringResource(R.string.s_manage_media_text)) { actions.requestManageMedia() }
                }
            }
            Group(stringResource(R.string.s_map), Icons.Default.Map) {
                Item(stringResource(R.string.map_style), styleName(s.mapStyle)) {
                    val all = MapStyle.entries
                    choice = Choice(c.getString(R.string.map_style), all.map {
                        c.getString(when (it) { MapStyle.STREET -> R.string.style_street; MapStyle.SATELLITE -> R.string.style_satellite; MapStyle.TOPO -> R.string.style_topo })
                    }, all.indexOf(s.mapStyle)) { i -> Prefs.update { it.copy(mapStyle = all[i]) } }
                }
                val gaps = listOf(2, 5, 10, 30, 60)
                Item(stringResource(R.string.s_gpx_gap), stringResource(R.string.minutes_n, s.gpxGapMin)) {
                    choice = Choice(c.getString(R.string.s_gpx_gap), gaps.map { c.getString(R.string.minutes_n, it) }, gaps.indexOf(s.gpxGapMin)) { i ->
                        Prefs.update { it.copy(gpxGapMin = gaps[i]) }
                    }
                }
            }
            Group(stringResource(R.string.s_look), Icons.Default.Palette) {
                val langs = listOf("" to R.string.lang_system, "en" to R.string.lang_en, "el" to R.string.lang_el)
                Item(stringResource(R.string.s_language), stringResource(langs.firstOrNull { it.first == status.language }?.second ?: R.string.lang_system)) {
                    choice = Choice(c.getString(R.string.s_language), langs.map { c.getString(it.second) }, langs.indexOfFirst { it.first == status.language }) { i ->
                        actions.setLanguage(langs[i].first)
                    }
                }
                val themes = listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark)
                Item(stringResource(R.string.s_theme), stringResource(themes.first { it.first == s.theme }.second)) {
                    choice = Choice(c.getString(R.string.s_theme), themes.map { c.getString(it.second) }, themes.indexOfFirst { it.first == s.theme }) { i ->
                        Prefs.update { it.copy(theme = themes[i].first) }
                    }
                }
                if (Build.VERSION.SDK_INT >= 31) Toggle(stringResource(R.string.s_dynamic), stringResource(R.string.s_dynamic_text), s.dynamicColor) { v ->
                    Prefs.update { it.copy(dynamicColor = v) }
                }
            }
            Group(stringResource(R.string.s_updates), Icons.Default.SystemUpdate) {
                Toggle(stringResource(R.string.s_auto_update), stringResource(R.string.s_auto_update_text), s.autoUpdate) { v -> Prefs.update { it.copy(autoUpdate = v) } }
                Item(stringResource(R.string.check_updates), stringResource(R.string.version_x, status.version)) { actions.checkUpdates() }
            }
            Group(stringResource(R.string.s_about), Icons.Default.Info) {
                Text(stringResource(R.string.about_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
    choice?.let { ch ->
        AlertDialog(
            onDismissRequest = { choice = null },
            title = { Text(ch.title) },
            text = {
                Column {
                    ch.options.forEachIndexed { i, o ->
                        Row(Modifier.fillMaxWidth().selectable(i == ch.selected, role = Role.RadioButton) { ch.onPick(i); choice = null }
                            .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(i == ch.selected, null)
                            Text(o, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choice = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmBackups) AlertDialog(
        onDismissRequest = { confirmBackups = false },
        title = { Text(stringResource(R.string.s_backup_delete)) },
        text = { Text(stringResource(R.string.s_backup_delete_text)) },
        confirmButton = { TextButton(onClick = { History.clearBackups(); confirmBackups = false }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { confirmBackups = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private class Choice(val title: String, val options: List<String>, val selected: Int, val onPick: (Int) -> Unit)

@Composable
private fun Group(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary)
            }
            content()
        }
    }
}

@Composable
private fun Item(title: String, subtitle: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Access(title: String, ok: Boolean, subtitle: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = !ok, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(22.dp),
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!ok) TextButton(onClick = onClick) { Text(stringResource(R.string.allow)) }
    }
}

@Suppress("unused") private val keepDivider = @Composable { HorizontalDivider() }
