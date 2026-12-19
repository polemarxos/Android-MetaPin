package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.leU16
import com.polemarxos.metapin.core.io.leU32

object Webp {
    private val EXIF_HDR = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private const val F_ICC = 0x20; private const val F_ALPHA = 0x10; private const val F_EXIF = 0x08
    private const val F_XMP = 0x04; private const val F_ANIM = 0x02

    class Chunk(val type: String, val pos: Long, val len: Long) {
        val dataPos get() = pos + 8
        val total get() = 8 + len + (len and 1)
    }

    fun chunks(d: Data): List<Chunk> {
        val h = d.readUpTo(0, 12)
        if (h.size < 12 || h.ascii(0, 4) != "RIFF" || h.ascii(8, 4) != "WEBP") throw BadFileException("Not a WebP")
        val end = minOf(d.size, 8 + leU32(h, 4))
        val out = ArrayList<Chunk>()
        var p = 12L
        while (p + 8 <= end) {
            val ch = d.readFully(p, 8)
            val len = leU32(ch, 4)
            if (p + 8 + len > d.size) throw BadFileException("Damaged WebP")
            val c = Chunk(ch.ascii(0, 4), p, len)
            out += c
            p += c.total
        }
        return out
    }

    private fun data(d: Data, c: Chunk): ByteArray {
        if (c.len > 64L * 1024 * 1024) throw BadFileException("WebP chunk too large")
        return d.readFully(c.dataPos, c.len.toInt())
    }

    fun exif(d: Data, cs: List<Chunk> = chunks(d)): ByteArray? = cs.firstOrNull { it.type == "EXIF" }?.let {
        val b = data(d, it)
        if (b.size >= 6 && b.copyOf(6).contentEquals(EXIF_HDR)) b.copyOfRange(6, b.size) else b
    }

    fun xmp(d: Data, cs: List<Chunk> = chunks(d)): String? = cs.firstOrNull { it.type == "XMP " }?.let { String(data(d, it), Charsets.UTF_8) }

    /** Some writers put "Exif\0\0" before the TIFF data (and count offsets from there): keep it that way. */
    private fun exifPrefixed(d: Data, cs: List<Chunk>) = cs.firstOrNull { it.type == "EXIF" }?.let {
        d.readUpTo(it.dataPos, 6).contentEquals(EXIF_HDR)
    } ?: false

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        o.write(type.toByteArray(Charsets.ISO_8859_1))
        val l = data.size.toLong()
        o.write(byteArrayOf(l.toByte(), (l shr 8).toByte(), (l shr 16).toByte(), (l shr 24).toByte()))
        o.write(data)
        if (data.size % 2 == 1) o.write(0)
        return o.toByteArray()
    }

    /** Canvas size and alpha of a simple (VP8 / VP8L) WebP, to build the extended header. */
    private fun canvas(d: Data, c: Chunk): Triple<Int, Int, Boolean> {
        val b = d.readFully(c.dataPos, minOf(c.len, 30).toInt())
        return if (c.type == "VP8 ") {
            if (b.size < 10 || (b[3].toInt() and 0xFF) != 0x9D || (b[4].toInt() and 0xFF) != 0x01 || (b[5].toInt() and 0xFF) != 0x2A)
                throw BadFileException("Damaged WebP")
            Triple(leU16(b, 6) and 0x3FFF, leU16(b, 8) and 0x3FFF, false)
        } else {
            if (b.size < 5 || (b[0].toInt() and 0xFF) != 0x2F) throw BadFileException("Damaged WebP")
            val bits = leU32(b, 1)
            Triple(((bits and 0x3FFF) + 1).toInt(), (((bits shr 14) and 0x3FFF) + 1).toInt(), (bits shr 28) and 1L == 1L)
        }
    }

    fun apply(src: Data, edit: MetaEdit, out: Data): Boolean {
        val cs = chunks(src)
        val newExif = ExifBlock.edit(exif(src, cs), edit)
        val newXmp = ExifBlock.xmp(xmp(src, cs), edit)
        if (newExif == null && newXmp == null) return false

        val exifBytes: ByteArray? = newExif ?: cs.firstOrNull { it.type == "EXIF" }?.let { exif(src, cs) }
        val xmpBytes: ByteArray? = when {
            newXmp != null -> newXmp.toByteArray(Charsets.UTF_8)
            else -> cs.firstOrNull { it.type == "XMP " }?.let { data(src, it) }
        }
        val hasExif = exifBytes != null && exifBytes.isNotEmpty()
        val hasXmp = xmpBytes != null && xmpBytes.isNotEmpty()

        val vp8x = cs.firstOrNull { it.type == "VP8X" }
        val header: ByteArray? = if (vp8x != null) {
            val h = data(src, vp8x)
            var f = h[0].toInt() and 0xFF
            f = if (hasExif) f or F_EXIF else f and F_EXIF.inv()
            f = if (hasXmp) f or F_XMP else f and F_XMP.inv()
            h[0] = f.toByte()
            h
        } else if (hasExif || hasXmp) {
            val img = cs.firstOrNull { it.type == "VP8 " || it.type == "VP8L" } ?: throw BadFileException("Damaged WebP")
            val (w, ht, alpha) = canvas(src, img)
            var f = 0
            if (hasExif) f = f or F_EXIF
            if (hasXmp) f = f or F_XMP
            if (alpha) f = f or F_ALPHA
            if (cs.any { it.type == "ICCP" }) f = f or F_ICC
            if (cs.any { it.type == "ANIM" }) f = f or F_ANIM
            val wm = w - 1; val hm = ht - 1
            byteArrayOf(f.toByte(), 0, 0, 0, wm.toByte(), (wm shr 8).toByte(), (wm shr 16).toByte(), hm.toByte(), (hm shr 8).toByte(), (hm shr 16).toByte())
        } else null

        out.truncate(0)
        out.writeAt(0, "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1))
        if (header != null) out.append(chunk("VP8X", header))
        for (c in cs) {
            if (c.type == "VP8X" || c.type == "EXIF" || c.type == "XMP ") continue
            out.copyFrom(src, c.pos, out.size, c.total)
        }
        if (hasExif) out.append(chunk("EXIF", if (exifPrefixed(src, cs)) EXIF_HDR + exifBytes!! else exifBytes!!))
        if (hasXmp) out.append(chunk("XMP ", xmpBytes!!))
        val riff = out.size - 8
        out.writeAt(4, byteArrayOf(riff.toByte(), (riff shr 8).toByte(), (riff shr 16).toByte(), (riff shr 24).toByte()))
        return true
    }
}
