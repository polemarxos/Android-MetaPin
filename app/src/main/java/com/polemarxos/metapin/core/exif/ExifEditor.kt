package com.polemarxos.metapin.core.exif

import com.polemarxos.metapin.core.DateChange
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.TextField
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Endian
import com.polemarxos.metapin.core.io.MemData
import com.polemarxos.metapin.core.io.Out
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** A tag value to write, already in the file's byte order. */
class NewVal(val type: Int, val count: Long, val data: ByteArray)

/**
 * Changes tags in a TIFF structure without moving anything that is already there:
 * changed IFDs are written again at the end and the old ones are blanked out, so maker notes and
 * image data keep their offsets. Works on a whole TIFF/DNG file or on an EXIF block in memory.
 */
object ExifEditor {
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

    /** Tags that say who, where or with what a picture was made. Removed by "strip all" in TIFF/DNG files. */
    private val PRIVATE_IFD0 = setOf(
        T.DESCRIPTION, T.MAKE, T.MODEL, T.SOFTWARE, T.DATETIME, T.ARTIST, T.HOST, T.XMP, T.COPYRIGHT, T.IPTC,
        T.PHOTOSHOP, T.XP_TITLE, T.XP_COMMENT, T.XP_AUTHOR, T.XP_KEYWORDS, T.XP_SUBJECT, T.DNG_PRIVATE,
        T.EXIF_IFD, T.GPS_IFD,
    )

    private class Plan {
        val set = LinkedHashMap<Int, NewVal>()
        val remove = HashSet<Int>()
        fun empty() = set.isEmpty() && remove.isEmpty()
        fun touches(tag: Int) = tag in remove || tag in set
    }

    /** A new, empty EXIF block (big endian, one IFD without tags). */
    fun empty(): ByteArray = byteArrayOf(0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0)

    /** An EXIF block that only says how to rotate the picture (what "strip all" leaves in JPEG, PNG and WebP). */
    fun minimal(orientation: Int): ByteArray {
        val o = Out()
        o.ascii("MM").u16(42).u32(8)
        o.u16(5)
        o.u16(T.ORIENTATION).u16(T.SHORT).u32(1).u16(orientation).u16(0)
        o.u16(0x011A).u16(T.RATIONAL).u32(1).u32(74)
        o.u16(0x011B).u16(T.RATIONAL).u32(1).u32(82)
        o.u16(0x0128).u16(T.SHORT).u32(1).u16(2).u16(0)
        o.u16(0x0213).u16(T.SHORT).u32(1).u16(1).u16(0)
        o.u32(0)
        o.u32(72).u32(1).u32(72).u32(1)
        return o.toBytes().also { check(it.size == 90) }
    }

    fun orientation(d: Data): Int? = runCatching {
        val t = Tiff.parse(d)
        t.int(t.ifd0, T.ORIENTATION)?.toInt()
    }.getOrNull()

