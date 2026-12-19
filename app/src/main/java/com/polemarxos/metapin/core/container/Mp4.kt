package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.DateChange
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.GpsChange
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.exif.Xmp
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Out
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.beU16
import com.polemarxos.metapin.core.io.beU32
import com.polemarxos.metapin.core.io.beU64
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** MP4, MOV and 3GP: location in udta/©xyz (Android, Google) and the QuickTime keys (Apple), dates in mvhd/tkhd/mdhd. */
object Mp4 {
    private const val EPOCH_1904 = 2082844800L
    private const val XYZ = "\u00A9xyz"
    private const val DAY = "\u00A9day"
    private const val KEY_LOCATION = "com.apple.quicktime.location.ISO6709"
    private const val KEY_LOCATION_PREFIX = "com.apple.quicktime.location"
    private const val KEY_CREATION = "com.apple.quicktime.creationdate"
    private const val XMP_UUID = "BE7ACFCB97A942E89C71999491E3AFAC"

    data class Info(
        val gps: GeoPoint? = null,
        val created: Instant? = null,
        val createdLocal: OffsetDateTime? = null,
        val durationMs: Long? = null,
        val width: Int? = null,
        val height: Int? = null,
    )

    // ---------- ISO 6709 ----------

    fun iso6709(p: GeoPoint): String {
        val sb = StringBuilder(String.format(Locale.US, "%+08.4f%+09.4f", p.lat, p.lon))
        p.alt?.let { sb.append(String.format(Locale.US, "%+.3f", it)) }
        return sb.append('/').toString()
    }

    fun parseIso6709(s: String): GeoPoint? {
        val m = Regex("^\\s*([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)?").find(s) ?: return null
        fun part(t: String, degDigits: Int): Double {
            val sign = if (t[0] == '-') -1 else 1
            val body = t.substring(1)
            val intLen = body.indexOf('.').let { if (it < 0) body.length else it }
            val v = body.toDouble()
            return sign * when (intLen - degDigits) {
                2 -> { val d = (v / 100).toInt(); d + (v - d * 100) / 60 }
                4 -> { val d = (v / 10000).toInt(); val mm = ((v - d * 10000) / 100).toInt(); d + mm / 60.0 + (v - d * 10000 - mm * 100) / 3600 }
                else -> v
            }
        }
        return runCatching {
            val lat = part(m.groupValues[1], 2)
            val lon = part(m.groupValues[2], 3)
            if (lat == 0.0 && lon == 0.0) return null
            GeoPoint(lat, lon, m.groupValues[3].takeIf { it.isNotEmpty() }?.toDouble())
        }.getOrNull()
    }

    // ---------- reading ----------

    fun read(d: Data): Info {
        val top = Iso.boxes(d)
        val mb = top.firstOrNull { it.type == "moov" } ?: return Info()
        if (mb.size > 64L * 1024 * 1024) return Info()
        val moov = Node.parse(d.readFully(mb.start, mb.size.toInt()), mb.start)
        var gps: GeoPoint? = null
        moov.child("udta")?.child(XYZ)?.payload?.let { gps = parseIso6709(qtString(it)) }
        if (gps == null) appleValue(moov, KEY_LOCATION)?.let { gps = parseIso6709(it) }
        if (gps == null) moov.child("udta")?.child("loci")?.payload?.let { gps = parseLoci(it) }
        if (gps == null) moov.child("udta")?.child("meta")?.child("ilst")?.child(XYZ)?.child("data")?.payload?.let {
            if (it.size > 8) gps = parseIso6709(String(it, 8, it.size - 8, Charsets.UTF_8))
        }
        var created: Instant? = null
        var duration: Long? = null
        moov.child("mvhd")?.payload?.let { p ->
            val v1 = p[0].toInt() == 1
            val c = if (v1) beU64(p, 4) else beU32(p, 4)
            if (c > 0) created = Instant.ofEpochSecond(c - EPOCH_1904)
            val scale = if (v1) beU32(p, 20) else beU32(p, 12)
            val dur = if (v1) beU64(p, 24) else beU32(p, 16)
            if (scale > 0) duration = dur * 1000 / scale
        }
        val local = appleValue(moov, KEY_CREATION)?.let { parseIsoDate(it) }
            ?: moov.child("udta")?.child(DAY)?.payload?.let { parseIsoDate(qtString(it)) }
        var w: Int? = null; var h: Int? = null
        for (t in moov.all("trak")) {
            val p = t.child("tkhd")?.payload ?: continue
            val tw = (beU32(p, p.size - 8) shr 16).toInt()
            val th = (beU32(p, p.size - 4) shr 16).toInt()
            if (tw > 0 && th > 0) { w = tw; h = th; break }
        }
        return Info(gps, created, local, duration, w, h)
    }

