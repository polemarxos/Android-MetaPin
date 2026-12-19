package com.polemarxos.metapin.core.io

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Random-access bytes: a file opened read/write, or a growable buffer in memory.
 * Every container writer works on this, so the same code runs on Android (file descriptors)
 * and in JVM tests (plain files).
 */
interface Data : Closeable {
    val size: Long

    /** Reads up to [len] bytes at [pos]; returns how many were read (0 at the end). */
    fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int

    fun writeAt(pos: Long, buf: ByteArray, off: Int = 0, len: Int = buf.size)

    fun truncate(newSize: Long)

    override fun close() {}

    fun readFully(pos: Long, len: Int): ByteArray {
        val b = ByteArray(len)
        var done = 0
        while (done < len) {
            val n = readAt(pos + done, b, done, len - done)
            if (n <= 0) throw EOFException("Unexpected end of file at ${pos + done}")
            done += n
        }
        return b
    }

    /** Reads what is there, at most [len] bytes. */
    fun readUpTo(pos: Long, len: Int): ByteArray {
        val n = minOf(len.toLong(), (size - pos).coerceAtLeast(0)).toInt()
        return if (n == 0) ByteArray(0) else readFully(pos, n)
    }

    fun append(buf: ByteArray) = writeAt(size, buf)

    /** Copies [len] bytes from [src] at [srcPos] into this at [dstPos], in blocks. */
    fun copyFrom(src: Data, srcPos: Long, dstPos: Long, len: Long) {
        val buf = ByteArray(256 * 1024)
        var done = 0L
        while (done < len) {
            val n = minOf(buf.size.toLong(), len - done).toInt()
            var got = 0
            while (got < n) {
                val r = src.readAt(srcPos + done + got, buf, got, n - got)
                if (r <= 0) throw EOFException("Unexpected end of file")
                got += r
            }
            writeAt(dstPos + done, buf, 0, n)
            done += n
        }
    }

    fun zero(pos: Long, len: Long) {
        if (len <= 0) return
        val z = ByteArray(minOf(len, 64 * 1024L).toInt())
        var done = 0L
        while (done < len) {
            val n = minOf(z.size.toLong(), len - done).toInt()
            writeAt(pos + done, z, 0, n)
            done += n
        }
    }
}

/** Growable in-memory bytes. */
class MemData(initial: ByteArray = ByteArray(0)) : Data {
    private var buf: ByteArray = initial.copyOf(maxOf(initial.size, 16))
    private var len: Int = initial.size

    override val size: Long get() = len.toLong()

    override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= this.len) return 0
        val n = minOf(len.toLong(), this.len - pos).toInt()
        System.arraycopy(this.buf, pos.toInt(), buf, off, n)
        return n
    }

    override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) {
        val end = pos + len
        if (end > Int.MAX_VALUE - 16) throw IOException("Too large for memory")
        if (end > this.buf.size) this.buf = this.buf.copyOf(maxOf(end.toInt(), this.buf.size * 2))
        if (pos > this.len) java.util.Arrays.fill(this.buf, this.len, pos.toInt(), 0)
        System.arraycopy(buf, off, this.buf, pos.toInt(), len)
        if (end > this.len) this.len = end.toInt()
    }

    override fun truncate(newSize: Long) {
        if (newSize < len) len = newSize.toInt()
    }

    fun bytes(): ByteArray = buf.copyOf(len)
}

/** A file on disk (JVM tests, cache files and backups on Android). */
class FileData(file: File, writable: Boolean = true) : Data {
    private val raf = RandomAccessFile(file, if (writable) "rw" else "r")
    override val size: Long get() = raf.length()
    override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        raf.seek(pos)
        val n = raf.read(buf, off, len)
        return if (n < 0) 0 else n
    }
    override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) {
        raf.seek(pos); raf.write(buf, off, len)
    }
    override fun truncate(newSize: Long) = raf.setLength(newSize)
    override fun close() = raf.close()
}

/** A window of another [Data]: offset 0 here is [base] there. Writes past the end grow the parent. */
class SubData(private val parent: Data, private val base: Long, private var length: Long) : Data {
    override val size: Long get() = length
    override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= length) return 0
        return parent.readAt(base + pos, buf, off, minOf(len.toLong(), length - pos).toInt())
    }
    override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) {
        parent.writeAt(base + pos, buf, off, len)
        if (pos + len > length) length = pos + len
    }
    override fun truncate(newSize: Long) {
        if (newSize < length) length = newSize
    }
}

/** Writes everything of [src] into [dst] from the start and cuts [dst] to the same size. */
fun copyAll(src: Data, dst: Data) {
    dst.copyFrom(src, 0, 0, src.size)
    dst.truncate(src.size)
}
