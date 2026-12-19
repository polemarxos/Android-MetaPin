package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.BadFileException
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.Out
import com.polemarxos.metapin.core.io.ascii
import com.polemarxos.metapin.core.io.beU16
import com.polemarxos.metapin.core.io.beU32

/**
 * HEIC / HEIF / AVIF. EXIF and XMP are "items" listed in the meta box. Changed items get their new data in an
 * extra mdat box at the end; the meta box is rebuilt and everything after it moves, with all offsets fixed up.
 * The old data is overwritten with zeros.
 */
object Heif {
    private class Ext(val index: Long, var offset: Long, val length: Long)
    private class Loc(val id: Long, val method: Int, val dataRef: Int, val base: Long, val extents: MutableList<Ext>)
    private class Infe(var raw: ByteArray, val id: Long, val type: String, val contentType: String?)

    private class Meta(
        val node: Node,
        val ilocVersion: Int, val idxSize: Int,
        val locs: MutableList<Loc>,
        val infes: MutableList<Infe>,
        val iinfVersion: Int,
        val primary: Long,
    )

    private fun uN(b: ByteArray, o: Int, n: Int): Long = when (n) {
        0 -> 0; 2 -> beU16(b, o).toLong(); 4 -> beU32(b, o); 8 -> (beU32(b, o) shl 32) or beU32(b, o + 4); else -> throw BadFileException("Bad HEIF")
    }

    private fun parseMeta(d: Data, box: Box): Meta {
        if (box.size > 32L * 1024 * 1024) throw BadFileException("HEIF meta too large")
        val node = Node.parse(d.readFully(box.start, box.size.toInt()), box.start)
        // iloc
        val il = node.child("iloc")?.payload ?: throw BadFileException("HEIF without item locations")
        val v = il[0].toInt()
        val offSize = (il[4].toInt() shr 4) and 0xF
        val lenSize = il[4].toInt() and 0xF
        val baseSize = (il[5].toInt() shr 4) and 0xF
        val idxSize = if (v >= 1) il[5].toInt() and 0xF else 0
        var o = 6
        val count = if (v < 2) beU16(il, o).toLong().also { o += 2 } else beU32(il, o).also { o += 4 }
        val locs = ArrayList<Loc>()
        for (i in 0 until count) {
            val id = if (v < 2) beU16(il, o).toLong().also { o += 2 } else beU32(il, o).also { o += 4 }
            var method = 0
            if (v >= 1) { method = beU16(il, o) and 0xF; o += 2 }
            val ref = beU16(il, o); o += 2
            val base = uN(il, o, baseSize); o += baseSize
            val n = beU16(il, o); o += 2
            val exts = ArrayList<Ext>()
            repeat(n) {
                val idx = if (v >= 1 && idxSize > 0) uN(il, o, idxSize).also { o += idxSize } else 0
                val off = uN(il, o, offSize); o += offSize
                val len = uN(il, o, lenSize); o += lenSize
                exts += Ext(idx, off, len)
            }
            locs += Loc(id, method, ref, base, exts)
        }
        // iinf
        val ii = node.child("iinf")?.let { it.children ?: listOf() }
        val iinfNode = node.child("iinf")
        val infes = ArrayList<Infe>()
        var iinfVersion = 0
        iinfNode?.let { n ->
            // iinf is a full box with a count, then infe boxes; parse its payload by hand.
            val p = n.payload ?: n.toBytes().copyOfRange(8, n.toBytes().size)
            iinfVersion = p[0].toInt()
            var q = 4 + if (iinfVersion == 0) 2 else 4
            while (q + 8 <= p.size) {
                val sz = beU32(p, q).toInt()
                if (sz < 8 || q + sz > p.size) break
                val raw = p.copyOfRange(q, q + sz)
                if (raw.ascii(4, 4) == "infe") {
                    val iv = raw[8].toInt()
                    if (iv >= 2) {
                        var r = 12
                        val id = if (iv == 2) beU16(raw, r).toLong().also { r += 2 } else beU32(raw, r).also { r += 4 }
                        r += 2
                        val type = raw.ascii(r, 4); r += 4
                        while (r < raw.size && raw[r].toInt() != 0) r++
                        r++
                        var ct: String? = null
                        if (type == "mime") {
                            val s = r
                            while (r < raw.size && raw[r].toInt() != 0) r++
                            ct = raw.ascii(s, r - s)
                        }
                        infes += Infe(raw, id, type, ct)
                    } else infes += Infe(raw, -1, "", null)
                } else infes += Infe(raw, -1, "", null)
                q += sz
            }
        }
        if (ii == null && iinfNode == null) throw BadFileException("HEIF without item list")
        val pitm = node.child("pitm")?.payload
        val primary = pitm?.let { if (it[0].toInt() == 0) beU16(it, 4).toLong() else beU32(it, 4) } ?: 1
        return Meta(node, v, idxSize, locs, infes, iinfVersion, primary)
    }