    private fun parseLoci(p: ByteArray): GeoPoint? = runCatching {
        // version/flags(4) language(2) name(nul) role(1) lon(4) lat(4) alt(4) …  (16.16 fixed point)
        var o = 6
        while (o < p.size && p[o].toInt() != 0) o++
        o += 2
        val lon = beU32(p, o).toInt() / 65536.0
        val lat = beU32(p, o + 4).toInt() / 65536.0
        val alt = beU32(p, o + 8).toInt() / 65536.0
        if (lat == 0.0 && lon == 0.0) null else GeoPoint(lat, lon, alt)
    }.getOrNull()

    private fun qtString(p: ByteArray): String {
        if (p.size < 4) return ""
        val len = beU16(p, 0)
        return String(p, 4, minOf(len, p.size - 4), Charsets.UTF_8)
    }

    private fun qtStringPayload(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return Out().u16(b.size).u16(0x15C7).bytes(b).toBytes()
    }

    // ---------- Apple keys ----------

    private class Keys(val node: Node, val names: MutableList<Pair<String, String>>)

    private fun keys(moov: Node): Keys? {
        val meta = moov.child("meta") ?: return null
        val k = meta.child("keys")?.payload ?: return null
        val names = ArrayList<Pair<String, String>>()
        var o = 8
        val n = beU32(k, 4).toInt()
        repeat(n) {
            if (o + 8 > k.size) return@repeat
            val sz = beU32(k, o).toInt()
            if (sz < 8 || o + sz > k.size) return@repeat
            names += k.ascii(o + 4, 4) to String(k, o + 8, sz - 8, Charsets.UTF_8)
            o += sz
        }
        return Keys(meta, names)
    }

    private fun itemIndex(n: Node): Int = beU32(n.type.toByteArray(Charsets.ISO_8859_1), 0).toInt()

    private fun appleValue(moov: Node, key: String): String? {
        val ks = keys(moov) ?: return null
        val idx = ks.names.indexOfFirst { it.second == key } + 1
        if (idx == 0) return null
        val item = ks.node.child("ilst")?.children?.firstOrNull { itemIndex(it) == idx } ?: return null
        val data = item.child("data")?.payload ?: return null
        if (data.size < 8) return null
        return String(data, 8, data.size - 8, Charsets.UTF_8)
    }

    private fun setAppleValue(moov: Node, key: String, value: String): Boolean {
        val ks = keys(moov) ?: return false
        val idx = ks.names.indexOfFirst { it.second == key } + 1
        if (idx == 0) return false
        val item = ks.node.child("ilst")?.children?.firstOrNull { itemIndex(it) == idx } ?: return false
        val data = item.child("data") ?: return false
        val nv = Out().u32(1).u32(0).bytes(value.toByteArray(Charsets.UTF_8)).toBytes()
        if (data.payload?.contentEquals(nv) == true) return false
        data.payload = nv
        return true
    }

    /** Removes the keys matching [drop] with their values and renumbers the rest. */
    private fun removeAppleKeys(moov: Node, drop: (String) -> Boolean): Boolean {
        val ks = keys(moov) ?: return false
        val ilst = ks.node.child("ilst")
        val keep = ks.names.withIndex().filter { !drop(it.value.second) }
        if (keep.size == ks.names.size) return false
        val newIndex = HashMap<Int, Int>()
        keep.forEachIndexed { i, iv -> newIndex[iv.index + 1] = i + 1 }
        val o = Out().u32(0).u32(keep.size.toLong())
        for (iv in keep) {
            val b = iv.value.second.toByteArray(Charsets.UTF_8)
            o.u32(8L + b.size).ascii(iv.value.first).bytes(b)
        }
        ks.node.child("keys")!!.payload = o.toBytes()
        ilst?.children?.let { items ->
            items.removeAll { newIndex[itemIndex(it)] == null }
            for (it in items) it.type = String(Out().u32(newIndex[itemIndex(it)]!!.toLong()).toBytes(), Charsets.ISO_8859_1)
        }
        return true
    }