    /**
     * Applies [edit] (except strip, which callers handle unless [stripInPlace]) to the TIFF structure in [d].
     * Returns false when nothing had to change. [d] must not be empty.
     */
    fun apply(d: Data, edit: MetaEdit, stripInPlace: Boolean = false, extra0: Map<Int, NewVal?> = emptyMap(), dropThumbnail: Boolean = false): Boolean {
        val t = Tiff.parse(d)
        val e = t.e
        val p0 = Plan()
        for ((tag, v) in extra0) if (v == null) p0.remove += tag else p0.set[tag] = v
        val pExif = Plan()
        var gpsNew: List<Pair<Int, NewVal>>? = null
        var dropGps = false
        var dropExif = false

        // Text
        for ((field, value) in edit.text) {
            val v = value.trim()
            val (tag, xp) = when (field) {
                TextField.AUTHOR -> T.ARTIST to T.XP_AUTHOR
                TextField.DESCRIPTION -> T.DESCRIPTION to T.XP_TITLE
                TextField.COPYRIGHT -> T.COPYRIGHT to null
                TextField.MAKE -> T.MAKE to null
                TextField.MODEL -> T.MODEL to null
            }
            if (v.isEmpty()) {
                p0.remove += tag
                if (xp != null) p0.remove += xp
            } else {
                p0.set[tag] = ascii(v)
                if (xp != null) {
                    if (t.ifd0.has(xp) || v.any { it.code > 127 }) p0.set[xp] = ucs2(v) else p0.remove += xp
                }
            }
        }

        // Dates
        when (val dc = edit.date) {
            DateChange.Keep -> {}
            is DateChange.Set -> {
                val s = DATE_FMT.format(dc.time)
                p0.set[T.DATETIME] = ascii(s)
                pExif.set[T.DATE_ORIGINAL] = ascii(s)
                pExif.set[T.DATE_DIGITIZED] = ascii(s)
                dc.offset?.let { off ->
                    // Time zone tags came with EXIF 2.31.
                    val ver = t.exif?.get(0x9000)?.let { String(t.value(it), Charsets.ISO_8859_1) }
                    if (ver == null || ver < "0231") pExif.set[0x9000] = NewVal(T.UNDEFINED, 4, "0231".toByteArray(Charsets.ISO_8859_1))
                    val o = offsetText(off)
                    pExif.set[T.OFFSET_TIME] = ascii(o)
                    pExif.set[T.OFFSET_ORIGINAL] = ascii(o)
                    pExif.set[T.OFFSET_DIGITIZED] = ascii(o)
                }
            }
            is DateChange.Shift -> {
                fun shift(ifd: Ifd?, tag: Int, plan: Plan) {
                    val old = parseDate(t.string(ifd, tag)) ?: return
                    plan.set[tag] = ascii(DATE_FMT.format(old.plusSeconds(dc.seconds)))
                }
                shift(t.ifd0, T.DATETIME, p0)
                shift(t.exif, T.DATE_ORIGINAL, pExif)
                shift(t.exif, T.DATE_DIGITIZED, pExif)
            }
        }

        // Location
        when (val g = edit.gps) {
            GpsChange.Keep -> {}
            GpsChange.Remove -> if (t.gps != null || t.ifd0.has(T.GPS_IFD)) dropGps = true
            is GpsChange.Set -> gpsNew = gpsEntries(e, g.point, t)
        }

        if (stripInPlace && edit.stripAll) {
            for (ent in t.ifd0.entries) if (ent.tag in PRIVATE_IFD0) p0.remove += ent.tag
            p0.set.keys.removeAll(PRIVATE_IFD0)
            pExif.set.clear()
            if (t.exif != null || t.ifd0.has(T.EXIF_IFD)) dropExif = true
            if (t.gps != null || t.ifd0.has(T.GPS_IFD)) dropGps = true
            gpsNew = null
        }

        // Don't rewrite values that are already the same.
        p0.set.entries.removeIf { (tag, v) -> same(t, t.ifd0, tag, v) }
        p0.remove.removeIf { !t.ifd0.has(it) }
        pExif.set.entries.removeIf { (tag, v) -> same(t, t.exif, tag, v) }
        pExif.remove.removeIf { t.exif?.has(it) != true }
        if (gpsNew != null && t.gps != null && sameIfd(t, t.gps!!, gpsNew)) gpsNew = null

        val rewriteExif = !dropExif && !pExif.empty()
        if (rewriteExif && t.exif == null) {
            // A new Exif IFD gets the tags every reader expects.
            pExif.set.putIfAbsent(0x9000, NewVal(T.UNDEFINED, 4, "0231".toByteArray(Charsets.ISO_8859_1)))
            pExif.set.putIfAbsent(0x9101, NewVal(T.UNDEFINED, 4, byteArrayOf(1, 2, 3, 0)))
            pExif.set.putIfAbsent(0xA000, NewVal(T.UNDEFINED, 4, "0100".toByteArray(Charsets.ISO_8859_1)))
            pExif.set.putIfAbsent(0xA001, NewVal(T.SHORT, 1, e.bytes16(1)))
        }
        val dropThumb = dropThumbnail && t.ifd1 != null
        if (p0.empty() && !rewriteExif && gpsNew == null && !dropGps && !dropExif && !dropThumb) return false

        // Ranges still in use after the edit: never blank these.
        val live = ArrayList<LongRange>()
        fun liveIfd(ifd: Ifd?, plan: Plan?) {
            ifd ?: return
            for (ent in ifd.entries) if (plan == null || !plan.touches(ent.tag)) {
                if (!ent.inline) live += t.dataOffset(ent).let { it until it + ent.byteSize }
            }
        }
        liveIfd(t.interop, null)
        if (!dropThumb) liveIfd(t.ifd1, null)
        // Tables of IFDs that stay, and the embedded thumbnail.
        listOfNotNull(t.interop, t.ifd1.takeIf { !dropThumb }).forEach { live += it.pos until it.pos + it.tableSize }
        if (gpsNew == null && !dropGps) t.gps?.let { live += it.pos until it.pos + it.tableSize }
        if (!rewriteExif && !dropExif) t.exif?.let { live += it.pos until it.pos + it.tableSize }
        val thumbRange = t.ifd1?.let { i1 ->
            val off = t.int(i1, T.THUMB_OFFSET); val len = t.int(i1, T.THUMB_LENGTH)
            if (off != null && len != null && len > 0) off until off + len else null
        }
        if (!dropThumb) thumbRange?.let { live += it }
        if (!dropExif) liveIfd(t.exif, pExif)
        liveIfd(t.ifd0, p0)
        if (gpsNew == null && !dropGps) liveIfd(t.gps, null)

        // Old structures that the edit replaces: blanked first, then reused for the new ones where they fit,
        // so the block does not grow (a JPEG can hold at most 64 KB of EXIF).
        val toBlank = ArrayList<LongRange>()
        fun blankIfd(ifd: Ifd, all: Boolean, plan: Plan?) {
            toBlank += ifd.pos until ifd.pos + ifd.tableSize
            for (ent in ifd.entries) if (!ent.inline && (all || plan?.touches(ent.tag) == true)) {
                val o = t.dataOffset(ent)
                toBlank += o until o + ent.byteSize
            }
        }
        if (gpsNew != null || dropGps) t.gps?.let { blankIfd(it, true, null) }
        if (dropThumb) { blankIfd(t.ifd1!!, true, null); thumbRange?.let { toBlank += it } }
        if (rewriteExif) t.exif?.let { blankIfd(it, false, pExif) }
        else if (dropExif) { t.exif?.let { blankIfd(it, true, null) }; t.interop?.let { blankIfd(it, true, null) } }
        // IFD0 is decided below (it may only need a pointer change).
        val pointerOnly = p0.empty() && !dropGps && !dropExif &&
            (gpsNew == null || t.ifd0.has(T.GPS_IFD)) && (!rewriteExif || t.ifd0.has(T.EXIF_IFD))
        if (!pointerOnly) blankIfd(t.ifd0, false, p0)

        val alloc = Allocator(d, maxOf(d.size, live.maxOfOrNull { it.last + 1 } ?: 0,
            t.ifd0.pos + t.ifd0.tableSize, t.ifd1?.let { it.pos + it.tableSize } ?: 0))
        for (r in toBlank) {
            if (r.isEmpty() || r.first < 8 || r.last >= d.size) continue
            if (live.any { it.first <= r.last && r.first <= it.last }) continue
            d.zero(r.first, r.last - r.first + 1)
            alloc.free(r.first, r.last + 1)
        }

        // GPS IFD
        var gpsPos: Long? = null
        if (gpsNew != null) gpsPos = writeIfd(d, e, alloc, gpsNew.map { Item(it.first, null, it.second) }, 0)

        // Exif IFD
        var exifPos: Long? = null
        if (rewriteExif) {
            val old = t.exif
            val items = ArrayList<Item>()
            old?.entries?.forEach { if (!pExif.touches(it.tag)) items += Item(it.tag, it, null) }
            pExif.set.forEach { (tag, v) -> items += Item(tag, null, v) }
            exifPos = writeIfd(d, e, alloc, items, old?.next ?: 0)
        }

        val ifd0Next = if (dropThumb) 0L else t.ifd0.next
        if (pointerOnly) {
            gpsPos?.let { patchPointer(d, e, t.ifd0[T.GPS_IFD]!!, it) }
            exifPos?.let { patchPointer(d, e, t.ifd0[T.EXIF_IFD]!!, it) }
            if (dropThumb) d.writeAt(t.ifd0.pos + 2 + 12L * t.ifd0.entries.size, e.bytes32(0))
        } else {
            if (gpsPos != null && !t.ifd0.has(T.GPS_IFD)) p0.set[T.GPS_IFD] = long(e, gpsPos)
            if (exifPos != null && !t.ifd0.has(T.EXIF_IFD)) p0.set[T.EXIF_IFD] = long(e, exifPos)
            if (dropGps) p0.remove += T.GPS_IFD
            if (dropExif) p0.remove += T.EXIF_IFD
            val items = ArrayList<Item>()
            for (ent in t.ifd0.entries) {
                if (p0.touches(ent.tag)) continue
                val ptr = when (ent.tag) { T.GPS_IFD -> gpsPos; T.EXIF_IFD -> exifPos; else -> null }
                items += if (ptr != null) Item(ent.tag, null, long(e, ptr)) else Item(ent.tag, ent, null)
            }
            p0.set.forEach { (tag, v) -> items += Item(tag, null, v) }
            val at = writeIfd(d, e, alloc, items, ifd0Next)
            d.writeAt(4, e.bytes32(at))
        }
        return true
    }