    private fun itemData(d: Data, m: Meta, id: Long): ByteArray? {
        val loc = m.locs.firstOrNull { it.id == id } ?: return null
        val out = java.io.ByteArrayOutputStream()
        val idat = m.node.child("idat")?.payload
        for (e in loc.extents) {
            if (e.length > 32L * 1024 * 1024) return null
            when (loc.method) {
                0 -> out.write(d.readFully(loc.base + e.offset, e.length.toInt()))
                1 -> idat?.let { out.write(it, (loc.base + e.offset).toInt(), e.length.toInt()) } ?: return null
                else -> return null
            }
        }
        return out.toByteArray()
    }

    private fun exifItem(m: Meta) = m.infes.firstOrNull { it.type == "Exif" }
    private fun xmpItem(m: Meta) = m.infes.firstOrNull { it.type == "mime" && it.contentType?.startsWith("application/rdf+xml") == true }

    private fun tiffOf(payload: ByteArray): ByteArray? {
        if (payload.size < 4) return null
        val off = beU32(payload, 0).toInt()
        val s = 4 + off
        return if (off < 0 || s >= payload.size) null else payload.copyOfRange(s, payload.size)
    }

    fun exif(d: Data): ByteArray? = runCatching {
        val mb = Iso.boxes(d).first { it.type == "meta" }
        val m = parseMeta(d, mb)
        exifItem(m)?.let { itemData(d, m, it.id) }?.let { tiffOf(it) }
    }.getOrNull()

    fun xmp(d: Data): String? = runCatching {
        val mb = Iso.boxes(d).first { it.type == "meta" }
        val m = parseMeta(d, mb)
        xmpItem(m)?.let { itemData(d, m, it.id) }?.let { String(it, Charsets.UTF_8).trimEnd('\u0000') }
    }.getOrNull()

