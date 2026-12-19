package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.io.Data
import java.time.Instant

/** Matroska / WebM: read-only. Title, date, apps, duration, tracks and tags. */
object Mkv {
    data class Info(val tags: List<Pair<String, String>>, val created: Instant?, val durationMs: Long?, val width: Int?, val height: Int?)

    private const val SEGMENT = 0x18538067L; private const val INFO = 0x1549A966L; private const val TRACKS = 0x1654AE6BL
    private const val TAGS = 0x1254C367L; private const val CLUSTER = 0x1F43B675L

    private class Reader(val d: Data) {
        fun vint(p: Long, keepMarker: Boolean): Pair<Long, Int>? {
            val first = d.readUpTo(p, 1).firstOrNull()?.toInt()?.and(0xFF) ?: return null
            if (first == 0) return null
            var len = 1
            var mask = 0x80
            while (first and mask == 0) { mask = mask shr 1; len++ }
            val b = d.readUpTo(p, len)
            if (b.size < len) return null
            var v = (if (keepMarker) first else first and (mask - 1)).toLong()
            for (i in 1 until len) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v to len
        }

        /** (id, data start, data size; -1 when unknown). */
        fun element(p: Long): Triple<Long, Long, Long>? {
            val (id, il) = vint(p, true) ?: return null
            val (size, sl) = vint(p + il, false) ?: return null
            val unknown = size == (1L shl (7 * sl)) - 1
            return Triple(id, p + il + sl, if (unknown) -1 else size)
        }

        fun children(from: Long, to: Long, f: (Long, Long, Long) -> Unit) {
            var p = from
            var guard = 0
            while (p < to && guard++ < 100000) {
                val (id, start, size) = element(p) ?: return
                f(id, start, size)
                if (size < 0) return
                p = start + size
            }
        }

        fun uint(start: Long, size: Long): Long {
            val b = d.readUpTo(start, size.toInt().coerceAtMost(8))
            var v = 0L
            for (x in b) v = (v shl 8) or (x.toLong() and 0xFF)
            return v
        }

        fun float(start: Long, size: Long): Double {
            val b = d.readUpTo(start, size.toInt())
            return if (size == 4L) java.lang.Float.intBitsToFloat(uint(start, 4).toInt()).toDouble()
            else if (size == 8L) java.lang.Double.longBitsToDouble(uint(start, 8)) else b.size.toDouble() * 0
        }

        fun str(start: Long, size: Long) = String(d.readUpTo(start, size.toInt().coerceAtMost(4096)), Charsets.UTF_8).trimEnd('\u0000')
    }

    fun read(d: Data): Info {
        val r = Reader(d)
        val tags = ArrayList<Pair<String, String>>()
        var created: Instant? = null
        var duration: Long? = null
        var w: Int? = null; var h: Int? = null
        val (id0, s0, z0) = r.element(0) ?: return Info(tags, null, null, null, null)
        var segStart = s0 + (if (z0 >= 0) z0 else 0)
        if (id0 != 0x1A45DFA3L) return Info(tags, null, null, null, null)
        val seg = r.element(segStart) ?: return Info(tags, null, null, null, null)
        if (seg.first != SEGMENT) return Info(tags, null, null, null, null)
        val segEnd = if (seg.third < 0) d.size else seg.second + seg.third
        var scale = 1_000_000L
        r.children(seg.second, segEnd) { id, start, size ->
            if (size < 0) return@children
            when (id) {
                INFO -> r.children(start, start + size) { cid, cs, cz ->
                    when (cid) {
                        0x2AD7B1L -> scale = r.uint(cs, cz)
                        0x4489L -> duration = r.float(cs, cz).toLong()
                        0x4461L -> created = Instant.parse("2001-01-01T00:00:00Z").plusNanos(r.uint(cs, cz))
                        0x7BA9L -> tags += "Title" to r.str(cs, cz)
                        0x4D80L -> tags += "Muxing app" to r.str(cs, cz)
                        0x5741L -> tags += "Writing app" to r.str(cs, cz)
                    }
                }
                TRACKS -> r.children(start, start + size) { tid, ts, tz ->
                    if (tid != 0xAEL) return@children
                    var codec = ""; var type = 0L
                    r.children(ts, ts + tz) { fid, fs, fz ->
                        when (fid) {
                            0x86L -> codec = r.str(fs, fz)
                            0x83L -> type = r.uint(fs, fz)
                            0xE0L -> r.children(fs, fs + fz) { vid, vs, vz ->
                                if (vid == 0xB0L && w == null) w = r.uint(vs, vz).toInt()
                                if (vid == 0xBAL && h == null) h = r.uint(vs, vz).toInt()
                            }
                        }
                    }
                    tags += (if (type == 1L) "Video codec" else if (type == 2L) "Audio codec" else "Track codec") to codec
                }
                TAGS -> r.children(start, start + size) { _, ts, tz ->
                    r.children(ts, ts + tz) { sid, ss, sz ->
                        if (sid != 0x67C8L) return@children
                        var name = ""; var value = ""
                        r.children(ss, ss + sz) { nid, ns, nz ->
                            if (nid == 0x45A3L) name = r.str(ns, nz)
                            if (nid == 0x4487L) value = r.str(ns, nz)
                        }
                        if (name.isNotEmpty()) tags += name to value
                    }
                }
                CLUSTER -> {}
            }
        }
        segStart = 0
        return Info(tags, created, duration?.let { it * scale / 1_000_000 }, w, h)
    }
}