    /** Hands out room for new IFDs and values: freed old space first (first fit), else the end of the data. */
    private class Allocator(val d: Data, private val minEnd: Long) {
        private val free = java.util.TreeMap<Long, Long>() // start -> end (exclusive)
        fun free(start: Long, end: Long) {
            var s = start; var e = end
            free.floorEntry(s)?.let { if (it.value >= s) { s = it.key; e = maxOf(e, it.value); free.remove(it.key) } }
            while (true) {
                val nx = free.ceilingEntry(s) ?: break
                if (nx.key > e) break
                e = maxOf(e, nx.value); free.remove(nx.key)
            }
            free[s] = e
        }
        fun alloc(size: Int): Long {
            for ((s, e) in free) {
                val a = if (s % 2 == 0L) s else s + 1
                if (a + size <= e) {
                    free.remove(s)
                    if (a > s) free[s] = a
                    if (a + size < e) free[a + size] = e
                    return a
                }
            }
            var end = maxOf(d.size, minEnd)
            if (end % 2 != 0L) end++
            d.writeAt(end, ByteArray(size)) // reserve (fills any gap with zeros)
            return end
        }
    }

    private class Item(val tag: Int, val old: Entry?, val new: NewVal?)

    private fun writeIfd(d: Data, e: Endian, alloc: Allocator, items: List<Item>, next: Long): Long {
        // Entries with an unknown type are garbage left by some cameras; readers stop at them, so leave them out.
        val sorted = items.filter { it.new != null || T.size(it.old!!.type) > 0 }.sortedBy { it.tag }
        val table = ByteArray(2 + 12 * sorted.size + 4)
        val at = alloc.alloc(table.size)
        e.put16(table, 0, sorted.size)
        sorted.forEachIndexed { i, it ->
            val o = 2 + 12 * i
            e.put16(table, o, it.tag)
            if (it.old != null) {
                e.put16(table, o + 2, it.old.type)
                e.put32(table, o + 4, it.old.count)
                System.arraycopy(it.old.raw, 0, table, o + 8, 4)
            } else {
                val v = it.new!!
                e.put16(table, o + 2, v.type)
                e.put32(table, o + 4, v.count)
                if (v.data.size <= 4) {
                    System.arraycopy(v.data, 0, table, o + 8, v.data.size)
                } else {
                    val p = alloc.alloc(v.data.size)
                    d.writeAt(p, v.data)
                    e.put32(table, o + 8, p)
                }
            }
        }
        e.put32(table, 2 + 12 * sorted.size, next)
        d.writeAt(at, table)
        return at
    }

