package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Out
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.beU32
import java.util.zip.CRC32
import java.util.zip.Inflater

object Png {
    private val SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val XMP_KEY = "XML:com.adobe.xmp"
    private val EXIF_HDR = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

    class Chunk(val type: String, val pos: Long, val len: Long) {
        val dataPos get() = pos + 8
        val total get() = len + 12
    }

    fun chunks(d: Data): List<Chunk> {
        if (!d.readUpTo(0, 8).contentEquals(SIG)) throw BadFileException("Not a PNG")
        val out = ArrayList<Chunk>()
        var p = 8L
        while (p + 12 <= d.size) {
            val h = d.readFully(p, 8)
            val len = beU32(h, 0)
            val type = h.ascii(4, 4)
            if (p + 12 + len > d.size) throw BadFileException("Damaged PNG")
            out += Chunk(type, p, len)
            p += 12 + len
            if (type == "IEND") break
        }
        return out
    }

    private fun data(d: Data, c: Chunk): ByteArray {
        if (c.len > 64L * 1024 * 1024) throw BadFileException("PNG text chunk too large")
        return d.readFully(c.dataPos, c.len.toInt())
    }

    fun exif(d: Data, cs: List<Chunk> = chunks(d)): ByteArray? = cs.firstOrNull { it.type == "eXIf" }?.let { c ->
        val b = data(d, c)
        if (b.size >= 6 && b.copyOf(6).contentEquals(EXIF_HDR)) b.copyOfRange(6, b.size) else b
    }

    private fun keyword(d: Data, c: Chunk): String? {
        if (c.type != "iTXt" && c.type != "tEXt" && c.type != "zTXt") return null
        val b = d.readUpTo(c.dataPos, minOf(c.len, 80).toInt())
        val nul = b.indexOf(0)
        return if (nul > 0) b.ascii(0, nul) else null
    }

    private fun xmpChunk(d: Data, cs: List<Chunk>) = cs.firstOrNull { it.type == "iTXt" && keyword(d, it) == XMP_KEY }

    fun xmp(d: Data, cs: List<Chunk> = chunks(d)): String? {
        val c = xmpChunk(d, cs) ?: return null
        val b = data(d, c)
        var o = XMP_KEY.length + 1
        val compressed = b[o].toInt() == 1
        o += 2
        while (o < b.size && b[o].toInt() != 0) o++ // language
        o++
        while (o < b.size && b[o].toInt() != 0) o++ // translated keyword
        o++
        val text = b.copyOfRange(minOf(o, b.size), b.size)
        return String(if (compressed) inflate(text) else text, Charsets.UTF_8)
    }

    private fun inflate(b: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(b)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
            out.write(buf, 0, n)
        }
        inf.end()
        return out.toByteArray()
    }

    private fun chunkBytes(type: String, data: ByteArray): ByteArray {
        val crc = CRC32()
        crc.update(type.toByteArray(Charsets.ISO_8859_1)); crc.update(data)
        return Out().u32(data.size.toLong()).ascii(type).bytes(data).u32(crc.value).toBytes()
    }

    private fun xmpChunkBytes(xml: String) = chunkBytes("iTXt",
        Out().ascii(XMP_KEY).u8(0).u8(0).u8(0).u8(0).u8(0).bytes(xml.toByteArray(Charsets.UTF_8)).toBytes())

    fun apply(src: Data, edit: MetaEdit, out: Data): Boolean {
        val cs = chunks(src)
        val exifC = cs.firstOrNull { it.type == "eXIf" }
        val xmpC = xmpChunk(src, cs)
        val prefixed = exifC != null && src.readUpTo(exifC.dataPos, 6).contentEquals(EXIF_HDR)
        val newExif = ExifBlock.edit(exif(src, cs), edit)?.let { if (prefixed && it.isNotEmpty()) EXIF_HDR + it else it }
        val newXmp = ExifBlock.xmp(xmp(src, cs), edit)
        // ImageMagick keeps a copy of EXIF as hex text; it would bring the old data back.
        val drop = HashSet<Chunk>()
        for (c in cs) {
            val kw = keyword(src, c) ?: continue
            if (edit.stripAll && c != xmpC) drop += c
            else if ((edit.gps != GpsChange.Keep || edit.date != com.polemarxos.metapin.core.DateChange.Keep) &&
                kw.startsWith("Raw profile type", ignoreCase = true) &&
                (kw.endsWith("exif", true) || kw.endsWith("APP1", true) || kw.endsWith("xmp", true))) drop += c
        }
        if (edit.stripAll) cs.filter { it.type == "tIME" }.forEach { drop += it }
        if (newExif == null && newXmp == null && drop.isEmpty()) return false

        out.truncate(0)
        out.writeAt(0, SIG)
        var exifDone = false
        for (c in cs) {
            if (c in drop) continue
            when {
                c === exifC -> {
                    if (newExif == null) out.copyFrom(src, c.pos, out.size, c.total)
                    else if (newExif.isNotEmpty()) out.append(chunkBytes("eXIf", newExif))
                    exifDone = true
                }
                c === xmpC && newXmp != null -> if (newXmp.isNotEmpty()) out.append(xmpChunkBytes(newXmp))
                else -> {
                    if (!exifDone && newExif != null && newExif.isNotEmpty() && (c.type == "IDAT" || c.type == "IEND" || c.type == "PLTE" || c.type == "acTL")) {
                        out.append(chunkBytes("eXIf", newExif)); exifDone = true
                    }
                    out.copyFrom(src, c.pos, out.size, c.total)
                }
            }
        }
        return true
    }
}