    fun apply(src: Data, edit: MetaEdit, out: Data): Boolean {
        val top = Iso.boxes(src)
        val mb = top.firstOrNull { it.type == "meta" } ?: throw BadFileException("HEIF without meta box")
        val m = parseMeta(src, mb)
        val exifInfe = exifItem(m)
        val xmpInfe = xmpItem(m)
        val oldExifPayload = exifInfe?.let { itemData(src, m, it.id) }
        val newTiff = ExifBlock.edit(oldExifPayload?.let { tiffOf(it) }, edit)
        val oldXmp = xmpInfe?.let { itemData(src, m, it.id) }?.let { String(it, Charsets.UTF_8).trimEnd('\u0000') }
        val newXmp = ExifBlock.xmp(oldXmp, edit)
        if (newTiff == null && newXmp == null) return false

        val idat = m.node.child("idat")
        val zeroFile = ArrayList<LongRange>()
        fun forget(id: Long) {
            val loc = m.locs.firstOrNull { it.id == id } ?: return
            for (e in loc.extents) {
                val s = loc.base + e.offset
                if (loc.method == 0) zeroFile += s until s + e.length
                else if (loc.method == 1) idat?.payload?.let { java.util.Arrays.fill(it, s.toInt(), (s + e.length).toInt(), 0) }
            }
        }
        val removed = HashSet<Long>()
        val appended = LinkedHashMap<Long, ByteArray>()
        var nextId = (m.infes.maxOfOrNull { it.id } ?: 0).coerceAtLeast(m.locs.maxOfOrNull { it.id } ?: 0) + 1

        newTiff?.let { nt ->
            if (exifInfe != null) forget(exifInfe.id)
            if (nt.isEmpty()) { exifInfe?.let { removed += it.id } } else {
                val prefix = oldExifPayload?.let { p ->
                    val off = beU32(p, 0).toInt()
                    if (off in 0..64 && 4 + off <= p.size) p.copyOfRange(4, 4 + off) else null
                } ?: "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
                val payload = Out().u32(prefix.size.toLong()).bytes(prefix).bytes(nt).toBytes()
                val id = exifInfe?.id ?: nextId++.also { newId ->
                    m.infes += Infe(infeBytes(newId, "Exif", null), newId, "Exif", null)
                    m.locs += Loc(newId, 0, 0, 0, ArrayList())
                    addRef(m, newId)
                }
                appended[id] = payload
            }
        }
        newXmp?.let { nx ->
            val inf = xmpInfe!!
            forget(inf.id)
            if (nx.isEmpty()) removed += inf.id else appended[inf.id] = nx.toByteArray(Charsets.UTF_8)
        }
        if (removed.isNotEmpty()) {
            m.infes.removeAll { it.id in removed }
            m.locs.removeAll { it.id in removed }
            dropRefs(m, removed)
            dropAssociations(m, removed)
        }

        // Size the new meta box, then place everything.
        val oldEnd = mb.end
        val wide = src.size + appended.values.sumOf { it.size.toLong() } + 1024 * 1024 > 0xFFFFFFFFL
        val offSize = if (wide) 8 else 4
        val lenSize = if (m.locs.any { l -> l.extents.any { it.length > 0xFFFFFFFFL } }) 8 else 4
        fun build(mdatData: Long): ByteArray {
            val delta0 = 0L // offsets are fixed below; size does not depend on values
            var dataPos = mdatData + delta0
            val locs = m.locs.map { l ->
                val newData = appended[l.id]
                if (newData != null) {
                    val e = Ext(0, dataPos, newData.size.toLong()); dataPos += newData.size
                    Loc(l.id, 0, 0, 0, mutableListOf(e))
                } else l
            }
            setChild(m.node, "iloc", ilocPayload(m, locs, offSize, lenSize))
            setChild(m.node, "iinf", iinfPayload(m))
            return m.node.toBytes()
        }
        val size0 = build(0).size.toLong()
        val delta = size0 - mb.size
        // Existing file offsets behind the meta box move by delta.
        for (l in m.locs) if (l.method == 0 && l.dataRef == 0 && appended[l.id] == null) {
            for (e in l.extents) {
                val abs = l.base + e.offset
                if (abs >= oldEnd) e.offset = abs + delta - l.base
            }
        }
        val newSize = src.size + delta
        val mdatHeader = 8L
        val metaBytes = build(newSize + mdatHeader)
        check(metaBytes.size.toLong() == size0)

        out.truncate(0)
        out.copyFrom(src, 0, 0, mb.start)
        out.writeAt(mb.start, metaBytes)
        out.copyFrom(src, oldEnd, mb.start + metaBytes.size, src.size - oldEnd)
        if (appended.isNotEmpty()) {
            val body = java.io.ByteArrayOutputStream()
            appended.values.forEach { body.write(it) }
            out.writeAt(out.size, Iso.box("mdat", body.toByteArray()))
        }
        for (r in zeroFile) {
            val s = if (r.first >= oldEnd) r.first + delta else r.first
            if (s >= 0 && s + (r.last - r.first + 1) <= newSize) out.zero(s, r.last - r.first + 1)
        }
        // Image sequences keep sample offsets in a moov box: move those too.
        if (delta != 0L) top.firstOrNull { it.type == "moov" }?.let { mv ->
            val pos = if (mv.start >= oldEnd) mv.start + delta else mv.start
            val node = Node.parse(out.readFully(pos, mv.size.toInt()), pos)
            Mp4.shiftChunkOffsets(node, oldEnd, delta)
            out.writeAt(pos, node.toBytes())
        }
        return true
    }

    private fun setChild(meta: Node, type: String, payload: ByteArray) {
        val c = meta.child(type)
        if (c != null) {
            if (c.children != null) {
                val i = meta.children!!.indexOf(c)
                meta.children[i] = Node(type, payload)
            } else c.payload = payload
        } else meta.children!!.add(Node(type, payload))
    }

    private fun ilocPayload(m: Meta, locs: List<Loc>, offSize: Int, lenSize: Int): ByteArray {
        val needV2 = locs.any { it.id > 0xFFFF }
        val needV1 = locs.any { it.method != 0 } || m.idxSize > 0
        val v = when { needV2 -> 2; needV1 || m.ilocVersion == 1 -> maxOf(1, m.ilocVersion); else -> m.ilocVersion }
        val idx = if (v >= 1) m.idxSize else 0
        val o = Out().u8(v).u24(0).u8((offSize shl 4) or lenSize).u8(idx)
        if (v < 2) o.u16(locs.size) else o.u32(locs.size.toLong())
        for (l in locs) {
            if (v < 2) o.u16(l.id.toInt()) else o.u32(l.id)
            if (v >= 1) o.u16(l.method)
            o.u16(l.dataRef)
            o.u16(l.extents.size)
            for (e in l.extents) {
                if (v >= 1 && idx > 0) o.uN(e.index, idx)
                o.uN(l.base + e.offset, offSize)
                o.uN(e.length, lenSize)
            }
        }
        return o.toBytes()
    }

