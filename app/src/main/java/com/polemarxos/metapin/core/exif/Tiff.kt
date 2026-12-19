package com.polemarxos.metapin.core.exif

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Endian

object T {
    const val BYTE = 1; const val ASCII = 2; const val SHORT = 3; const val LONG = 4; const val RATIONAL = 5
    const val UNDEFINED = 7; const val SLONG = 9; const val SRATIONAL = 10; const val IFD = 13

    // IFD0
    const val DESCRIPTION = 0x010E; const val MAKE = 0x010F; const val MODEL = 0x0110; const val ORIENTATION = 0x0112
    const val SOFTWARE = 0x0131; const val DATETIME = 0x0132; const val ARTIST = 0x013B; const val HOST = 0x013C
    const val XMP = 0x02BC; const val COPYRIGHT = 0x8298; const val IPTC = 0x83BB; const val PHOTOSHOP = 0x8649
    const val EXIF_IFD = 0x8769; const val GPS_IFD = 0x8825
    const val XP_TITLE = 0x9C9B; const val XP_COMMENT = 0x9C9C; const val XP_AUTHOR = 0x9C9D
    const val XP_KEYWORDS = 0x9C9E; const val XP_SUBJECT = 0x9C9F
    const val DNG_VERSION = 0xC612; const val DNG_PRIVATE = 0xC634
    const val THUMB_OFFSET = 0x0201; const val THUMB_LENGTH = 0x0202

    // Exif IFD
    const val EXPOSURE = 0x829A; const val FNUMBER = 0x829D; const val ISO = 0x8827
    const val DATE_ORIGINAL = 0x9003; const val DATE_DIGITIZED = 0x9004
    const val OFFSET_TIME = 0x9010; const val OFFSET_ORIGINAL = 0x9011; const val OFFSET_DIGITIZED = 0x9012
    const val FOCAL = 0x920A; const val MAKER_NOTE = 0x927C; const val USER_COMMENT = 0x9286
    const val PIXEL_X = 0xA002; const val PIXEL_Y = 0xA003; const val INTEROP_IFD = 0xA005
    const val OWNER = 0xA430; const val BODY_SERIAL = 0xA431; const val LENS_MAKE = 0xA433; const val LENS_MODEL = 0xA434
    const val LENS_SERIAL = 0xA435; const val IMAGE_UNIQUE_ID = 0xA420

    // GPS IFD
    const val GPS_VERSION = 0; const val GPS_LAT_REF = 1; const val GPS_LAT = 2; const val GPS_LON_REF = 3; const val GPS_LON = 4
    const val GPS_ALT_REF = 5; const val GPS_ALT = 6; const val GPS_TIME = 7; const val GPS_DIR_REF = 16; const val GPS_DIR = 17
    const val GPS_DATUM = 18; const val GPS_DATE = 29

    private val sizes = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 4, 0, 0, 8, 8, 8)
    fun size(type: Int) = if (type in sizes.indices) sizes[type] else 0
}

/** One 12-byte IFD entry as found in the file. [raw] is the 4-byte value/offset field. */
class Entry(val tag: Int, val type: Int, val count: Long, val raw: ByteArray, val entryPos: Long) {
    val byteSize: Long get() = T.size(type).toLong() * count
    val inline: Boolean get() = byteSize <= 4
}

class Ifd(val pos: Long, val entries: List<Entry>, val next: Long) {
    fun has(tag: Int) = entries.any { it.tag == tag }
    operator fun get(tag: Int) = entries.firstOrNull { it.tag == tag }
    val tableSize: Long get() = 2L + 12L * entries.size + 4
}

/** A parsed TIFF structure (EXIF block, TIFF or DNG file). Offsets are relative to the start of [d]. */
class Tiff(val d: Data, val e: Endian, val ifd0Pos: Long, val ifd0: Ifd) {
    val exif: Ifd? by lazy { sub(ifd0, T.EXIF_IFD) }
    val gps: Ifd? by lazy { sub(ifd0, T.GPS_IFD) }
    val interop: Ifd? by lazy { exif?.let { sub(it, T.INTEROP_IFD) } }
    val ifd1: Ifd? by lazy { if (ifd0.next in 8 until d.size) runCatching { readIfd(d, e, ifd0.next) }.getOrNull() else null }

    private fun sub(parent: Ifd, tag: Int): Ifd? {
        val ent = parent[tag] ?: return null
        val off = e.u32(ent.raw, 0)
        if (off < 8 || off >= d.size) return null
        return runCatching { readIfd(d, e, off) }.getOrNull()
    }

    fun dataOffset(ent: Entry): Long = e.u32(ent.raw, 0)

