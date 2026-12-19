package com.polemarxos.metapin.core

import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.Directory
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import com.polemarxos.metapin.core.container.Heif
import com.polemarxos.metapin.core.container.Jpeg
import com.polemarxos.metapin.core.container.Mkv
import com.polemarxos.metapin.core.container.Mp4
import com.polemarxos.metapin.core.container.Png
import com.polemarxos.metapin.core.container.TiffFile
import com.polemarxos.metapin.core.container.Webp
import com.polemarxos.metapin.core.exif.ExifEditor
import com.polemarxos.metapin.core.exif.T
import com.polemarxos.metapin.core.exif.Tiff
import com.polemarxos.metapin.core.io.Data
import com.polemarxos.metapin.core.io.MemData
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

data class TagGroup(val name: String, val tags: List<Pair<String, String>>)

/** Reads what a file says about itself. */
object MetaReader {

    /** The EXIF block (raw TIFF) of any format the app understands, or null. */
    fun exifOf(d: Data, f: Format): ByteArray? = runCatching {
        when (f) {
            Format.JPEG -> Jpeg.exif(Jpeg.parse(d))
            Format.PNG -> Png.exif(d)
            Format.WEBP -> Webp.exif(d)
            Format.HEIF, Format.AVIF -> Heif.exif(d)
            else -> null
        }
    }.getOrNull()

    fun xmpOf(d: Data, f: Format): String? = runCatching {
        when (f) {
            Format.JPEG -> Jpeg.xmp(Jpeg.parse(d))
            Format.PNG -> Png.xmp(d)
            Format.WEBP -> Webp.xmp(d)
            Format.HEIF, Format.AVIF -> Heif.xmp(d)
            Format.TIFF, Format.DNG -> TiffFile.xmp(d)
            else -> null
        }
    }.getOrNull()

    /** [light] skips the slower full parse (picture size), for indexing many files. */
    fun summary(d: Data, name: String? = null, zone: ZoneId = ZoneId.systemDefault(), light: Boolean = false): Summary {
        val f = Detect.format(d, name)
        return when {
            f == Format.MP4 || f == Format.MOV || f == Format.GP3 -> {
                val i = runCatching { Mp4.read(d) }.getOrDefault(Mp4.Info())
                val taken = i.createdLocal?.toLocalDateTime() ?: i.created?.atZone(zone)?.toLocalDateTime()
                val off = i.createdLocal?.offset ?: i.created?.let { zone.rules.getOffset(it) }
                Summary(f, i.gps, taken, off, width = i.width, height = i.height, durationMs = i.durationMs)
            }
            f == Format.MKV -> {
                val i = runCatching { Mkv.read(d) }.getOrNull()
                Summary(f, taken = i?.created?.atZone(zone)?.toLocalDateTime(), offset = i?.created?.let { zone.rules.getOffset(it) },
                    width = i?.width, height = i?.height, durationMs = i?.durationMs)
            }
            f == Format.TIFF || f == Format.DNG -> fromTiff(f, d, xmpOf(d, f))
            f.kind == Kind.IMAGE && f.writable -> {
                val ex = exifOf(d, f)
                val s = if (ex != null) fromTiff(f, MemData(ex), null) else Summary(f)
                val withXmp = if (s.gps == null) xmpOf(d, f)?.let { xmpGps(it) }?.let { s.copy(gps = it) } ?: s else s
                if (light) withXmp else fillFromExtractor(withXmp, d)
            }
            else -> fromExtractor(f, d)
        }
    }