    // ---------- writing ----------

    /** Applies [edit] to the file in place. Text fields are not stored in videos and are ignored. */
    fun apply(d: Data, edit: MetaEdit, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val top = Iso.boxes(d)
        val mb = top.firstOrNull { it.type == "moov" } ?: throw BadFileException("This video has no index (moov) and can't be edited")
        if (mb.size > 64L * 1024 * 1024) throw BadFileException("Video index too large")
        val moov = Node.parse(d.readFully(mb.start, mb.size.toInt()), mb.start)
        var changed = false

        if (edit.stripAll) {
            changed = moov.children!!.removeAll { it.type == "udta" || it.type == "meta" } or changed
            for (t in moov.all("trak")) changed = t.children!!.removeAll { it.type == "udta" || it.type == "meta" } or changed
            changed = blankTopXmp(d, top, null, strip = true) or changed
        } else {
            when (val g = edit.gps) {
                GpsChange.Keep -> {}
                GpsChange.Remove -> {
                    for (u in listOfNotNull(moov.child("udta")) + moov.all("trak").mapNotNull { it.child("udta") }) {
                        changed = u.children!!.removeAll { it.type == XYZ || it.type == "loci" } or changed
                    }
                    changed = removeAppleKeys(moov) { it.startsWith(KEY_LOCATION_PREFIX) } or changed
                    moov.child("udta")?.child("meta")?.child("ilst")?.children?.let { items ->
                        changed = items.removeAll { it.type == XYZ } or changed
                    }
                    changed = blankTopXmp(d, top, null, strip = false) or changed
                    changed = udtaXmp(moov) { Xmp.removeGps(it) } or changed
                }
                is GpsChange.Set -> {
                    val s = iso6709(g.point)
                    var udta = moov.child("udta")
                    if (udta == null) {
                        udta = Node("udta", children = ArrayList())
                        moov.children!!.add(udta)
                    }
                    val xyz = udta.child(XYZ)
                    val payload = qtStringPayload(s)
                    if (xyz == null) { udta.children!!.add(0, Node(XYZ, payload)); changed = true }
                    else if (!xyz.payload.contentEquals(payload)) { xyz.payload = payload; changed = true }
                    changed = udta.children!!.removeAll { it.type == "loci" } or changed
                    changed = setAppleValue(moov, KEY_LOCATION, s) or changed
                    moov.child("udta")?.child("meta")?.child("ilst")?.child(XYZ)?.child("data")?.let { dn ->
                        val nv = Out().u32(1).u32(0).bytes(s.toByteArray(Charsets.UTF_8)).toBytes()
                        if (!dn.payload.contentEquals(nv)) { dn.payload = nv; changed = true }
                    }
                    changed = removeAppleKeys(moov) { it.startsWith(KEY_LOCATION_PREFIX) && it != KEY_LOCATION } or changed
                    changed = blankTopXmp(d, top, g.point, strip = false) or changed
                    changed = udtaXmp(moov) { Xmp.setGps(it, g.point) } or changed
                }
            }
        }

        when (val dc = edit.date) {
            DateChange.Keep -> {}
            is DateChange.Set -> {
                val zoneOff = dc.offset ?: zone.rules.getOffset(dc.time)
                val inst = dc.time.toInstant(zoneOff)
                changed = setTimes(moov) { inst } or changed
                val iso = isoDate(dc.time, zoneOff)
                changed = setAppleValue(moov, KEY_CREATION, iso) or changed
                moov.child("udta")?.child(DAY)?.let { n ->
                    val nv = qtStringPayload(iso)
                    if (!n.payload.contentEquals(nv)) { n.payload = nv; changed = true }
                }
            }
            is DateChange.Shift -> {
                changed = setTimes(moov) { it?.plusSeconds(dc.seconds) } or changed
                appleValue(moov, KEY_CREATION)?.let { old ->
                    parseIsoDate(old)?.let { changed = setAppleValue(moov, KEY_CREATION, isoDate(it.toLocalDateTime().plusSeconds(dc.seconds), it.offset)) or changed }
                }
                moov.child("udta")?.child(DAY)?.let { n ->
                    parseIsoDate(qtString(n.payload!!))?.let {
                        n.payload = qtStringPayload(isoDate(it.toLocalDateTime().plusSeconds(dc.seconds), it.offset)); changed = true
                    }
                }
            }
        }

        if (!changed) return false
        writeMoov(d, top, mb, moov.toBytes())
        return true
    }

