package com.polemarxos.metapin.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.Gpx
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.media.EditResult
import com.polemarxos.metapin.media.MediaItem

enum class Tab { GALLERY, MAP, HISTORY, SETTINGS }

enum class KindFilter { ALL, PHOTOS, VIDEOS }
enum class GpsFilter { ANY, WITH, WITHOUT }

/** Pages shown on top of the tabs. */
sealed interface Screen {
    data class Details(val item: MediaItem) : Screen
    data class Picker(val targets: List<MediaItem>, val start: GeoPoint?) : Screen
    data class Tags(val item: MediaItem) : Screen
    data class Gpx(val targets: List<MediaItem>, val trackUri: String? = null) : Screen
    /** Choose the photo whose location is copied to [targets]. */
    data class PickSource(val targets: List<MediaItem>) : Screen
}

sealed interface Dialog {
    data class Date(val targets: List<MediaItem>) : Dialog
    data class Text(val targets: List<MediaItem>) : Dialog
    data class RemoveGps(val targets: List<MediaItem>) : Dialog
    data class Strip(val targets: List<MediaItem>) : Dialog
    data class ShareClean(val targets: List<MediaItem>) : Dialog
    data class SaveMode(val targets: List<MediaItem>, val edit: MetaEdit) : Dialog
    data class ConfirmSource(val targets: List<MediaItem>, val source: MediaItem, val point: GeoPoint) : Dialog
    data class Results(val results: List<EditResult>) : Dialog
}

data class Job(val total: Int, val done: Int, val current: String)

/** Everything the screens show; changed by MainActivity. */
class AppModel {
    var tab by mutableStateOf(Tab.GALLERY)
    val stack = mutableStateListOf<Screen>()
    var items by mutableStateOf<List<MediaItem>>(emptyList())
    /** Files opened or shared from other apps (not necessarily in the gallery). */
    var opened by mutableStateOf<List<MediaItem>>(emptyList())
    var loading by mutableStateOf(true)
    var selection by mutableStateOf<Set<String>>(emptySet())
    var kind by mutableStateOf(KindFilter.ALL)
    var gps by mutableStateOf(GpsFilter.ANY)
    var album by mutableStateOf<String?>(null)
    var dialog by mutableStateOf<Dialog?>(null)
    var job by mutableStateOf<Job?>(null)
    /** Bumped after edits so open pages read their file again. */
    var revision by mutableStateOf(0)
    var track by mutableStateOf<Gpx.Track?>(null)

    val top get() = stack.lastOrNull()

    fun all(): List<MediaItem> = opened + items

    fun selected(): List<MediaItem> = all().filter { it.key in selection }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
}
