package com.polemarxos.metapin.core.exif

import com.polemarxos.metapin.core.GeoPoint
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Keeps the location in XMP in step with EXIF. Many apps also read XMP, so a location that is
 * removed from EXIF but left in XMP would still show up. Works on the text, so the rest stays exactly as it was.
 */
object Xmp {
    private const val NAME = "[A-Za-z][\\w.-]*"
    private val gpsProps = listOf("exif:GPS$NAME", "drone-dji:Gps$NAME", "drone-dji:\\w*Altitude", "drone-dji:Gimbal\\w*Degree",
        "drone-dji:Flight\\w*Degree", "photoshop:City", "photoshop:State", "photoshop:Country",
        "Iptc4xmpCore:Location", "Iptc4xmpCore:CountryCode", "Iptc4xmpExt:LocationShown", "Iptc4xmpExt:LocationCreated",
        "exifEX:GPS$NAME", "Camera:GPS$NAME")

    fun hasGps(xml: String) = Regex("(exif:GPSLatitude|drone-dji:GpsLatitude)").containsMatchIn(xml)

    /** Removes every location property (attribute or element form). */
    fun removeGps(xml: String): String {
        var s = xml
        for (p in gpsProps) {
            // attribute:  exif:GPSLatitude="..."
            s = s.replace(Regex("\\s$p\\s*=\\s*(\"[^\"]*\"|'[^']*')"), "")
            // element with content (possibly nested, e.g. rdf:Seq): <exif:GPSLatitude>...</exif:GPSLatitude>
            s = s.replace(Regex("<($p)(\\s[^>]*)?>[\\s\\S]*?</\\1>"), "")
            // empty element: <exif:GPSLatitude/>
            s = s.replace(Regex("<$p(\\s[^>]*)?/>"), "")
        }
        return s
    }

    /** Updates location values that are already there; adds nothing new. */
    fun setGps(xml: String, p: GeoPoint): String {
        var s = xml
        s = setProp(s, "exif:GPSLatitude", ddm(p.lat, 'N', 'S'))
        s = setProp(s, "exif:GPSLongitude", ddm(p.lon, 'E', 'W'))
        s = setProp(s, "drone-dji:GpsLatitude", fmt(p.lat))
        s = setProp(s, "drone-dji:GpsLongitude", fmt(p.lon))
        s = setProp(s, "drone-dji:GpsLongtitude", fmt(p.lon)) // DJI's own spelling
        if (p.alt != null) {
            s = setProp(s, "exif:GPSAltitude", "${Math.round(abs(p.alt) * 1000)}/1000")
            s = setProp(s, "exif:GPSAltitudeRef", if (p.alt < 0) "1" else "0")
            s = setProp(s, "drone-dji:AbsoluteAltitude", String.format(Locale.US, "%+.3f", p.alt))
        }
        // Address fields belong to the old place: drop them.
        for (q in listOf("photoshop:City", "photoshop:State", "photoshop:Country", "Iptc4xmpCore:Location", "Iptc4xmpCore:CountryCode")) {
            s = s.replace(Regex("\\s$q\\s*=\\s*(\"[^\"]*\"|'[^']*')"), "")
            s = s.replace(Regex("<($q)(\\s[^>]*)?>[\\s\\S]*?</\\1>"), "")
        }
        return s
    }

    private fun setProp(s: String, prop: String, value: String): String {
        var r = s.replace(Regex("($prop\\s*=\\s*)(\"[^\"]*\"|'[^']*')")) { "${it.groupValues[1]}\"$value\"" }
        r = r.replace(Regex("(<$prop(\\s[^>]*)?>)[^<]*(</$prop>)")) { "${it.groupValues[1]}$value${it.groupValues[3]}" }
        return r
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.7f", v)

    /** XMP's GPS format: "37,58.53100N". */
    fun ddm(v: Double, pos: Char, neg: Char): String {
        val a = abs(v)
        val d = floor(a).toInt()
        val m = (a - d) * 60
        return String.format(Locale.US, "%d,%.6f%c", d, m, if (v >= 0) pos else neg)
    }
}