    /** The entry's value bytes (from the entry itself or from where it points). */
    fun value(ent: Entry): ByteArray {
        val n = ent.byteSize
        if (n <= 4) return ent.raw.copyOf(n.toInt())
        if (n > 16 * 1024 * 1024) throw BadFileException("Tag too large")
        val off = dataOffset(ent)
        if (off + n > d.size) throw BadFileException("Tag points outside the file")
        return d.readFully(off, n.toInt())
    }

    fun string(ifd: Ifd?, tag: Int): String? {
        val ent = ifd?.get(tag) ?: return null
        val b = runCatching { value(ent) }.getOrNull() ?: return null
        var end = b.size
        while (end > 0 && (b[end - 1].toInt() == 0 || b[end - 1].toInt() == 0x20)) end--
        if (end == 0) return null
        val bytes = b.copyOf(end)
        val nul = bytes.indexOf(0)
        val use = if (nul >= 0) bytes.copyOf(nul) else bytes
        return decodeText(use).trim().ifEmpty { null }
    }

    /** UCS-2 little endian text of the Windows XP tags. */
    fun xpString(ifd: Ifd?, tag: Int): String? {
        val ent = ifd?.get(tag) ?: return null
        val b = runCatching { value(ent) }.getOrNull() ?: return null
        return String(b, Charsets.UTF_16LE).trimEnd('\u0000').trim().ifEmpty { null }
    }

    fun rationals(ifd: Ifd?, tag: Int): DoubleArray? {
        val ent = ifd?.get(tag) ?: return null
        if (ent.type != T.RATIONAL && ent.type != T.SRATIONAL) return null
        val b = runCatching { value(ent) }.getOrNull() ?: return null
        return DoubleArray(ent.count.toInt()) { i ->
            val num = e.u32(b, i * 8)
            val den = e.u32(b, i * 8 + 4)
            val n = if (ent.type == T.SRATIONAL) num.toInt().toDouble() else num.toDouble()
            val dd = if (ent.type == T.SRATIONAL) den.toInt().toDouble() else den.toDouble()
            if (dd == 0.0) Double.NaN else n / dd
        }
    }

    fun int(ifd: Ifd?, tag: Int): Long? {
        val ent = ifd?.get(tag) ?: return null
        val b = runCatching { value(ent) }.getOrNull() ?: return null
        if (b.isEmpty()) return null
        return when (ent.type) {
            T.BYTE, T.UNDEFINED -> (b[0].toLong() and 0xFF)
            T.SHORT -> e.u16(b, 0).toLong()
            T.LONG, T.IFD -> e.u32(b, 0)
            T.SLONG -> e.u32(b, 0).toInt().toLong()
            8 -> e.u16(b, 0).toShort().toLong()
            else -> null
        }
    }

    companion object {
        fun parse(d: Data): Tiff {
            val h = d.readUpTo(0, 8)
            if (h.size < 8) throw BadFileException("No TIFF header")
            val e = when {
                h[0] == 'I'.code.toByte() && h[1] == 'I'.code.toByte() -> Endian.LE
                h[0] == 'M'.code.toByte() && h[1] == 'M'.code.toByte() -> Endian.BE
                else -> throw BadFileException("No TIFF header")
            }
            val magic = e.u16(h, 2)
            if (magic != 42) throw BadFileException("Not a TIFF (BigTIFF and others are not supported)")
            val off = e.u32(h, 4)
            if (off < 8 || off >= d.size) throw BadFileException("Bad first IFD")
            return Tiff(d, e, off, readIfd(d, e, off))
        }

        fun readIfd(d: Data, e: Endian, pos: Long): Ifd {
            val cb = d.readFully(pos, 2)
            val n = e.u16(cb, 0)
            if (n > 2000) throw BadFileException("Too many tags")
            val table = d.readUpTo(pos + 2, 12 * n + 4)
            val count = minOf(n, table.size / 12)
            val list = ArrayList<Entry>(count)
            for (i in 0 until count) {
                val o = i * 12
                list += Entry(e.u16(table, o), e.u16(table, o + 2), e.u32(table, o + 4), table.copyOfRange(o + 8, o + 12), pos + 2 + o)
            }
            val next = if (table.size >= 12 * n + 4) e.u32(table, 12 * n) else 0
            return Ifd(pos, list, next)
        }
    }
}

/** EXIF text is ASCII by the book, UTF-8 in practice; fall back to Latin-1 for old files. */
fun decodeText(b: ByteArray): String {
    val dec = Charsets.UTF_8.newDecoder()
    return try {
        dec.decode(java.nio.ByteBuffer.wrap(b)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
        String(b, Charsets.ISO_8859_1)
    }
}