    private fun patchPointer(d: Data, e: Endian, ent: Entry, to: Long) {
        d.writeAt(ent.entryPos + 2, e.bytes16(T.LONG))
        d.writeAt(ent.entryPos + 4, e.bytes32(1))
        d.writeAt(ent.entryPos + 8, e.bytes32(to))
    }

    private fun same(t: Tiff, ifd: Ifd?, tag: Int, v: NewVal): Boolean {
        val ent = ifd?.get(tag) ?: return false
        if (ent.type != v.type || ent.count != v.count) return false
        return runCatching { t.value(ent).contentEquals(v.data) }.getOrDefault(false)
    }

    private fun sameIfd(t: Tiff, ifd: Ifd, items: List<Pair<Int, NewVal>>): Boolean =
        ifd.entries.size == items.size && items.all { (tag, v) -> same(t, ifd, tag, v) }

    private fun gpsEntries(e: Endian, p: GeoPoint, t: Tiff): List<Pair<Int, NewVal>> {
        val out = ArrayList<Pair<Int, NewVal>>()
        val old = t.gps
        // Keep the fix time and datum of the old GPS data; everything about the position is new.
        old?.entries?.filter { it.tag in setOf(T.GPS_VERSION, T.GPS_TIME, T.GPS_DATE, T.GPS_DATUM) }?.forEach { ent ->
            runCatching { out += ent.tag to NewVal(ent.type, ent.count, t.value(ent)) }
        }
        // Direction tags need GPS version 2 or later; very old files say 0.0.0.2.
        out.removeAll { it.first == T.GPS_VERSION && (it.second.data.firstOrNull()?.toInt() ?: 0) < 2 }
        if (out.none { it.first == T.GPS_VERSION }) out += T.GPS_VERSION to NewVal(T.BYTE, 4, byteArrayOf(2, 3, 0, 0))
        out += T.GPS_LAT_REF to ascii(if (p.lat >= 0) "N" else "S")
        out += T.GPS_LAT to dms(e, abs(p.lat))
        out += T.GPS_LON_REF to ascii(if (p.lon >= 0) "E" else "W")
        out += T.GPS_LON to dms(e, abs(p.lon))
        p.alt?.let {
            out += T.GPS_ALT_REF to NewVal(T.BYTE, 1, byteArrayOf(if (it < 0) 1 else 0))
            out += T.GPS_ALT to rational(e, longArrayOf((abs(it) * 1000).roundToLong(), 1000))
        }
        p.direction?.let {
            out += T.GPS_DIR_REF to ascii("T")
            out += T.GPS_DIR to rational(e, longArrayOf(((it % 360 + 360) % 360 * 100).roundToLong(), 100))
        }
        return out.sortedBy { it.first }
    }

