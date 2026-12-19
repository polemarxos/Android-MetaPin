package com.polemarxos.metapin.core.io

/** Byte helpers with an explicit byte order (TIFF files can be either). */
class Endian(val big: Boolean) {
    fun u16(b: ByteArray, o: Int): Int =
        if (big) ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        else ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o].toInt() and 0xFF)

    fun u32(b: ByteArray, o: Int): Long =
        if (big) ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
        else ((b[o + 3].toLong() and 0xFF) shl 24) or ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or (b[o].toLong() and 0xFF)

    fun put16(b: ByteArray, o: Int, v: Int) {
        if (big) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() } else { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
    }

    fun put32(b: ByteArray, o: Int, v: Long) {
        if (big) {
            b[o] = (v shr 24).toByte(); b[o + 1] = (v shr 16).toByte(); b[o + 2] = (v shr 8).toByte(); b[o + 3] = v.toByte()
        } else {
            b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte(); b[o + 3] = (v shr 24).toByte()
        }
    }

    fun bytes16(v: Int) = ByteArray(2).also { put16(it, 0, v) }
    fun bytes32(v: Long) = ByteArray(4).also { put32(it, 0, v) }

    companion object {
        val BE = Endian(true)
        val LE = Endian(false)
    }
}

fun ByteArray.ascii(o: Int, n: Int): String = String(this, o, n, Charsets.ISO_8859_1)

fun beU32(b: ByteArray, o: Int) = Endian.BE.u32(b, o)
fun beU16(b: ByteArray, o: Int) = Endian.BE.u16(b, o)
fun beU64(b: ByteArray, o: Int): Long = (beU32(b, o) shl 32) or beU32(b, o + 4)
fun leU32(b: ByteArray, o: Int) = Endian.LE.u32(b, o)
fun leU16(b: ByteArray, o: Int) = Endian.LE.u16(b, o)

/** Small big-endian builder. */
class Out {
    private val s = java.io.ByteArrayOutputStream()
    val size get() = s.size()
    fun u8(v: Int) = apply { s.write(v and 0xFF) }
    fun u16(v: Int) = apply { s.write((v shr 8) and 0xFF); s.write(v and 0xFF) }
    fun u24(v: Int) = apply { s.write((v shr 16) and 0xFF); u16(v and 0xFFFF) }
    fun u32(v: Long) = apply { u16(((v shr 16) and 0xFFFF).toInt()); u16((v and 0xFFFF).toInt()) }
    fun u64(v: Long) = apply { u32(v ushr 32); u32(v and 0xFFFFFFFFL) }
    fun uN(v: Long, n: Int) = apply {
        when (n) { 0 -> {}; 4 -> u32(v); 8 -> u64(v); 2 -> u16(v.toInt()); else -> error("size $n") }
    }
    fun bytes(b: ByteArray) = apply { s.write(b) }
    fun ascii(t: String) = apply { s.write(t.toByteArray(Charsets.ISO_8859_1)) }
    fun toBytes(): ByteArray = s.toByteArray()
}