    /** XMP kept as an 'XMP_' box in udta (some cameras). */
    private fun udtaXmp(moov: Node, f: (String) -> String): Boolean {
        val n = moov.child("udta")?.child("XMP_") ?: return false
        val old = String(n.payload!!, Charsets.UTF_8)
        val nw = f(old)
        if (nw == old) return false
        n.payload = nw.toByteArray(Charsets.UTF_8)
        return true
    }

    /** XMP in a top-level uuid box: changed in place, padded to its old size, or blanked. */
    private fun blankTopXmp(d: Data, top: List<Box>, point: GeoPoint?, strip: Boolean): Boolean {
        var changed = false
        for (b in top.filter { it.type == "uuid" && it.dataSize > 16 }) {
            val id = d.readFully(b.dataStart, 16).joinToString("") { "%02X".format(it) }
            if (id != XMP_UUID || b.dataSize > 16L * 1024 * 1024) continue
            if (strip) {
                d.writeAt(b.start + 4, "free".toByteArray()); d.zero(b.dataStart, b.dataSize); changed = true; continue
            }
            val xml = String(d.readFully(b.dataStart + 16, (b.dataSize - 16).toInt()), Charsets.UTF_8)
            val nw = if (point == null) Xmp.removeGps(xml) else Xmp.setGps(xml, point)
            if (nw == xml) continue
            val nb = nw.toByteArray(Charsets.UTF_8)
            val room = (b.dataSize - 16).toInt()
            if (nb.size <= room) {
                val padded = nb + ByteArray(room - nb.size) { 0x20 }
                d.writeAt(b.dataStart + 16, padded); changed = true
            } else if (point == null) {
                d.writeAt(b.start + 4, "free".toByteArray()); d.zero(b.dataStart, b.dataSize); changed = true
            }
        }
        return changed
    }

    private fun setTimes(moov: Node, f: (Instant?) -> Instant?): Boolean {
        var changed = false
        fun fix(n: Node?, dateOffset: Int) {
            val p = n?.payload ?: return
            val v1 = p[0].toInt() == 1
            val size = if (v1) 8 else 4
            for (i in 0..1) {
                val o = dateOffset + i * size
                val old = if (v1) beU64(p, o) else beU32(p, o)
                val inst = if (old > 0) Instant.ofEpochSecond(old - EPOCH_1904) else null
                val nw = f(inst) ?: continue
                val secs = nw.epochSecond + EPOCH_1904
                if (secs < 0 || (!v1 && secs > 0xFFFFFFFFL)) continue
                val b = if (v1) Out().u64(secs).toBytes() else Out().u32(secs).toBytes()
                if (!b.contentEquals(p.copyOfRange(o, o + size))) { System.arraycopy(b, 0, p, o, size); changed = true }
            }
        }
        fix(moov.child("mvhd"), 4)
        for (t in moov.all("trak")) {
            fix(t.child("tkhd"), 4)
            fix(t.child("mdia")?.child("mdhd"), 4)
        }
        return changed
    }

