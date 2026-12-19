package com.polemarxos.metapin.core

import com.polemarxos.metapin.core.TestUtil.ATHENS
import com.polemarxos.metapin.core.TestUtil.SOUTH_WEST
import com.polemarxos.metapin.core.io.FileData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import kotlin.math.abs

class CoreTests {
    private val dir = File(javaClass.classLoader!!.getResource("fixtures")!!.toURI())
    private val out = File(System.getProperty("java.io.tmpdir"), "metapin-core-tests").apply { deleteRecursively(); mkdirs() }
    private val writable = dir.listFiles()!!.filter { it.extension != "webm" }.sortedBy { it.name }

    private fun near(a: Double, b: Double, tol: Double = 1e-5) = assertTrue("$a vs $b", abs(a - b) < tol)

    @Test fun formatsAreDetected() {
        val want = mapOf("plain.jpg" to Format.JPEG, "exif.png" to Format.PNG, "lossy.webp" to Format.WEBP, "exif.heic" to Format.HEIF,
            "exif.avif" to Format.AVIF, "exif.tif" to Format.TIFF, "gps.mp4" to Format.MP4, "apple.mov" to Format.MOV,
            "plain.3gp" to Format.GP3, "plain.webm" to Format.MKV, "motion.jpg" to Format.JPEG)
        for ((n, f) in want) FileData(File(dir, n), false).use { assertEquals(n, f, Detect.format(it, n)) }
    }

    @Test fun setLocationEverywhere() {
        for (src in writable) for (p in listOf(ATHENS, SOUTH_WEST)) {
            val dst = File(out, "gps/${p.lat}/${src.name}")
            val (f, changed) = TestUtil.edit(src, dst, MetaEdit(gps = GpsChange.Set(p)))
            assertTrue(src.name, changed)
            val s = TestUtil.summary(dst)
            assertNotNull(src.name, s.gps)
            val tol = if (f.isVideo) 1e-4 else 1e-6
            near(p.lat, s.gps!!.lat, tol); near(p.lon, s.gps!!.lon, tol)
            if (p.alt != null && f != Format.GP3 && !f.isVideo) near(p.alt!!, s.gps!!.alt!!, 1e-3)
            if (p.direction != null && !f.isVideo) near(p.direction!!, s.gps!!.direction!!, 1e-2)
            // Same edit again changes nothing.
            FileData(dst).use { d -> assertFalse(src.name, MetaWriter.apply(d, f, MetaEdit(gps = GpsChange.Set(p)), { FileData(File.createTempFile("xxx", ".tmp")) })) }
            decodes(dst, f)
        }
    }

    @Test fun removeLocationEverywhere() {
        for (src in writable) {
            val dst = File(out, "nogps/${src.name}")
            TestUtil.edit(src, dst, MetaEdit(gps = GpsChange.Set(ATHENS)))
            val (f, changed) = TestUtil.edit(dst, File(out, "nogps2/${src.name}"), MetaEdit(gps = GpsChange.Remove))
            assertTrue(src.name, changed)
            val s = TestUtil.summary(File(out, "nogps2/${src.name}"))
            assertNull(src.name, s.gps)
            // The old numbers must not be anywhere in the file (blanked, not just unlinked) – check the XMP text form too.
            val bytes = File(out, "nogps2/${src.name}").readBytes()
            val text = String(bytes, Charsets.ISO_8859_1)
            assertFalse(src.name, text.contains("+37.9715"))
            assertFalse(src.name, text.contains("GPSLatitude=\"37"))
            decodes(File(out, "nogps2/${src.name}"), f)
        }
    }

    @Test fun textAndDates() {
        for (src in writable) {
            val dst = File(out, "text/${src.name}")
            val (f, changed) = TestUtil.edit(src, dst, TestUtil.scenarios.first { it.first == "text" }.second)
            val s = TestUtil.summary(dst)
            if (f.supportsText) {
                assertTrue(src.name, changed)
                assertEquals(src.name, "Γιώργος Παπαδόπουλος", s.text[TextField.AUTHOR])
                assertEquals("17 Ultra", s.text[TextField.MODEL])
                assertEquals("© 2026 MetaPin", s.text[TextField.COPYRIGHT])
            }
            val d2 = File(out, "date/${src.name}")
            TestUtil.edit(src, d2, TestUtil.scenarios.first { it.first == "date" }.second)
            val s2 = TestUtil.summary(d2)
            assertEquals(src.name, LocalDateTime.of(2024, 8, 15, 19, 30, 5), s2.taken)
            decodes(d2, f)
        }
    }

    @Test fun shiftKeepsTheRest() {
        for (src in writable.filter { it.name.startsWith("exif") || it.name.endsWith("mp4") || it.name.endsWith("mov") }) {
            val before = TestUtil.summary(src)
            val dst = File(out, "shift/${src.name}")
            TestUtil.edit(src, dst, MetaEdit(date = DateChange.Shift(3661)))
            val after = TestUtil.summary(dst)
            assertEquals(src.name, before.taken!!.plusSeconds(3661), after.taken)
            assertEquals(src.name, before.gps, after.gps)
        }
    }

    @Test fun stripKeepsOrientation() {
        for (src in writable) {
            val dst = File(out, "strip/${src.name}")
            val (f, _) = TestUtil.edit(src, dst, MetaEdit(stripAll = true))
            val s = TestUtil.summary(dst)
            assertNull(src.name, s.gps)
            assertTrue(src.name, s.text.isEmpty())
            if (src.name.startsWith("exif") && f in setOf(Format.JPEG, Format.PNG, Format.WEBP)) assertEquals(src.name, 6, s.orientation)
            decodes(dst, f)
        }
    }

