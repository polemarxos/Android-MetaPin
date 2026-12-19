package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Out
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.beU32
import com.polemarxos.metapin.core.io.beU64

/** A box (atom) of an ISO base media file (MP4, MOV, 3GP, HEIF, AVIF) as found in the file. */
class Box(val type: String, val start: Long, val header: Int, val size: Long) {
    val dataStart get() = start + header
    val end get() = start + size
    val dataSize get() = size - header
}

object Iso {
    /** Boxes between [from] and [to]. Stops quietly at anything that doesn't look like a box. */
    fun boxes(d: Data, from: Long = 0, to: Long = d.size): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            val h = d.readFully(p, 8)
            var size = beU32(h, 0)
            val type = h.ascii(4, 4)
            var header = 8
            if (size == 1L) {
                if (p + 16 > to) break
                size = beU64(d.readFully(p + 8, 8), 0)
                header = 16
            } else if (size == 0L) {
                size = to - p
            }
            if (size < header || p + size > to) {
                if (out.isEmpty()) throw BadFileException("Damaged file structure")
                break
            }
            out += Box(type, p, header, size)
            p += size
        }
        return out
    }

    fun read(d: Data, b: Box): ByteArray {
        if (b.dataSize > 256L * 1024 * 1024) throw BadFileException("Box '${b.type}' too large")
        return d.readFully(b.dataStart, b.dataSize.toInt())
    }

    fun box(type: String, payload: ByteArray): ByteArray {
        val total = 8L + payload.size
        return if (total <= 0xFFFFFFFFL) Out().u32(total).ascii(type).bytes(payload).toBytes()
        else Out().u32(1).ascii(type).u64(total + 8).bytes(payload).toBytes()
    }
}

/**
 * A box held in memory as a tree, for the parts of a file that get rewritten (moov, meta).
 * Containers keep their children; everything else keeps its raw payload.
 */
class Node(
    var type: String,
    var payload: ByteArray? = null,
    val children: MutableList<Node>? = null,
    /** Bytes between the box header and the first child (version/flags of full boxes, sample entry fields …). */
    var prefix: ByteArray = ByteArray(0),
    /** Bytes after the last child that are not a box (QuickTime ends udta with 4 zero bytes). */
    var tail: ByteArray = ByteArray(0),
    /** Where the payload (after the box header) was in the source, or -1 for new boxes. */
    var srcData: Long = -1,
) {
    fun child(t: String) = children?.firstOrNull { it.type == t }
    fun all(t: String) = children?.filter { it.type == t }.orEmpty()

    fun toBytes(): ByteArray {
        val body = if (children != null) {
            val o = java.io.ByteArrayOutputStream()
            o.write(prefix)
            for (c in children) o.write(c.toBytes())
            o.write(tail)
            o.toByteArray()
        } else payload ?: ByteArray(0)
        return Iso.box(type, body)
    }

    companion object {
        private val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "edts", "dinf", "ilst", "mvex", "tref", "iprp")

        /** Parses a box (already read into [bytes], whole box including header) at file position [pos]. */
        fun parse(bytes: ByteArray, pos: Long = 0, insideIlst: Boolean = false): Node {
            var size = beU32(bytes, 0)
            val type = bytes.ascii(4, 4)
            var header = 8
            if (size == 1L) { size = beU64(bytes, 8); header = 16 }
            if (size == 0L) size = bytes.size.toLong()
            val body = bytes.copyOfRange(header, size.toInt())
            return parseBody(type, body, pos + header, insideIlst)
        }

        private fun parseBody(type: String, body: ByteArray, dataPos: Long, insideIlst: Boolean): Node {
            val isMeta = type == "meta"
            if (type in containers || isMeta || insideIlst) {
                var prefixLen = 0
                if (isMeta) {
                    // QuickTime meta has no version/flags; ISO meta has 4 bytes of them.
                    prefixLen = if (body.size >= 12 && body.ascii(8, 4) == "hdlr") 4 else 0
                }
                val kids = ArrayList<Node>()
                var p = prefixLen
                while (p + 8 <= body.size) {
                    var size = beU32(body, p)
                    var header = 8
                    if (size == 1L && p + 16 <= body.size) { size = beU64(body, p + 8); header = 16 }
                    if (size < header || p + size > body.size) break
                    val ct = body.ascii(p + 4, 4)
                    val cb = body.copyOfRange(p + header, (p + size).toInt())
                    kids += parseBody(ct, cb, dataPos + p + header, type == "ilst")
                    p += size.toInt()
                }
                return Node(type, null, kids, body.copyOfRange(0, prefixLen), body.copyOfRange(p, body.size), dataPos)
            }
            return Node(type, body, null, srcData = dataPos)
        }
    }
}