    private fun fromTiff(f: Format, d: Data, xmp: String?): Summary {
        val t = runCatching { Tiff.parse(d) }.getOrNull() ?: return Summary(f)
        val ex = t.exif
        val g = t.gps
        var gps: GeoPoint? = null
        val lat = t.rationals(g, T.GPS_LAT)
        val lon = t.rationals(g, T.GPS_LON)
        if (lat != null && lon != null && lat.size >= 3 && lon.size >= 3) {
            var la = lat[0] + lat[1] / 60 + lat[2] / 3600
            var lo = lon[0] + lon[1] / 60 + lon[2] / 3600
            if (t.string(g, T.GPS_LAT_REF)?.startsWith("S") == true) la = -la
            if (t.string(g, T.GPS_LON_REF)?.startsWith("W") == true) lo = -lo
            val altR = t.rationals(g, T.GPS_ALT)?.firstOrNull()?.takeIf { !it.isNaN() }
            val alt = altR?.let { if (t.int(g, T.GPS_ALT_REF) == 1L) -it else it }
            val dir = t.rationals(g, T.GPS_DIR)?.firstOrNull()?.takeIf { !it.isNaN() }
            if (!la.isNaN() && !lo.isNaN() && !(la == 0.0 && lo == 0.0) && la in -90.0..90.0 && lo in -180.0..180.0) {
                gps = GeoPoint(la, lo, alt, dir)
            }
        }
        if (gps == null && xmp != null) gps = xmpGps(xmp)
        val taken = ExifEditor.parseDate(t.string(ex, T.DATE_ORIGINAL)) ?: ExifEditor.parseDate(t.string(ex, T.DATE_DIGITIZED))
            ?: ExifEditor.parseDate(t.string(t.ifd0, T.DATETIME))
        val off = (t.string(ex, T.OFFSET_ORIGINAL) ?: t.string(ex, T.OFFSET_TIME))?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() }
        val text = LinkedHashMap<TextField, String>()
        (t.string(t.ifd0, T.ARTIST) ?: t.xpString(t.ifd0, T.XP_AUTHOR))?.let { text[TextField.AUTHOR] = it }
        t.string(t.ifd0, T.COPYRIGHT)?.let { text[TextField.COPYRIGHT] = it }
        (t.string(t.ifd0, T.DESCRIPTION) ?: t.xpString(t.ifd0, T.XP_TITLE))?.let { text[TextField.DESCRIPTION] = it }
        t.string(t.ifd0, T.MAKE)?.let { text[TextField.MAKE] = it }
        t.string(t.ifd0, T.MODEL)?.let { text[TextField.MODEL] = it }
        val exp = t.rationals(ex, T.EXPOSURE)?.firstOrNull()?.takeIf { it > 0 }?.let {
            if (it >= 1) String.format(Locale.US, "%.1f s", it).replace(".0 s", " s") else "1/${(1 / it).roundToInt()} s"
        }
        val fn = t.rationals(ex, T.FNUMBER)?.firstOrNull()?.takeIf { it > 0 }?.let { String.format(Locale.US, "f/%.1f", it) }
        val focal = t.rationals(ex, T.FOCAL)?.firstOrNull()?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f mm", it).replace(".0 mm", " mm") }
        return Summary(
            f, gps, taken, off, text,
            width = t.int(ex, T.PIXEL_X)?.toInt()?.takeIf { it > 0 },
            height = t.int(ex, T.PIXEL_Y)?.toInt()?.takeIf { it > 0 },
            orientation = t.int(t.ifd0, T.ORIENTATION)?.toInt(),
            lens = t.string(ex, T.LENS_MODEL), iso = t.int(ex, T.ISO)?.toString(), exposure = exp, fNumber = fn, focal = focal,
            software = t.string(t.ifd0, T.SOFTWARE),
        )
    }

    /** Location from XMP (exif:GPSLatitude="37,58.5N" or DJI decimals). */
    fun xmpGps(x: String): GeoPoint? {
        fun prop(name: String): String? = Regex("$name\\s*=\\s*\"([^\"]*)\"").find(x)?.groupValues?.get(1)
            ?: Regex("<$name>([^<]*)</$name>").find(x)?.groupValues?.get(1)
        fun ddm(s: String?): Double? {
            s ?: return null
            val m = Regex("^\\s*(\\d+),(\\d+(?:\\.\\d+)?)(?:,(\\d+(?:\\.\\d+)?))?\\s*([NSEW])").find(s) ?: return s.toDoubleOrNull()
            var v = m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 60 + (m.groupValues[3].toDoubleOrNull() ?: 0.0) / 3600
            if (m.groupValues[4] == "S" || m.groupValues[4] == "W") v = -v
            return v
        }
        val lat = ddm(prop("exif:GPSLatitude")) ?: prop("drone-dji:GpsLatitude")?.toDoubleOrNull()
        val lon = ddm(prop("exif:GPSLongitude")) ?: (prop("drone-dji:GpsLongitude") ?: prop("drone-dji:GpsLongtitude"))?.toDoubleOrNull()
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val alt = prop("drone-dji:AbsoluteAltitude")?.toDoubleOrNull()
            ?: prop("exif:GPSAltitude")?.let { a -> a.split('/').let { if (it.size == 2) it[0].toDouble() / it[1].toDouble() else a.toDoubleOrNull() } }
        return GeoPoint(lat, lon, alt)
    }

    private fun stream(d: Data): InputStream = object : InputStream() {
        var pos = 0L
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= d.size) return -1
            val n = d.readAt(pos, b, off, len)
            if (n <= 0) return -1
            pos += n
            return n
        }
        override fun skip(n: Long): Long {
            val k = minOf(n, d.size - pos).coerceAtLeast(0)
            pos += k
            return k
        }
        override fun available(): Int = minOf(Int.MAX_VALUE.toLong(), d.size - pos).toInt()
    }

    private fun extractor(d: Data): com.drew.metadata.Metadata? = runCatching { ImageMetadataReader.readMetadata(stream(d), d.size) }.getOrNull()

    private fun fillFromExtractor(s: Summary, d: Data): Summary {
        if (s.width != null && s.height != null) return s
        val md = extractor(d) ?: return s
        val (w, h) = dims(md)
        return s.copy(width = s.width ?: w, height = s.height ?: h)
    }

    private fun dims(md: com.drew.metadata.Metadata): Pair<Int?, Int?> {
        for (dir in md.directories) {
            val names = dir.tags.associate { it.tagName.lowercase() to it }
            val w = names["image width"] ?: names["width"]
            val h = names["image height"] ?: names["height"]
            if (w != null && h != null) {
                val wi = runCatching { dir.getInt(w.tagType) }.getOrNull()
                val hi = runCatching { dir.getInt(h.tagType) }.getOrNull()
                if (wi != null && hi != null && wi > 0 && hi > 0) return wi to hi
            }
        }
        return null to null
    }

    private fun fromExtractor(f: Format, d: Data): Summary {
        val md = extractor(d) ?: return Summary(f)
        val gps = md.getFirstDirectoryOfType(GpsDirectory::class.java)?.geoLocation?.takeIf { !it.isZero }?.let {
            runCatching { GeoPoint(it.latitude, it.longitude) }.getOrNull()
        }
        val ex = md.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)
        val i0 = md.getFirstDirectoryOfType(ExifIFD0Directory::class.java)
        val taken = ex?.getString(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL)?.let { ExifEditor.parseDate(it) }
        val text = LinkedHashMap<TextField, String>()
        i0?.getString(ExifIFD0Directory.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() }?.let { text[TextField.MAKE] = it }
        i0?.getString(ExifIFD0Directory.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let { text[TextField.MODEL] = it }
        i0?.getString(ExifIFD0Directory.TAG_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }?.let { text[TextField.AUTHOR] = it }
        i0?.getString(ExifIFD0Directory.TAG_COPYRIGHT)?.trim()?.takeIf { it.isNotEmpty() }?.let { text[TextField.COPYRIGHT] = it }
        val (w, h) = dims(md)
        return Summary(f, gps, taken, text = text, width = w, height = h,
            iso = ex?.getString(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT),
            exposure = ex?.getDescription(ExifSubIFDDirectory.TAG_EXPOSURE_TIME),
            fNumber = ex?.getDescription(ExifSubIFDDirectory.TAG_FNUMBER),
            focal = ex?.getDescription(ExifSubIFDDirectory.TAG_FOCAL_LENGTH),
            lens = ex?.getString(ExifSubIFDDirectory.TAG_LENS_MODEL))
    }

    /** Every tag, grouped, for the "All tags" page. */
    fun allTags(d: Data, name: String? = null): List<TagGroup> {
        val f = Detect.format(d, name)
        val out = ArrayList<TagGroup>()
        if (f == Format.MKV) {
            runCatching { Mkv.read(d) }.getOrNull()?.let { out += TagGroup("Matroska", it.tags.filter { t -> t.second.isNotBlank() }) }
            return out
        }
        val md = extractor(d) ?: return out
        val seen = HashMap<String, Int>()
        for (dir: Directory in md.directories) {
            val tags = dir.tags.mapNotNull { t ->
                val v = runCatching { t.description }.getOrNull()?.trim()
                if (v.isNullOrEmpty() || v.length > 2000) null else t.tagName to v
            }
            if (tags.isEmpty()) continue
            val n = dir.name
            val k = (seen[n] ?: 0) + 1
            seen[n] = k
            out += TagGroup(if (k == 1) n else "$n ($k)", tags)
        }
        return out
    }

    @Suppress("unused") private fun ldt(t: LocalDateTime) = t
}