    @Test fun motionPhotoVideoLocationFollows() {
        val src = File(dir, "motion.jpg")
        val dst = File(out, "motion/motion.jpg")
        TestUtil.edit(src, dst, MetaEdit(gps = GpsChange.Remove))
        val text = String(dst.readBytes(), Charsets.ISO_8859_1)
        assertFalse(text.contains("loci"))
        assertTrue(dst.length() > 12000) // video kept
    }

    @Test fun xmpLocationFollows() {
        val src = File(dir, "exif.jpg")
        val dst = File(out, "xmp/exif.jpg")
        TestUtil.edit(src, dst, MetaEdit(gps = GpsChange.Set(ATHENS)))
        val x = FileData(dst, false).use { MetaReader.xmpOf(it, Format.JPEG) }!!
        assertTrue(x, x.contains("exif:GPSLatitude=\"37,58."))
        assertFalse(x.contains("Pittsburgh"))
        assertEquals(ATHENS.lat, MetaReader.xmpGps(x)!!.lat, 1e-5)
    }

    private fun decodes(f: File, fmt: Format) {
        if (fmt == Format.JPEG || fmt == Format.PNG) {
            // javax.imageio is on the test JVM but not in android.jar
            val read = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java)
            assertNotNull(f.name, read.invoke(null, f))
        }
    }

    @Test fun coordinates() {
        fun ok(s: String, lat: Double, lon: Double) {
            val r = Coords.parse(s)
            assertTrue("$s → $r", r is Coords.Result.Ok)
            val p = (r as Coords.Result.Ok).point
            near(lat, p.lat, 1e-4); near(lon, p.lon, 1e-4)
        }
        ok("37.975512, 23.73487", 37.975512, 23.73487)
        ok("37.975512 23.73487", 37.975512, 23.73487)
        ok("-33.8568, 151.2153", -33.8568, 151.2153)
        ok("37,975512; 23,73487", 37.975512, 23.73487)
        ok("37°58'31.8\"N 23°44'05.5\"E", 37.975500, 23.734861)
        ok("37°58′31.8″N, 23°44′05.5″E", 37.975500, 23.734861)
        ok("N 37° 58.530 E 23° 44.092", 37.97550, 23.734867)
        ok("37 58.530 S 23 44.092 W", -37.97550, -23.734867)
        ok("23°44'05.5\"E 37°58'31.8\"N", 37.975500, 23.734861)
        ok("https://www.google.com/maps/place/Acropolis/@37.9715323,23.7257492,17z/data=!3m1!4b1!4m6!3m5!1s0x14a1bd1f067043f1:0x2736354576668ddd!8m2!3d37.9715285!4d23.7267403", 37.9715285, 23.7267403)
        ok("https://maps.google.com/?q=37.9715,23.7267", 37.9715, 23.7267)
        ok("https://www.google.com/maps/search/?api=1&query=37.9715%2C23.7267", 37.9715, 23.7267)
        ok("https://www.openstreetmap.org/?mlat=37.97153&mlon=23.72675#map=17/37.97153/23.72675", 37.97153, 23.72675)
        ok("https://www.openstreetmap.org/#map=16/37.9715/23.7267", 37.9715, 23.7267)
        ok("geo:37.9715,23.7267?z=17", 37.9715, 23.7267)
        ok("geo:0,0?q=37.9715,23.7267(Acropolis)", 37.9715, 23.7267)
        ok("https://maps.apple.com/?ll=37.9715,23.7267&q=Acropolis", 37.9715, 23.7267)
        ok("Acropolis of Athens https://maps.google.com/?q=37.9715,23.7267", 37.9715, 23.7267)
        ok("Β 37.9715 Α 23.7267", 37.9715, 23.7267)
        assertTrue(Coords.parse("https://maps.app.goo.gl/abcdEFGH") is Coords.Result.Resolve)
        assertTrue(Coords.parse("hello") is Coords.Result.Fail)
        assertTrue(Coords.parse("95, 23") is Coords.Result.Fail)
    }

    @Test fun gpx() {
        val xml = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>Walk</name><trkseg>
            <trkpt lat="37.0" lon="23.0"><ele>100</ele><time>2024-08-15T16:00:00Z</time></trkpt>
            <trkpt lat="37.1" lon="23.2"><ele>200</ele><time>2024-08-15T16:10:00Z</time></trkpt>
            <trkpt lat="38.0" lon="24.0"><time>2024-08-15T18:00:00.000+00:00</time></trkpt>
            </trkseg></trk></gpx>"""
        val t = Gpx.parse(xml.byteInputStream())
        assertEquals("Walk", t.name)
        assertEquals(3, t.points.size)
        val p = Gpx.locate(t, java.time.Instant.parse("2024-08-15T16:05:00Z"), 600)!!
        near(37.05, p.lat); near(23.1, p.lon); near(150.0, p.alt!!)
        assertNull(Gpx.locate(t, java.time.Instant.parse("2024-08-15T17:00:00Z"), 600))
        assertNotNull(Gpx.locate(t, java.time.Instant.parse("2024-08-15T15:55:00Z"), 600))
        assertNull(Gpx.locate(t, java.time.Instant.parse("2024-08-15T15:40:00Z"), 600))
    }

    @Test fun iso6709() {
        assertEquals("+37.9715+023.7258+156.500/", com.polemarxos.metapin.core.container.Mp4.iso6709(ATHENS.copy(direction = null)))
        val p = com.polemarxos.metapin.core.container.Mp4.parseIso6709("+3758.29+02343.55/")!!
        near(37.971500, p.lat, 1e-4); near(23.725833, p.lon, 1e-4)
    }
}