    private fun iinfPayload(m: Meta): ByteArray {
        val v = if (m.infes.size > 0xFFFF) 1 else m.iinfVersion
        val o = Out().u8(v).u24(0)
        if (v == 0) o.u16(m.infes.size) else o.u32(m.infes.size.toLong())
        for (i in m.infes) o.bytes(i.raw)
        return o.toBytes()
    }

    private fun infeBytes(id: Long, type: String, contentType: String?): ByteArray {
        val o = if (id <= 0xFFFF) Out().u8(2).u24(0).u16(id.toInt()) else Out().u8(3).u24(0).u32(id)
        o.u16(0).ascii(type).u8(0)
        if (contentType != null) o.ascii(contentType).u8(0)
        return Iso.box("infe", o.toBytes())
    }

    /** iref: "this EXIF describes the primary image". */
    private fun addRef(m: Meta, id: Long) {
        val node = m.node.child("iref")
        val wideIds = id > 0xFFFF || m.primary > 0xFFFF
        if (node == null) {
            val v = if (wideIds) 1 else 0
            val ref = refBox("cdsc", id, listOf(m.primary), v == 1)
            m.node.children!!.add(Node("iref", Out().u8(v).u24(0).bytes(ref).toBytes()))
            return
        }
        val p = node.payload ?: return
        val v = p[0].toInt()
        if (v == 0 && wideIds) throw BadFileException("Too many items in this HEIF")
        node.payload = p + refBox("cdsc", id, listOf(m.primary), v == 1)
    }

    private fun refBox(type: String, from: Long, to: List<Long>, wide: Boolean): ByteArray {
        val o = Out()
        if (wide) o.u32(from) else o.u16(from.toInt())
        o.u16(to.size)
        to.forEach { if (wide) o.u32(it) else o.u16(it.toInt()) }
        return Iso.box(type, o.toBytes())
    }

    private fun dropRefs(m: Meta, ids: Set<Long>) {
        val node = m.node.child("iref") ?: return
        val p = node.payload ?: return
        val wide = p[0].toInt() == 1
        val o = Out().bytes(p.copyOfRange(0, 4))
        var q = 4
        while (q + 8 <= p.size) {
            val sz = beU32(p, q).toInt()
            if (sz < 8 || q + sz > p.size) break
            val type = p.ascii(q + 4, 4)
            var r = q + 8
            val from = if (wide) beU32(p, r).also { r += 4 } else beU16(p, r).toLong().also { r += 2 }
            val n = beU16(p, r); r += 2
            val to = (0 until n).map { if (wide) beU32(p, r).also { r += 4 } else beU16(p, r).toLong().also { r += 2 } }
            val keepTo = to.filter { it !in ids }
            if (from !in ids && keepTo.isNotEmpty()) o.bytes(if (keepTo.size == to.size) p.copyOfRange(q, q + sz) else refBox(type, from, keepTo, wide))
            q += sz
        }
        node.payload = o.toBytes()
    }

    private fun dropAssociations(m: Meta, ids: Set<Long>) {
        val kids = m.node.child("iprp")?.children ?: return
        for (ipma in kids.filter { it.type == "ipma" }) {
            val p = ipma.payload ?: continue
            val v = p[0].toInt()
            val big = (p[3].toInt() and 1) == 1
            var q = 4
            val n = beU32(p, q).toInt(); q += 4
            val o = Out()
            var kept = 0
            val body = java.io.ByteArrayOutputStream()
            repeat(n) {
                val s = q
                val id = if (v < 1) beU16(p, q).toLong().also { q += 2 } else beU32(p, q).also { q += 4 }
                val c = p[q].toInt() and 0xFF; q += 1
                q += c * if (big) 2 else 1
                if (id !in ids) { body.write(p, s, q - s); kept++ }
            }
            o.bytes(p.copyOfRange(0, 4)).u32(kept.toLong()).bytes(body.toByteArray())
            ipma.payload = o.toBytes()
        }
    }
}
