package com.polemarxos.metapin.core

import com.polemarxos.metapin.core.container.Heif
import com.polemarxos.metapin.core.container.Iso
import com.polemarxos.metapin.core.container.Jpeg
import com.polemarxos.metapin.core.container.Mp4
import com.polemarxos.metapin.core.container.Png
import com.polemarxos.metapin.core.container.TiffFile
import com.polemarxos.metapin.core.container.Webp
import com.polemarxos.metapin.core.exif.Tiff
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.copyAll
import java.time.ZoneId

object MetaWriter {
    /**
     * Applies [edit] to [file]. Formats that need a full rewrite are built in a scratch file from [temp],
     * checked, and then copied over [file]. Returns false when the file already had those values.
     */
    fun apply(file: Data, format: Format, edit: MetaEdit, temp: () -> Data, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (edit.isEmpty) return false
        return when (format) {
            Format.JPEG -> rewrite(file, temp, format) { s, o -> Jpeg.apply(s, edit, o) }
            Format.PNG -> rewrite(file, temp, format) { s, o -> Png.apply(s, edit, o) }
            Format.WEBP -> rewrite(file, temp, format) { s, o -> Webp.apply(s, edit, o) }
            Format.HEIF, Format.AVIF -> rewrite(file, temp, format) { s, o -> Heif.apply(s, edit, o) }
            Format.TIFF, Format.DNG -> TiffFile.apply(file, edit)
            Format.MP4, Format.MOV, Format.GP3 -> Mp4.apply(file, edit, zone)
            else -> throw NotWritableException(format.label)
        }
    }

    private fun rewrite(file: Data, temp: () -> Data, f: Format, body: (Data, Data) -> Boolean): Boolean {
        temp().use { t ->
            if (!body(file, t)) return false
            verify(t, f)
            copyAll(t, file)
            return true
        }
    }

    /** Re-reads a freshly written file; throws if its structure is broken, before the original is touched. */
    fun verify(d: Data, f: Format) {
        when (f) {
            Format.JPEG -> { val p = Jpeg.parse(d); Jpeg.exif(p)?.let { Tiff.parse(com.polemarxos.metapin.core.io.MemData(it)) } }
            Format.PNG -> { Png.chunks(d).let { require(it.last().type == "IEND") { "PNG end missing" } }; Png.exif(d)?.let { Tiff.parse(com.polemarxos.metapin.core.io.MemData(it)) } }
            Format.WEBP -> Webp.chunks(d)
            Format.HEIF, Format.AVIF -> { Iso.boxes(d); Heif.exif(d)?.let { Tiff.parse(com.polemarxos.metapin.core.io.MemData(it)) } }
            else -> {}
        }
    }
}
