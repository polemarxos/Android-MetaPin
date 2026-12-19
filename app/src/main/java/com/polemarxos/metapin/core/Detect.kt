package com.polemarxos.metapin.core

import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.ascii

object Detect {
    private val heifBrands = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "mif2", "hevm", "hevs")
    private val avifBrands = setOf("avif", "avis")
    private val qtBrands = setOf("qt  ")
    private val gpBrands = setOf("3gp4", "3gp5", "3gp6", "3gp7", "3gp8", "3gp9", "3g2a", "3g2b", "3g2c", "3ge6", "3ge7", "3gg6")

    fun format(d: Data, name: String? = null): Format {
        val h = d.readUpTo(0, 64)
        if (h.size < 4) return Format.UNKNOWN
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        fun at(o: Int, s: String) = h.size >= o + s.length && h.ascii(o, s.length) == s
        val b0 = h[0].toInt() and 0xFF
        val b1 = h[1].toInt() and 0xFF
        return when {
            b0 == 0xFF && b1 == 0xD8 -> Format.JPEG
            at(0, "\u0089PNG") -> Format.PNG
            at(0, "RIFF") && at(8, "WEBP") -> Format.WEBP
            at(0, "RIFF") && at(8, "AVI ") -> Format.AVI
            at(0, "GIF8") -> Format.GIF
            at(0, "BM") && ext == "bmp" -> Format.BMP
            at(0, "8BPS") -> Format.PSD
            b0 == 0 && b1 == 0 && (h[2].toInt() == 1 || h[2].toInt() == 2) && h[3].toInt() == 0 && ext in setOf("ico", "cur") -> Format.ICO
            b0 == 0x1A && b1 == 0x45 && (h[2].toInt() and 0xFF) == 0xDF && (h[3].toInt() and 0xFF) == 0xA3 -> Format.MKV
            at(0, "II*\u0000") || at(0, "MM\u0000*") -> tiffKind(d, ext)
            at(0, "IIRO") || at(0, "IIU\u0000") || at(0, "MMOR") || at(0, "FUJIFILM") -> Format.RAW
            at(4, "ftyp") -> isoKind(h, ext)
            at(4, "moov") || at(4, "mdat") || at(4, "wide") || at(4, "free") || at(4, "skip") -> if (ext == "mov") Format.MOV else Format.MP4
            else -> Format.UNKNOWN
        }
    }

    private fun tiffKind(d: Data, ext: String): Format {
        if (ext in setOf("cr2", "nef", "nrw", "arw", "srf", "sr2", "pef", "erf", "kdc", "dcr", "mos", "3fr", "iiq", "srw", "orf", "rw2", "raf", "x3f")) return Format.RAW
        if (ext == "dng") return Format.DNG
        val h = d.readUpTo(0, 16)
        if (h.size >= 10 && h.ascii(8, 2) == "CR") return Format.RAW
        return try {
            val t = com.polemarxos.metapin.core.exif.Tiff.parse(d)
            if (t.ifd0.has(0xC612)) Format.DNG else if (ext in setOf("tif", "tiff", "")) Format.TIFF else Format.RAW
        } catch (e: Exception) {
            Format.UNKNOWN
        }
    }

    private fun isoKind(h: ByteArray, ext: String): Format {
        val major = h.ascii(8, 4)
        val brands = mutableSetOf(major)
        val boxSize = com.polemarxos.metapin.core.io.beU32(h, 0).toInt()
        var o = 16
        while (o + 4 <= minOf(boxSize, h.size)) { brands += h.ascii(o, 4); o += 4 }
        return when {
            major == "crx " -> Format.RAW // Canon CR3
            major in avifBrands -> Format.AVIF
            major in heifBrands -> Format.HEIF
            major in qtBrands -> Format.MOV
            major in gpBrands -> Format.GP3
            brands.any { it in avifBrands } && brands.none { it.startsWith("iso") || it.startsWith("mp4") } -> Format.AVIF
            brands.any { it in heifBrands } && brands.none { it.startsWith("mp4") || it.startsWith("iso") } -> Format.HEIF
            ext == "mov" -> Format.MOV
            ext in setOf("3gp", "3g2") -> Format.GP3
            ext in setOf("heic", "heif", "hif") -> Format.HEIF
            ext == "avif" -> Format.AVIF
            else -> Format.MP4
        }
    }
}
