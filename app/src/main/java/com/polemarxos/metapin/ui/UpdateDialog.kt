package com.polemarxos.metapin.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polemarxos.metapin.R
import com.polemarxos.metapin.update.Updater

sealed interface UpdateState {
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Updater.Release) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

object UpdateUi {
    var state by mutableStateOf<UpdateState?>(null)
    /** Set by the activity: starts the download of this release. */
    var onDownload: (Updater.Release) -> Unit = {}
}

@Composable
fun UpdateDialog() {
    val s = UpdateUi.state ?: return
    val close = { UpdateUi.state = null }
    AlertDialog(
        onDismissRequest = { if (s !is UpdateState.Downloading) close() },
        title = {
            Text(
                when (s) {
                    is UpdateState.Available -> stringResource(R.string.update_available, s.release.version)
                    else -> stringResource(R.string.check_updates)
                }
            )
        },
        text = {
            when (s) {
                UpdateState.Checking -> CircularProgressIndicator()
                UpdateState.UpToDate -> Text(stringResource(R.string.up_to_date))
                is UpdateState.Available -> Column(
                    Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) { Text(s.release.notes.ifBlank { stringResource(R.string.update_text) }) }
                is UpdateState.Downloading -> Column {
                    Text(stringResource(R.string.downloading))
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                }
                is UpdateState.Failed -> Text(stringResource(R.string.update_failed, s.message))
            }
        },
        confirmButton = {
            when (s) {
                is UpdateState.Available -> TextButton(onClick = { UpdateUi.onDownload(s.release) }) {
                    Text(stringResource(R.string.update))
                }
                is UpdateState.Downloading -> {}
                else -> TextButton(onClick = close) { Text(stringResource(R.string.close)) }
            }
        },
        dismissButton = {
            if (s is UpdateState.Available) TextButton(onClick = close) { Text(stringResource(R.string.later)) }
        },
    )
}
