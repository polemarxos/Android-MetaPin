package com.polemarxos.metapin.ui

import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.data.HistoryEntry
import com.polemarxos.metapin.media.MediaItem

/** What the screens can ask for. MainActivity does the work; tests use [None]. */
interface Actions {
    fun requestMedia() {}
    fun openFiles() {}
    fun edit(targets: List<MediaItem>, edit: MetaEdit) {}
    /** A different edit per file (GPX). */
    fun editEach(edits: List<Pair<MediaItem, MetaEdit>>) {}
    fun copyLocation(p: GeoPoint) {}
    fun pasteLocation(targets: List<MediaItem>) {}
    fun share(items: List<MediaItem>, everything: Boolean) {}
    fun openMap(p: GeoPoint) {}
    fun undo(e: HistoryEntry) {}
    fun checkUpdates() {}
    fun setLanguage(tag: String) {}
    fun requestManageMedia() {}
    fun requestLocation(after: () -> Unit) { after() }
    fun pickGpx() {}
    fun exportTags(item: MediaItem, json: Boolean) {}
    fun refresh() {}
    fun toast(text: String) {}

    object None : Actions
}