    private fun writeMoov(d: Data, top: List<Box>, old: Box, nb: ByteArray) {
        val idx = top.indexOf(old)
        val after = top.drop(idx + 1)
        if (nb.size.toLong() == old.size) { d.writeAt(old.start, nb); return }
        // moov is last (only free space after it): rewrite and cut.
        if (after.all { it.type == "free" || it.type == "skip" }) {
            d.writeAt(old.start, nb)
            d.truncate(old.start + nb.size)
            return
        }
        val next = after.firstOrNull()
        val room = old.size + if (next != null && (next.type == "free" || next.type == "skip")) next.size else 0
        val left = room - nb.size
        if (left == 0L || left >= 8) {
            d.writeAt(old.start, nb)
            if (left > 0) writeFree(d, old.start + nb.size, left)
            return
        }
        // Doesn't fit: blank the old index and put the new one at the end.
        for (b in after) if (d.readFully(b.start, 4).let { beU32(it, 0) } == 0L) {
            if (b.size > 0xFFFFFFFFL) throw BadFileException("Unsupported video layout")
            d.writeAt(b.start, Out().u32(b.size).toBytes())
        }
        writeFree(d, old.start, old.size)
        d.writeAt(d.size, nb)
    }

    private fun writeFree(d: Data, at: Long, size: Long) {
        d.writeAt(at, Out().u32(size).ascii("free").toBytes())
        d.zero(at + 8, size - 8)
    }

    /**
     * Same-size changes inside a video that is part of another file (motion photos):
     * the location string is rewritten if it fits, or the box is turned into 'free'.
     */
    fun patchLocationInPlace(d: Data, point: GeoPoint?): Boolean {
        val top = runCatching { Iso.boxes(d) }.getOrNull() ?: return false
        val mb = top.firstOrNull { it.type == "moov" } ?: return false
        if (mb.size > 16L * 1024 * 1024) return false
        val moov = Node.parse(d.readFully(mb.start, mb.size.toInt()), mb.start)
        var changed = false
        val udtas = listOfNotNull(moov.child("udta")) + moov.all("trak").mapNotNull { it.child("udta") }
        for (u in udtas) for (n in u.children!!) {
            if (n.type != XYZ && n.type != "loci") continue
            val size = n.payload!!.size
            val nb = point?.let { qtStringPayload(iso6709(it)) }
            if (n.type == XYZ && nb != null && nb.size <= size) {
                d.writeAt(n.srcData, nb + ByteArray(size - nb.size))
            } else {
                d.writeAt(n.srcData - 4, "free".toByteArray())
                d.zero(n.srcData, size.toLong())
            }
            changed = true
        }
        return changed
    }

    /** Moves every chunk offset at or after [from] by [delta] (used when a HEIF sequence's meta box changes size). */
    fun shiftChunkOffsets(moov: Node, from: Long, delta: Long) {
        for (t in moov.all("trak")) {
            val stbl = t.child("mdia")?.child("minf")?.child("stbl") ?: continue
            stbl.child("stco")?.payload?.let { p ->
                val n = beU32(p, 4).toInt()
                for (i in 0 until n) {
                    val o = 8 + i * 4
                    val v = beU32(p, o)
                    if (v >= from) {
                        val nv = v + delta
                        if (nv > 0xFFFFFFFFL) throw BadFileException("File too large to edit")
                        System.arraycopy(Out().u32(nv).toBytes(), 0, p, o, 4)
                    }
                }
            }
            stbl.child("co64")?.payload?.let { p ->
                val n = beU32(p, 4).toInt()
                for (i in 0 until n) {
                    val o = 8 + i * 8
                    val v = beU64(p, o)
                    if (v >= from) System.arraycopy(Out().u64(v + delta).toBytes(), 0, p, o, 8)
                }
            }
        }
    }

    // ---------- dates ----------

    private val ISO_OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxx")

    private fun isoDate(t: LocalDateTime, o: ZoneOffset): String = ISO_OUT.format(t.atOffset(o))

    fun parseIsoDate(s: String): OffsetDateTime? {
        val c = s.trim()
        val pats = listOf("yyyy-MM-dd'T'HH:mm:ssxx", "yyyy-MM-dd'T'HH:mm:ssxxx", "yyyy-MM-dd'T'HH:mm:ss.SSSxx",
            "yyyy-MM-dd'T'HH:mm:ss.SSSxxx", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mm:ss.SSSX")
        for (p in pats) runCatching { return OffsetDateTime.parse(c, DateTimeFormatter.ofPattern(p)) }
        return null
    }

}
