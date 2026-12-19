package com.polemarxos.metapin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.DateChange
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.core.Summary
import com.polemarxos.metapin.core.TextField
import com.polemarxos.metapin.media.EditResult
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Shows whichever dialog the model asks for. */
@Composable
fun Dialogs(m: AppModel, actions: Actions, onSaveMode: (Dialog.SaveMode, Boolean, Boolean) -> Unit) {
    when (val d = m.dialog) {
        null -> {}
        is Dialog.Date -> DateDialog(d.targets, { m.dialog = null }) { e -> m.dialog = null; actions.edit(d.targets, e) }
        is Dialog.Text -> TextDialog(d.targets, { m.dialog = null }) { e -> m.dialog = null; actions.edit(d.targets, e) }
        is Dialog.RemoveGps -> Confirm(
            stringResource(R.string.remove_location_title),
            pluralStringResource(R.plurals.remove_location_text, d.targets.size, d.targets.size),
            stringResource(R.string.remove), { m.dialog = null },
        ) { m.dialog = null; actions.edit(d.targets, MetaEdit(gps = GpsChange.Remove)) }
        is Dialog.Strip -> Confirm(
            stringResource(R.string.strip_title),
            pluralStringResource(R.plurals.strip_text, d.targets.size, d.targets.size),
            stringResource(R.string.remove_all), { m.dialog = null },
        ) { m.dialog = null; actions.edit(d.targets, MetaEdit(stripAll = true)) }
        is Dialog.ShareClean -> ShareDialog({ m.dialog = null }) { all -> m.dialog = null; actions.share(d.targets, all) }
        is Dialog.SaveMode -> SaveModeDialog(d.targets.size, { m.dialog = null }) { copy, remember -> onSaveMode(d, copy, remember) }
        is Dialog.ConfirmSource -> Confirm(
            stringResource(R.string.copy_from_title),
            stringResource(R.string.copy_from_text, d.source.name, com.polemarxos.metapin.core.Coords.format(d.point)) + "\n\n" +
                pluralStringResource(R.plurals.files_n, d.targets.size, d.targets.size),
            stringResource(R.string.save), { m.dialog = null },
        ) { m.dialog = null; actions.edit(d.targets, MetaEdit(gps = GpsChange.Set(d.point))) }
        is Dialog.Results -> ResultsDialog(d.results) { m.dialog = null }
    }
    m.job?.let { j ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.saving)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(j.current, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { if (j.total > 0) j.done.toFloat() / j.total else 0f }, Modifier.fillMaxWidth())
                    Text("${j.done} / ${j.total}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
fun Confirm(title: String, text: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onOk) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ShareDialog(onDismiss: () -> Unit, onShare: (Boolean) -> Unit) {
    var all by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_clean_title)) },
        text = {
            Column {
                Text(stringResource(R.string.share_clean_text), style = MaterialTheme.typography.bodyMedium)
                Radio(stringResource(R.string.share_no_location), !all) { all = false }
                Radio(stringResource(R.string.share_nothing), all) { all = true }
            }
        },
        confirmButton = { TextButton(onClick = { onShare(all) }) { Text(stringResource(R.string.share)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SaveModeDialog(count: Int, onDismiss: () -> Unit, onPick: (Boolean, Boolean) -> Unit) {
    var remember by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_how)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(pluralStringResource(R.plurals.files_n, count, count), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { onPick(false, remember) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_overwrite)) }
                OutlinedButton(onClick = { onPick(true, remember) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FileCopy, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.save_copy), Modifier.padding(start = 6.dp))
                }
                Row(Modifier.fillMaxWidth().clickable { remember = !remember }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(remember, { remember = it })
                    Text(stringResource(R.string.remember_choice), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Radio(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null)
        Text(text, Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun ResultsDialog(results: List<EditResult>, onDismiss: () -> Unit) {
    val changed = results.count { it.status == EditResult.Status.CHANGED || it.status == EditResult.Status.COPIED }
    val same = results.count { it.status == EditResult.Status.SAME }
    val bad = results.filter { !it.ok }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (bad.isEmpty()) R.string.done else R.string.done_with_problems)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (changed > 0) Line(Icons.Default.CheckCircle, MaterialTheme.colorScheme.primary, pluralStringResource(R.plurals.saved_n, changed, changed))
                if (results.any { it.status == EditResult.Status.COPIED })
                    Text(stringResource(R.string.saved_as_copies), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (same > 0) Line(Icons.Default.RemoveCircleOutline, MaterialTheme.colorScheme.outline, pluralStringResource(R.plurals.same_n, same, same))
                for (r in bad) Line(Icons.Default.Error, MaterialTheme.colorScheme.error, r.item.name + ": " + when (r.status) {
                    EditResult.Status.NOT_SUPPORTED -> stringResource(R.string.err_format, r.detail ?: "")
                    else -> r.detail ?: stringResource(R.string.err_unknown)
                })
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun Line(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** First file's current values, to start the editors from. */
@Composable
private fun firstSummary(targets: List<MediaItem>): Summary? {
    val c = LocalContext.current
    var s by remember { mutableStateOf<Summary?>(null) }
    LaunchedEffect(targets) {
        val first = targets.firstOrNull() ?: return@LaunchedEffect
        s = withContext(Dispatchers.IO) { runCatching { MediaRepo.openRead(c, first).use { MetaReader.summary(it, first.name) } }.getOrNull() }
    }
    return s
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(targets: List<MediaItem>, onDismiss: () -> Unit, onSave: (MetaEdit) -> Unit) {
    val first = firstSummary(targets)
    var shift by remember { mutableStateOf(targets.size > 1) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var time by remember { mutableStateOf(LocalTime.now().withNano(0)) }
    var offset by remember { mutableStateOf<ZoneOffset?>(ZoneId.systemDefault().rules.getOffset(Instant.now())) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(first) {
        val t = first?.taken
        if (t != null && !loaded) {
            date = t.toLocalDate(); time = t.toLocalTime().withNano(0)
            offset = first.offset ?: ZoneId.systemDefault().rules.getOffset(t)
            loaded = true
        }
    }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var zoneMenu by remember { mutableStateOf(false) }
    var sign by remember { mutableStateOf(1) }
    val amounts = remember { mutableStateMapOf("d" to "", "h" to "", "m" to "", "s" to "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.date_taken)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (targets.size > 1) Text(pluralStringResource(R.plurals.files_n, targets.size, targets.size), style = MaterialTheme.typography.bodySmall)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!shift, { shift = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.date_set)) }
                    SegmentedButton(shift, { shift = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.date_shift)) }
                }
                if (!shift) {
                    OutlinedButton(onClick = { pickDate = true }, Modifier.fillMaxWidth()) {
                        Text(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(loc()).format(date))
                    }
                    OutlinedButton(onClick = { pickTime = true }, Modifier.fillMaxWidth()) {
                        Text(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.MEDIUM).withLocale(loc()).format(time))
                    }
                    Box {
                        OutlinedButton(onClick = { zoneMenu = true }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.time_zone_x, offset?.let { "UTC" + it.id.replace("Z", "+00:00") } ?: stringResource(R.string.keep)))
                        }
                        DropdownMenu(zoneMenu, { zoneMenu = false }, Modifier.heightIn(max = 320.dp)) {
                            DropdownMenuItem({ Text(stringResource(R.string.keep_zone)) }, { offset = null; zoneMenu = false })
                            for (h in -12..14) for (q in listOf(0, 30, 45)) {
                                if (q == 30 && h !in listOf(-9, -3, 3, 4, 5, 6, 9, 10)) continue
                                if (q == 45 && h !in listOf(5, 8, 12)) continue
                                val o = ZoneOffset.ofHoursMinutes(h, if (h < 0) -q else q)
                                DropdownMenuItem({ Text("UTC" + o.id.replace("Z", "+00:00")) }, { offset = o; zoneMenu = false })
                            }
                        }
                    }
                } else {
                    Text(stringResource(R.string.shift_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(sign > 0, { sign = 1 }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.shift_later)) }
                        SegmentedButton(sign < 0, { sign = -1 }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.shift_earlier)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((k, label) in listOf("d" to R.string.u_days, "h" to R.string.u_hours, "m" to R.string.u_minutes, "s" to R.string.u_seconds)) {
                            OutlinedTextField(amounts[k]!!, { v -> amounts[k] = v.filter { it.isDigit() }.take(5) }, Modifier.weight(1f),
                                label = { Text(stringResource(label), maxLines = 1) }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (shift) {
                    val secs = (amounts["d"]!!.toLongOrNull() ?: 0) * 86400 + (amounts["h"]!!.toLongOrNull() ?: 0) * 3600 +
                        (amounts["m"]!!.toLongOrNull() ?: 0) * 60 + (amounts["s"]!!.toLongOrNull() ?: 0)
                    if (secs > 0) onSave(MetaEdit(date = DateChange.Shift(sign * secs))) else onDismiss()
                } else onSave(MetaEdit(date = DateChange.Set(LocalDateTime.of(date, time), offset)))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickDate) {
        val st = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton(onClick = {
                st.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                pickDate = false
            }) { Text(stringResource(R.string.ok)) }
        }, dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(st) }
    }
    if (pickTime) {
        val st = rememberTimePickerState(time.hour, time.minute, true)
        AlertDialog(onDismissRequest = { pickTime = false }, text = { TimePicker(st) }, confirmButton = {
            TextButton(onClick = { time = LocalTime.of(st.hour, st.minute, time.second); pickTime = false }) { Text(stringResource(R.string.ok)) }
        }, dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
fun TextDialog(targets: List<MediaItem>, onDismiss: () -> Unit, onSave: (MetaEdit) -> Unit) {
    val first = if (targets.size == 1) firstSummary(targets) else null
    val values = remember { mutableStateMapOf<TextField, String>() }
    val touched = remember { mutableStateMapOf<TextField, Boolean>() }
    LaunchedEffect(first) { first?.text?.forEach { (k, v) -> if (touched[k] != true) values[k] = v } }
    val fields = listOf(TextField.AUTHOR to R.string.f_author, TextField.COPYRIGHT to R.string.f_copyright,
        TextField.DESCRIPTION to R.string.f_description, TextField.MAKE to R.string.f_make, TextField.MODEL to R.string.f_model)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.info)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (targets.size > 1) Text(stringResource(R.string.text_batch_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                for ((f, label) in fields) {
                    OutlinedTextField(values[f] ?: "", { values[f] = it; touched[f] = true }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(label)) }, singleLine = f != TextField.DESCRIPTION, maxLines = 4)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val changes = fields.map { it.first }.filter { touched[it] == true }.associateWith { values[it].orEmpty() }
                if (changes.isEmpty()) onDismiss() else onSave(MetaEdit(text = changes))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Suppress("unused") private val w = Modifier.width(1.dp)
