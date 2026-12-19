package com.polemarxos.metapin.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.DateChange
import com.polemarxos.metapin.core.Detect
import com.polemarxos.metapin.core.Format
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.core.MetaWriter
import com.polemarxos.metapin.core.NotWritableException
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.FileData
import com.polemarxos.metapin.core.io.copyAll
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.HistoryEntry
import com.polemarxos.metapin.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.ZoneId

/** What happened to one file. */
data class EditResult(
    val item: MediaItem,
    val status: Status,
    val detail: String? = null,
    /** The file that holds the new data (the original, or the copy). */
    val output: MediaItem? = null,
) {
    enum class Status { CHANGED, SAME, COPIED, NOT_SUPPORTED, FAILED }
    val ok get() = status == Status.CHANGED || status == Status.SAME || status == Status.COPIED
}

/** Applies edits to files: backup, write (in place or as a copy), history, location index. */
object Editor {
    fun describe(e: MetaEdit): String {
        val parts = ArrayList<String>()
        when (val g = e.gps) {
            is GpsChange.Set -> parts += "location ${com.polemarxos.metapin.core.Coords.format(g.point)}"
            GpsChange.Remove -> parts += "location removed"
            else -> {}
        }
        when (val d = e.date) {
            is DateChange.Set -> parts += "date ${d.time}"
            is DateChange.Shift -> parts += "time shift ${d.seconds}s"
            else -> {}
        }
        if (e.text.isNotEmpty()) parts += "info " + e.text.keys.joinToString { it.name.lowercase() }
        if (e.stripAll) parts += "all metadata removed"
        return parts.joinToString(", ")
    }

    fun action(e: MetaEdit): String = when {
        e.stripAll -> "STRIP"
        e.gps is GpsChange.Remove -> "NOGPS"
        e.gps is GpsChange.Set -> "GPS"
        e.date !is DateChange.Keep -> "DATE"
        e.text.isNotEmpty() -> "TEXT"
        else -> "EDIT"
    }

