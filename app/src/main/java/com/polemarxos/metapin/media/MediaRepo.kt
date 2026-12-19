package com.polemarxos.metapin.media

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A photo or video, from the gallery or opened from elsewhere. */
data class MediaItem(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val isVideo: Boolean,
    /** MediaStore id, or -1 for files that are not in the gallery. */
    val id: Long = -1,
    val modified: Long = 0,
    val taken: Long? = null,
    val bucket: String? = null,
    val relPath: String? = null,
    val durationMs: Long? = null,
) {
    val inGallery get() = id >= 0
    val key get() = if (id >= 0) "m$id" else uri.toString()
}

data class Album(val name: String, val count: Int)

object MediaRepo {
    private val thumbs = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun canRead(c: Context): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        granted(c, Manifest.permission.READ_MEDIA_IMAGES) || granted(c, Manifest.permission.READ_MEDIA_VIDEO) ||
            (Build.VERSION.SDK_INT >= 34 && granted(c, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    } else granted(c, Manifest.permission.READ_EXTERNAL_STORAGE)

    /** Android 14+: the user allowed only some photos. */
    fun partial(c: Context): Boolean = Build.VERSION.SDK_INT >= 34 &&
        !granted(c, Manifest.permission.READ_MEDIA_IMAGES) && granted(c, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    fun canReadLocation(c: Context) = granted(c, Manifest.permission.ACCESS_MEDIA_LOCATION)

    fun canManageMedia(c: Context) = Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(c)

    private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun readPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.ACCESS_MEDIA_LOCATION)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    suspend fun load(c: Context): List<MediaItem> = withContext(Dispatchers.IO) {
        if (!canRead(c)) return@withContext emptyList()
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DURATION, MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
        val out = ArrayList<MediaItem>()
        c.contentResolver.query(uri, cols, sel, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cur ->
            while (cur.moveToNext()) out += item(cur)
        }
        // Newest first by when it was taken (falls back to when the file changed).
        out.sortedByDescending { it.taken ?: (it.modified * 1000) }
    }

    private fun item(cur: Cursor): MediaItem {
        val id = cur.getLong(0)
        val video = cur.getInt(9) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return MediaItem(
            uri = ContentUris.withAppendedId(base, id),
            name = cur.getString(1) ?: "?",
            mime = cur.getString(2) ?: if (video) "video/*" else "image/*",
            size = cur.getLong(3),
            isVideo = video,
            id = id,
            modified = cur.getLong(4),
            taken = if (cur.isNull(5)) null else cur.getLong(5).takeIf { it > 0 },
            bucket = cur.getString(6),
            relPath = cur.getString(7),
            durationMs = if (cur.isNull(8)) null else cur.getLong(8),
        )
    }

    fun albums(items: List<MediaItem>): List<Album> =
        items.groupBy { it.bucket ?: "" }.map { (k, v) -> Album(k, v.size) }.sortedByDescending { it.count }

    /** One gallery item again (after an edit its dates and size change). */
    suspend fun reload(c: Context, item: MediaItem): MediaItem = withContext(Dispatchers.IO) {
        if (!item.inGallery) return@withContext describe(c, item.uri) ?: item
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DURATION, MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        c.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), cols,
            "${MediaStore.MediaColumns._ID}=?", arrayOf(item.id.toString()), null)?.use { cur ->
            if (cur.moveToFirst()) return@withContext item(cur)
        }
        item
    }

    /** A file someone shared or opened with MetaPin: what is it? Gallery files are matched to their MediaStore entry. */
    suspend fun describe(c: Context, uri: Uri): MediaItem? = withContext(Dispatchers.IO) {
        val r = c.contentResolver
        // Gallery URIs (content://media/...) and documents that are also in the gallery.
        mediaId(c, uri)?.let { (id, video) ->
            val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val m = reload(c, MediaItem(ContentUris.withAppendedId(base, id), "", "", 0, video, id))
            if (m.name.isNotEmpty()) return@withContext m
        }
        var name: String? = null
        var size = -1L
        runCatching {
            r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    name = cur.getString(0)
                    if (!cur.isNull(1)) size = cur.getLong(1)
                }
            }
        }
        if (name == null) name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val mime = r.getType(uri) ?: guessMime(name!!)
        MediaItem(uri, name!!, mime, size, mime.startsWith("video/"))
    }

    private fun mediaId(c: Context, uri: Uri): Pair<Long, Boolean>? {
        // Some gallery apps share "content://…/raw//storage/emulated/0/DCIM/…" or file:// paths: find that file in MediaStore.
        val path = Uri.decode(uri.toString()).let { s -> Regex("(/storage/[^?#]+|/sdcard/[^?#]+)").find(s)?.value }
        if (path != null) runCatching {
            val real = path.replace(Regex("^/sdcard/"), "/storage/emulated/0/")
            c.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                "${MediaStore.MediaColumns.DATA}=?", arrayOf(real), null)?.use { cur ->
                if (cur.moveToFirst()) return cur.getLong(0) to (cur.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
            }
        }
        val u = when {
            uri.authority == MediaStore.AUTHORITY -> uri
            DocumentsContract.isDocumentUri(c, uri) -> runCatching { MediaStore.getMediaUri(c, uri) }.getOrNull()
            else -> null
        } ?: return null
        val id = runCatching { ContentUris.parseId(u) }.getOrNull()?.takeIf { it >= 0 } ?: return null
        val type = runCatching { c.contentResolver.getType(u) }.getOrNull().orEmpty()
        val video = u.toString().contains("/video/") || type.startsWith("video/")
        return id to video
    }

    fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "heic", "heif" -> "image/heif"
        "avif" -> "image/avif"; "dng" -> "image/x-adobe-dng"; "tif", "tiff" -> "image/tiff"; "gif" -> "image/gif"
        "mp4", "m4v" -> "video/mp4"; "mov" -> "video/quicktime"; "3gp" -> "video/3gpp"; "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"; "avi" -> "video/x-msvideo"; "gpx" -> "application/gpx+xml"
        else -> "application/octet-stream"
    }

    /** For reading: the original file with its location (needs ACCESS_MEDIA_LOCATION for gallery files). */
    fun readUri(c: Context, item: MediaItem): Uri =
        if (item.inGallery && canReadLocation(c)) MediaStore.setRequireOriginal(item.uri) else item.uri

    /**
     * The file for reading. Some apps share files through a pipe that can't be read at random positions:
     * those are copied to the cache first (and deleted when closed).
     */
    fun openRead(c: Context, item: MediaItem): com.polemarxos.metapin.core.io.Data {
        val pfd = c.contentResolver.openFileDescriptor(readUri(c, item), "r") ?: throw java.io.IOException("Can't open ${item.name}")
        val fd = FdData(pfd)
        if (fd.seekable()) return fd
        fd.close()
        val dir = java.io.File(c.cacheDir, "read").apply { mkdirs() }
        val f = java.io.File.createTempFile("in", ".tmp", dir)
        c.contentResolver.openInputStream(readUri(c, item))!!.use { input -> f.outputStream().use { input.copyTo(it, 256 * 1024) } }
        return TempRead(f)
    }

    private class TempRead(private val f: java.io.File) : com.polemarxos.metapin.core.io.Data {
        private val inner = com.polemarxos.metapin.core.io.FileData(f, false)
        override val size get() = inner.size
        override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int) = inner.readAt(pos, buf, off, len)
        override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) = throw java.io.IOException("read only")
        override fun truncate(newSize: Long) = throw java.io.IOException("read only")
        override fun close() { inner.close(); f.delete() }
    }

    /** Write access through the "original" URI (reads give the real location). Some Android versions refuse this for files of other apps. */
    fun openWrite(c: Context, item: MediaItem): FdData {
        val pfd = c.contentResolver.openFileDescriptor(readUri(c, item), "rw") ?: throw java.io.IOException("Can't open ${item.name}")
        return FdData(pfd)
    }

    /** Write access through the plain URI. Reads from it may have the location blanked, so only write to it. */
    fun openWritePlain(c: Context, item: MediaItem): FdData {
        val pfd = c.contentResolver.openFileDescriptor(item.uri, "rw") ?: throw java.io.IOException("Can't open ${item.name}")
        return FdData(pfd)
    }

    fun cachedThumb(key: String): Bitmap? = thumbs.get(key)

    suspend fun thumbnail(c: Context, item: MediaItem, px: Int): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${item.key}@${item.modified}@$px"
        thumbs.get(key)?.let { return@withContext it }
        val bmp = runCatching { c.contentResolver.loadThumbnail(item.uri, Size(px, px), null) }.getOrNull()
            ?: (if (item.isVideo) runCatching { videoFrame(c, item.uri, px) }.getOrNull() else null)
            ?: runCatching { decodeFallback(c.contentResolver, item.uri, px) }.getOrNull()
        bmp?.also { thumbs.put(key, it) }
    }

    private fun videoFrame(c: Context, uri: Uri, px: Int): Bitmap? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(c, uri)
            r.getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px)
        } finally { r.release() }
    }

    private fun decodeFallback(r: ContentResolver, uri: Uri, px: Int): Bitmap? {
        val src = android.graphics.ImageDecoder.createSource(r, uri)
        return android.graphics.ImageDecoder.decodeBitmap(src) { d, info, _ ->
            val s = maxOf(info.size.width, info.size.height).toFloat() / px
            if (s > 1) d.setTargetSize((info.size.width / s).toInt().coerceAtLeast(1), (info.size.height / s).toInt().coerceAtLeast(1))
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    fun invalidate(item: MediaItem) {
        thumbs.snapshot().keys.filter { it.startsWith(item.key + "@") }.forEach { thumbs.remove(it) }
    }
}
