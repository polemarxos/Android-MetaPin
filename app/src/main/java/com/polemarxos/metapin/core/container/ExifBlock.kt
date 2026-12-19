package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.exif.ExifEditor
import com.polemarxos.metapin.core.exif.Xmp
import com.polemarxos.metapin.core.io.MemData

/** Shared steps for formats that keep EXIF and XMP as blocks in memory (JPEG, PNG, WebP, HEIF). */
object ExifBlock {
    /**
     * New EXIF bytes for [old] (raw TIFF, or null when the file has none), or null when nothing changes.
     * An empty array means "remove the EXIF block".
     */
    fun edit(old: ByteArray?, edit: MetaEdit, limit: Int = Int.MAX_VALUE): ByteArray? {
        if (edit.stripAll) {
            val o = old?.let { ExifEditor.orientation(MemData(it)) }
            return if (o != null && o != 1) ExifEditor.minimal(o) else if (old != null) ByteArray(0) else null
        }
        val needs = edit.gps is GpsChange.Set || edit.text.any { it.value.isNotBlank() } ||
            edit.date is com.polemarxos.metapin.core.DateChange.Set
        if (old == null && !needs) return null
        val start = old ?: ExifEditor.minimal(1)
        val m = MemData(start)
        val changed = ExifEditor.apply(m, edit)
        if (m.size <= limit) return if (changed || old == null) m.bytes() else null
        // Too big for the container (JPEG: 64 KB). Give up the small preview picture to make room.
        val m2 = MemData(start)
        ExifEditor.apply(m2, edit, dropThumbnail = true)
        return m2.bytes()
    }

    /** New XMP text, or null when nothing changes. Empty string means "remove". */
    fun xmp(old: String?, edit: MetaEdit): String? {
        old ?: return null
        if (edit.stripAll) {
            // Keep XMP that describes how the file is built (Ultra HDR gain maps, motion photos), minus the private parts.
            return if (structural(old)) stripPrivate(old).takeIf { it != old } else ""
        }
        val nw = when (val g = edit.gps) {
            GpsChange.Keep -> old
            GpsChange.Remove -> Xmp.removeGps(old)
            is GpsChange.Set -> Xmp.setGps(old, g.point)
        }
        return nw.takeIf { it != old }
    }

    fun structural(x: String) = x.contains("Container:Directory") || x.contains("hdrgm:") ||
        x.contains("GCamera:MicroVideo") || x.contains("GCamera:MotionPhoto") || x.contains("OpCamera:MotionPhoto")

    private val privateProps = listOf("dc:creator", "dc:rights", "dc:description", "dc:title", "dc:subject", "xmp:CreatorTool",
        "xmp:CreateDate", "xmp:ModifyDate", "xmp:MetadataDate", "photoshop:DateCreated", "exif:DateTimeOriginal",
        "exif:DateTimeDigitized", "tiff:Make", "tiff:Model", "tiff:Artist", "tiff:Copyright", "tiff:ImageDescription",
        "tiff:DateTime", "aux:[A-Za-z]+", "exifEX:[A-Za-z]+", "xmpMM:[A-Za-z]+", "xmpRights:[A-Za-z]+", "photoshop:Credit",
        "Iptc4xmpCore:[A-Za-z]+")

    fun stripPrivate(xml: String): String {
        var s = Xmp.removeGps(xml)
        for (p in privateProps) {
            s = s.replace(Regex("\\s$p\\s*=\\s*(\"[^\"]*\"|'[^']*')"), "")
            s = s.replace(Regex("<($p)(\\s[^>]*)?>[\\s\\S]*?</\\1>"), "")
            s = s.replace(Regex("<$p(\\s[^>]*)?/>"), "")
        }
        return s
    }
}