    /** Scratch files for formats that are rebuilt (JPEG, PNG, WebP, HEIF); deleted when closed. */
    private class TempData(private val f: File) : Data {
        private val inner = FileData(f)
        override val size get() = inner.size
        override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int) = inner.readAt(pos, buf, off, len)
        override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) = inner.writeAt(pos, buf, off, len)
        override fun truncate(newSize: Long) = inner.truncate(newSize)
        override fun close() { inner.close(); f.delete() }
    }

    private fun tempFactory(c: Context): () -> Data = {
        val dir = File(c.cacheDir, "edit").apply { mkdirs() }
        TempData(File.createTempFile("edit", ".tmp", dir))
    }

    fun format(c: Context, item: MediaItem): Format = runCatching { MediaRepo.openRead(c, item).use { Detect.format(it, item.name) } }
        .getOrDefault(Format.UNKNOWN)

    /**
     * Edits one file. [asCopy] writes a new file next to the original instead (also used when the
     * original can't be written). Runs on the IO dispatcher.
     */
    suspend fun apply(c: Context, item: MediaItem, edit: MetaEdit, asCopy: Boolean): EditResult = withContext(Dispatchers.IO) {
        val format = format(c, item)
        if (!format.writable) return@withContext EditResult(item, EditResult.Status.NOT_SUPPORTED, format.label)
        val onlyText = edit.text.isNotEmpty() && edit.gps is GpsChange.Keep && edit.date is DateChange.Keep && !edit.stripAll
        if (onlyText && !format.supportsText) return@withContext EditResult(item, EditResult.Status.FAILED, c.getString(com.polemarxos.metapin.R.string.err_no_text))
        try {
            var target = item
            var copied = false
            if (asCopy || !canWrite(c, item)) {
                target = createCopy(c, item, format)
                copied = true
            }
            val s = Prefs.value
            val size = item.size.takeIf { it > 0 } ?: MediaRepo.openRead(c, item).use { it.size }
            var backup: File? = null
            if (!copied && s.backups && size <= s.backupMaxMb * 1024L * 1024L) {
                History.init(c)
                backup = File(History.backupDir(), "${System.currentTimeMillis()}-${item.key.hashCode().toUInt()}.bak")
                MediaRepo.openRead(c, item).use { src -> FileData(backup).use { dst -> dst.copyFrom(src, 0, 0, src.size); dst.truncate(src.size) } }
            }
            val changed = try {
                try {
                    writeFile(c, target, format, edit)
                } catch (e: SecurityException) {
                    if (copied) throw e
                    // Android won't let MetaPin change this file: keep the original and save the result as a copy.
                    backup?.delete(); backup = null
                    target = createCopy(c, item, format)
                    copied = true
                    writeFile(c, target, format, edit)
                }
            } catch (e: Exception) {
                backup?.delete()
                if (copied) runCatching { c.contentResolver.delete(target.uri, null, null) }
                throw e
            }
            if (!changed) {
                // Nothing new: no backup, and no copy that is the same as the original.
                backup?.delete()
                if (copied) runCatching { c.contentResolver.delete(target.uri, null, null) }
                return@withContext EditResult(item, EditResult.Status.SAME, output = item)
            }
            if (copied) finishCopy(c, target)
            rescan(c, target)
            val out = MediaRepo.reload(c, target)
            MediaRepo.invalidate(item)
            // Keep the photo map up to date.
            runCatching {
                MediaRepo.openRead(c, out).use { d -> MetaReader.summary(d, out.name, light = true).gps }
            }.getOrNull().let { g -> if (out.inGallery) GeoIndex.put(out, g?.let { GeoIndex.Loc(it.lat, it.lon) }) }
            History.add(HistoryEntry(
                id = System.nanoTime(), time = System.currentTimeMillis(), name = out.name, uri = out.uri.toString(),
                action = action(edit), detail = describe(edit), backup = backup?.name, size = size, copy = copied,
            ))
            EditResult(item, if (copied) EditResult.Status.COPIED else EditResult.Status.CHANGED, output = out)
        } catch (e: NotWritableException) {
            EditResult(item, EditResult.Status.NOT_SUPPORTED, e.message)
        } catch (e: BadFileException) {
            EditResult(item, EditResult.Status.FAILED, e.message)
        } catch (e: SecurityException) {
            EditResult(item, EditResult.Status.FAILED, c.getString(com.polemarxos.metapin.R.string.err_permission))
        } catch (e: Exception) {
            EditResult(item, EditResult.Status.FAILED, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Changes the file in place when Android allows writing through the original URI. Otherwise the file is
     * read (with its real location) into a private copy, edited there, and the result is written over the original.
     */
    private fun writeFile(c: Context, target: MediaItem, format: Format, edit: MetaEdit): Boolean {
        val direct = try { MediaRepo.openWrite(c, target) } catch (e: SecurityException) { null } catch (e: UnsupportedOperationException) { null }
            catch (e: IllegalArgumentException) { null }
        if (direct != null && direct.seekable()) {
            return direct.use { d -> MetaWriter.apply(d, format, edit, tempFactory(c), ZoneId.systemDefault()) }
        }
        direct?.close()
        val dir = File(c.cacheDir, "edit").apply { mkdirs() }
        val work = File.createTempFile("work", ".tmp", dir)
        try {
            MediaRepo.openRead(c, target).use { src -> FileData(work).use { dst -> dst.copyFrom(src, 0, 0, src.size); dst.truncate(src.size) } }
            val changed = FileData(work).use { d -> MetaWriter.apply(d, format, edit, tempFactory(c), ZoneId.systemDefault()) }
            if (!changed) return false
            val out = try { MediaRepo.openWritePlain(c, target) } catch (e: SecurityException) {
                throw SecurityException(c.getString(com.polemarxos.metapin.R.string.err_permission))
            }
            out.use { d -> FileData(work, false).use { w -> copyAll(w, d) } }
            return true
        } finally {
            work.delete()
        }
    }

    /** Gallery files can be written once the user allowed it; other files only if the app that shared them allows writing. */
    fun canWrite(c: Context, item: MediaItem): Boolean {
        if (item.inGallery) return true
        return runCatching { c.contentResolver.openFileDescriptor(item.uri, "rw")?.use { FdData(it.dup()).use { d -> d.seekable() } } ?: false }
            .getOrDefault(false)
    }

    /** A new gallery file next to the original ("name_MetaPin.jpg"), with the original's bytes. */
    private fun createCopy(c: Context, item: MediaItem, format: Format): MediaItem {
        val video = format.isVideo
        val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val base = item.name.substringBeforeLast('.')
        val ext = item.name.substringAfterLast('.', "").ifEmpty { format.label.lowercase().substringBefore(' ') }
        val okRoots = if (video) listOf("DCIM/", "Movies/") else listOf("DCIM/", "Pictures/")
        val rel = item.relPath?.takeIf { p -> okRoots.any { p.startsWith(it) } } ?: if (video) "Movies/MetaPin/" else "Pictures/MetaPin/"
        val mime = item.mime.takeIf { it.contains('/') && !it.endsWith("*") && it != "application/octet-stream" } ?: format.mime
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${base}_MetaPin.$ext")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = c.contentResolver.insert(collection, values) ?: throw IOException("Can't create a copy")
        try {
            MediaRepo.openRead(c, item).use { src ->
                c.contentResolver.openFileDescriptor(uri, "rw")!!.use { pfd ->
                    FdData(pfd.dup()).use { dst -> dst.copyFrom(src, 0, 0, src.size); dst.truncate(src.size) }
                }
            }
        } catch (e: Exception) {
            runCatching { c.contentResolver.delete(uri, null, null) }
            throw e
        }
        val id = android.content.ContentUris.parseId(uri)
        return MediaItem(uri, "${base}_MetaPin.$ext", mime, item.size, video, id, relPath = rel)
    }

    private fun finishCopy(c: Context, item: MediaItem) {
        c.contentResolver.update(item.uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    /** Asks the media scanner to read the file again (new date taken, location columns). */
    fun rescan(c: Context, item: MediaItem) {
        if (!item.inGallery) return
        val path = runCatching {
            c.contentResolver.query(item.uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) cur.getString(0) else null
            }
        }.getOrNull() ?: return
        MediaScannerConnection.scanFile(c, arrayOf(path), arrayOf(item.mime), null)
    }

    /** Puts the original back from the backup of a history entry. */
    suspend fun undo(c: Context, e: HistoryEntry): Boolean = withContext(Dispatchers.IO) {
        val backup = History.backupFile(e) ?: return@withContext false
        val item = MediaRepo.describe(c, Uri.parse(e.uri)) ?: return@withContext false
        val out = try { MediaRepo.openWrite(c, item) } catch (e: Exception) { MediaRepo.openWritePlain(c, item) }
        out.use { d -> FileData(backup, false).use { src -> d.copyFrom(src, 0, 0, src.size); d.truncate(src.size) } }
        rescan(c, item)
        MediaRepo.invalidate(item)
        runCatching { MediaRepo.openRead(c, item).use { d -> MetaReader.summary(d, item.name).gps } }.getOrNull()
            .let { g -> if (item.inGallery) GeoIndex.put(MediaRepo.reload(c, item), g?.let { GeoIndex.Loc(it.lat, it.lon) }) }
        History.markUndone(e.id)
        History.deleteBackup(e.id)
        true
    }

    /** A cleaned copy in the cache for sharing (location only, or everything). */
    suspend fun cleanCopy(c: Context, item: MediaItem, everything: Boolean): File? = withContext(Dispatchers.IO) {
        val dir = File(c.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, item.name)
        var n = 1
        var out = f
        while (out.exists()) out = File(dir, f.nameWithoutExtension + "-" + n++ + "." + f.extension)
        MediaRepo.openRead(c, item).use { src -> FileData(out).use { dst -> dst.copyFrom(src, 0, 0, src.size); dst.truncate(src.size) } }
        val format = FileData(out, false).use { Detect.format(it, item.name) }
        if (!format.writable) { out.delete(); return@withContext null }
        FileData(out).use { d -> MetaWriter.apply(d, format, if (everything) MetaEdit(stripAll = true) else MetaEdit(gps = GpsChange.Remove), tempFactory(c)) }
        out
    }
}
