package com.polemarxos.metapin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.media.MediaItem

/** Everything on screen: the four tabs, pages opened on top of them, and dialogs. */
@Composable
fun AppScreen(
    m: AppModel,
    status: Status,
    actions: Actions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    myLocation: (suspend () -> GeoPoint?)? = null,
    onPickSource: (Screen.PickSource, MediaItem) -> Unit = { _, _ -> },
    onSaveMode: (Dialog.SaveMode, Boolean, Boolean) -> Unit = { _, _, _ -> },
) {
    BackHandler(enabled = m.stack.isNotEmpty() || m.selection.isNotEmpty() || m.tab != Tab.GALLERY) {
        when {
            m.stack.isNotEmpty() -> m.pop()
            m.selection.isNotEmpty() -> m.selection = emptySet()
            else -> m.tab = Tab.GALLERY
        }
    }
    Surface(Modifier.fillMaxSize()) {
        when (val top = m.top) {
            null -> Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (m.selection.isEmpty()) NavigationBar {
                        for ((t, icon, label) in listOf(
                            Triple(Tab.GALLERY, Icons.Default.PhotoLibrary, R.string.tab_gallery),
                            Triple(Tab.MAP, Icons.Default.Map, R.string.tab_map),
                            Triple(Tab.HISTORY, Icons.Default.History, R.string.tab_history),
                            Triple(Tab.SETTINGS, Icons.Default.Settings, R.string.tab_settings),
                        )) NavigationBarItem(m.tab == t, { m.tab = t }, { Icon(icon, null) }, label = {
                            Text(stringResource(label), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                        })
                    }
                },
                contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
            ) { pad ->
                Box(Modifier.fillMaxSize().padding(pad)) {
                    when (m.tab) {
                        Tab.GALLERY -> GalleryScreen(m, status, actions, onOpen = { m.push(Screen.Details(it)) })
                        Tab.MAP -> PhotoMapScreen(m, status, actions)
                        Tab.HISTORY -> HistoryScreen(actions)
                        Tab.SETTINGS -> SettingsScreen(status, actions)
                    }
                }
            }
            is Screen.Details -> Box { DetailsScreen(m, m.all().firstOrNull { it.key == top.item.key } ?: top.item, actions); SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) }
            is Screen.Picker -> Box { PickerScreen(m, top.targets, top.start, actions, myLocation); SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) }
            is Screen.Tags -> TagsScreen(m, top.item, actions)
            is Screen.Gpx -> Box { GpxScreen(m, top.targets, actions); SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) }
            is Screen.PickSource -> GalleryScreen(m, status, actions, onOpen = {}, pickFor = top.targets,
                onPick = { onPickSource(top, it) }, onClosePick = { m.pop() })
        }
        Dialogs(m, actions, onSaveMode)
        UpdateDialog()
    }
}
