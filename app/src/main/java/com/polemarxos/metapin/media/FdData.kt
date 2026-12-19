package com.polemarxos.metapin.media

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import com.polemarxos.metapin.core.io.Data
import java.io.IOException

/** A content URI's file descriptor as random-access [Data] (pread / pwrite / ftruncate). */
class FdData(private val pfd: ParcelFileDescriptor) : Data {
    private val fd = pfd.fileDescriptor

    override val size: Long
        get() = try { Os.fstat(fd).st_size } catch (e: ErrnoException) { throw IOException(e) }

    override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int =
        try { Os.pread(fd, buf, off, len, pos) } catch (e: ErrnoException) { throw IOException(e) }

    override fun writeAt(pos: Long, buf: ByteArray, off: Int, len: Int) {
        var done = 0
        try {
            while (done < len) {
                val n = Os.pwrite(fd, buf, off + done, len - done, pos + done)
                if (n <= 0) throw IOException("Write failed")
                done += n
            }
        } catch (e: ErrnoException) { throw IOException(e) }
    }

    override fun truncate(newSize: Long) {
        try { Os.ftruncate(fd, newSize) } catch (e: ErrnoException) { throw IOException(e) }
    }

    override fun close() {
        runCatching { Os.fsync(fd) }
        pfd.close()
    }

    /** False for pipes and sockets (some cloud providers), which can't be read at random positions. */
    fun seekable(): Boolean = try { Os.lseek(fd, 0, android.system.OsConstants.SEEK_CUR); true } catch (e: ErrnoException) { false }
}
