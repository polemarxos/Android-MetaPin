package com.polemarxos.metapin.core

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import javax.xml.parsers.SAXParserFactory

/** GPX tracks, and finding where a photo was taken from the time it was taken. */
object Gpx {
    data class Pt(val time: Instant, val lat: Double, val lon: Double, val ele: Double?)

    class Track(val points: List<Pt>, val name: String?) {
        val start get() = points.firstOrNull()?.time
        val end get() = points.lastOrNull()?.time
    }

    fun parse(input: InputStream): Track {
        val pts = ArrayList<Pt>()
        var name: String? = null
        val f = SAXParserFactory.newInstance()
        f.isNamespaceAware = true
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        f.newSAXParser().parse(input, object : DefaultHandler() {
            var lat = Double.NaN; var lon = Double.NaN; var ele: Double? = null; var time: Instant? = null
            var inPt = false
            val text = StringBuilder()
            var depthName = false

            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                text.setLength(0)
                when (local) {
                    "trkpt", "rtept", "wpt" -> {
                        inPt = true
                        lat = a.getValue("lat")?.toDoubleOrNull() ?: Double.NaN
                        lon = a.getValue("lon")?.toDoubleOrNull() ?: Double.NaN
                        ele = null; time = null
                    }
                    "name" -> depthName = !inPt && name == null
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) { text.append(ch, start, length) }

            override fun endElement(uri: String?, local: String, q: String?) {
                val t = text.toString().trim()
                when (local) {
                    "ele" -> if (inPt) ele = t.toDoubleOrNull()
                    "time" -> if (inPt) time = parseTime(t)
                    "name" -> if (depthName && t.isNotEmpty()) { name = t; depthName = false }
                    "trkpt", "rtept", "wpt" -> {
                        inPt = false
                        val tm = time
                        if (tm != null && !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0) pts += Pt(tm, lat, lon, ele)
                    }
                }
                text.setLength(0)
            }
        })
        return Track(pts.sortedBy { it.time }, name)
    }

    private fun parseTime(s: String): Instant? = runCatching { Instant.parse(s) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC) }.getOrNull()

    /**
     * Where the track was at [t]: in between two points it is interpolated (when they are at most [maxGapSec] apart);
     * before the start or after the end the nearest point is used if it is that close.
     */
    fun locate(track: Track, t: Instant, maxGapSec: Long): GeoPoint? {
        val p = track.points
        if (p.isEmpty()) return null
        var lo = 0; var hi = p.size - 1
        if (t <= p[0].time) return p[0].takeIf { secs(t, it.time) <= maxGapSec }?.let { GeoPoint(it.lat, it.lon, it.ele) }
        if (t >= p[hi].time) return p[hi].takeIf { secs(t, it.time) <= maxGapSec }?.let { GeoPoint(it.lat, it.lon, it.ele) }
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (p[mid].time <= t) lo = mid else hi = mid
        }
        val a = p[lo]; val b = p[hi]
        val span = secs(a.time, b.time).toDouble()
        if (span > maxGapSec) {
            val near = if (secs(t, a.time) <= secs(t, b.time)) a else b
            return near.takeIf { secs(t, it.time) <= maxGapSec }?.let { GeoPoint(it.lat, it.lon, it.ele) }
        }
        val f = if (span == 0.0) 0.0 else (t.toEpochMilli() - a.time.toEpochMilli()) / 1000.0 / span
        val ele = if (a.ele != null && b.ele != null) a.ele + (b.ele - a.ele) * f else a.ele ?: b.ele
        return GeoPoint(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, ele)
    }

    private fun secs(a: Instant, b: Instant) = kotlin.math.abs(a.epochSecond - b.epochSecond)
}
