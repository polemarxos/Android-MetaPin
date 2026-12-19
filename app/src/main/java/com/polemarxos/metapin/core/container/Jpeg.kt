package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Out
import com.polemarxos.metapin.core.io.SubData
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.beU16

object Jpeg {
    private val EXIF = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private val XMP = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
    private val XMP_EXT = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.ISO_8859_1)
    private const val MAX_SEG = 65533

    class Seg(val marker: Int, var payload: ByteArray)

    class Parsed(val segs: MutableList<Seg>, val scanStart: Long)

    fun parse(d: Data): Parsed {
        val h = d.readUpTo(0, 2)
        if (h.size < 2 || (h[0].toInt() and 0xFF) != 0xFF || (h[1].toInt() and 0xFF) != 0xD8) throw BadFileException("Not a JPEG")
        val segs = ArrayList<Seg>()
        var p = 2L
        while (true) {
            var b = d.readFully(p, 2)
            if ((b[0].toInt() and 0xFF) != 0xFF) throw BadFileException("Damaged JPEG")
            while ((b[1].toInt() and 0xFF) == 0xFF) { p++; b = d.readFully(p, 2) }
            val m = b[1].toInt() and 0xFF
            if (m == 0xDA || m == 0xD9) return Parsed(segs, p)
            if (m in 0xD0..0xD7 || m == 0x01) { segs += Seg(m, ByteArray(0)); p += 2; continue }
            val len = beU16(d.readFully(p + 2, 2), 0)
            if (len < 2) throw BadFileException("Damaged JPEG")
            segs += Seg(m, d.readFully(p + 4, len - 2))
            p += 2 + len
            if (segs.size > 2000) throw BadFileException("Damaged JPEG")
        }
    }

    private fun Seg.startsWith(prefix: ByteArray) = payload.size >= prefix.size && payload.copyOf(prefix.size).contentEquals(prefix)
    fun exifSeg(p: Parsed) = p.segs.firstOrNull { it.marker == 0xE1 && it.startsWith(EXIF) }
    fun xmpSeg(p: Parsed) = p.segs.firstOrNull { it.marker == 0xE1 && it.startsWith(XMP) }

    fun exif(p: Parsed): ByteArray? = exifSeg(p)?.payload?.let { it.copyOfRange(EXIF.size, it.size) }
    fun xmp(p: Parsed): String? = xmpSeg(p)?.payload?.let { String(it, XMP.size, it.size - XMP.size, Charsets.UTF_8) }

    /** Writes the edited file into [out]. Returns false (and writes nothing) when nothing changes. */
    fun apply(src: Data, edit: MetaEdit, out: Data): Boolean {
        val p = parse(src)
        var changed = false

        val oldExif = exif(p)
        ExifBlock.edit(oldExif, edit, MAX_SEG - EXIF.size)?.let { nb ->
            changed = true
            val seg = exifSeg(p)
            if (nb.isEmpty()) { p.segs.remove(seg) } else {
                if (nb.size + EXIF.size > MAX_SEG) throw BadFileException("The EXIF data would be larger than 64 KB, the most a JPEG can hold")
                val payload = EXIF + nb
                if (seg != null) seg.payload = payload else {
                    val at = if (p.segs.firstOrNull()?.marker == 0xE0) 1 else 0
                    p.segs.add(at, Seg(0xE1, payload))
                }
            }
        }

        ExifBlock.xmp(xmp(p), edit)?.let { nx ->
            changed = true
            val seg = xmpSeg(p)!!
            if (nx.isEmpty()) p.segs.remove(seg) else {
                val payload = XMP + nx.toByteArray(Charsets.UTF_8)
                if (payload.size > MAX_SEG) throw BadFileException("XMP too large")
                seg.payload = payload
            }
        }

        if (edit.stripAll) {
            val before = p.segs.size
            p.segs.removeAll {
                (it.marker == 0xE1 && it.startsWith(XMP_EXT)) || it.marker == 0xED || it.marker == 0xFE ||
                    (it.marker == 0xEC && it.payload.size >= 5 && it.payload.ascii(0, 5) == "Ducky")
            }
            if (p.segs.size != before) changed = true
        }

        val trailerChange = edit.gps != GpsChange.Keep || edit.stripAll
        val video = if (trailerChange) findTrailerVideo(src, p.scanStart) else null
        if (!changed && video == null) return false

        // SOI, segments, then everything from the first scan to the end unchanged.
        out.truncate(0)
        val o = Out().u16(0xFFD8)
        for (s in p.segs) {
            o.u8(0xFF).u8(s.marker)
            if (!(s.marker in 0xD0..0xD7 || s.marker == 0x01)) o.u16(s.payload.size + 2).bytes(s.payload)
        }
        val head = o.toBytes()
        out.writeAt(0, head)
        out.copyFrom(src, p.scanStart, head.size.toLong(), src.size - p.scanStart)

        var videoChanged = false
        if (video != null) {
            val shift = head.size - p.scanStart
            val point = (edit.gps as? GpsChange.Set)?.point
            val sub = SubData(out, video + shift, out.size - video - shift)
            videoChanged = Mp4.patchLocationInPlace(sub, if (edit.stripAll) null else point)
        }
        return changed || videoChanged
    }

    /** Start of an MP4 appended after the picture (motion photos), or null. */
    fun findTrailerVideo(d: Data, from: Long): Long? {
        val size = d.size
        if (size - from < 64) return null
        val pat = "ftyp".toByteArray()
        val buf = ByteArray(1 shl 20)
        var pos = from
        while (pos < size) {
            val n = minOf(buf.size.toLong(), size - pos).toInt()
            val got = d.readAt(pos, buf, 0, n)
            if (got <= 0) break
            var i = 4
            while (i <= got - 4) {
                if (buf[i] == pat[0] && buf[i + 1] == pat[1] && buf[i + 2] == pat[2] && buf[i + 3] == pat[3]) {
                    val start = pos + i - 4
                    val boxSize = com.polemarxos.metapin.core.io.beU32(buf, i - 4)
                    if (boxSize in 16..64 && start > from) {
                        val sub = SubData(d, start, size - start)
                        val ok = runCatching { Iso.boxes(sub).any { it.type == "moov" } }.getOrDefault(false)
                        if (ok) return start
                    }
                }
                i++
            }
            if (got < n || pos + got >= size) break
            pos += got - 8
        }
        return null
    }
}