    private fun dms(e: Endian, v: Double): NewVal {
        val deg = floor(v)
        val minF = (v - deg) * 60
        val min = floor(minF)
        var sec = ((minF - min) * 60 * 1_000_000).roundToLong()
        var m = min.toLong(); var d = deg.toLong()
        if (sec >= 60_000_000) { sec -= 60_000_000; m++ }
        if (m >= 60) { m -= 60; d++ }
        return rational(e, longArrayOf(d, 1, m, 1, sec, 1_000_000))
    }

    fun ascii(s: String): NewVal {
        val b = s.toByteArray(Charsets.UTF_8)
        return NewVal(T.ASCII, b.size + 1L, b + 0)
    }

    private fun ucs2(s: String): NewVal {
        val b = s.toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)
        return NewVal(T.BYTE, b.size.toLong(), b)
    }

    private fun long(e: Endian, v: Long) = NewVal(T.LONG, 1, e.bytes32(v))

    private fun rational(e: Endian, v: LongArray): NewVal {
        val b = ByteArray(v.size * 4)
        v.forEachIndexed { i, x -> e.put32(b, i * 4, x) }
        return NewVal(T.RATIONAL, v.size / 2L, b)
    }

    fun offsetText(o: ZoneOffset): String = if (o.totalSeconds == 0) "+00:00" else o.id

    fun parseDate(s: String?): LocalDateTime? {
        s ?: return null
        val c = s.trim()
        if (c.length < 19) return null
        return runCatching { LocalDateTime.parse(c.substring(0, 19), DATE_FMT) }.getOrNull()
    }
}
