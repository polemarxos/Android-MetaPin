package com.polemarxos.metapin

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.polemarxos.metapin.core.Format
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.Gpx
import com.polemarxos.metapin.core.Summary
import com.polemarxos.metapin.core.TagGroup
import com.polemarxos.metapin.core.TextField
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.HistoryEntry
import com.polemarxos.metapin.data.Settings
import com.polemarxos.metapin.data.ThemeMode
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.ui.GpxMatch
import com.polemarxos.metapin.ui.MetaTheme
import com.polemarxos.metapin.ui.Status
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.random.Random

/** Demo data for screenshots: a Greek summer in a gallery. */
object Demo {
    private val places = listOf(
        GeoPoint(36.4618, 25.3753, 112.0, 285.0), GeoPoint(37.9715, 23.7267, 156.0), GeoPoint(39.7217, 21.6306, 610.0),
        GeoPoint(37.5675, 22.8017, 20.0), GeoPoint(39.6243, 19.9217, 8.0), GeoPoint(40.6264, 22.9484, 15.0),
        GeoPoint(35.3387, 25.1442, 40.0), GeoPoint(36.8930, 27.2878, 5.0), GeoPoint(38.0367, 24.5079, 2.0),
    )
    private val buckets = listOf("Camera", "Camera", "Camera", "WhatsApp Images", "Camera", "Screenshots")

    val items: List<MediaItem> = (0 until 24).map { i ->
        val video = i % 7 == 3
        val day = 14 - i / 4
        MediaItem(
            uri = Uri.parse("content://media/external/images/media/${1000 + i}"),
            name = if (video) "VID_202608${day}_19${10 + i}22.mp4" else "IMG_202608${day}_18${10 + i}07.jpg",
            mime = if (video) "video/mp4" else "image/jpeg",
            size = 3_200_000L + i * 117_000,
            isVideo = video,
            id = 1000L + i,
            modified = 1_786_000_000L - i * 3600,
            taken = 1_786_000_000_000L - i * 3_600_000L,
            bucket = buckets[i % buckets.size],
            relPath = "DCIM/Camera/",
            durationMs = if (video) 14_000L + i * 1000 else null,
        )
    }

    val geo: Map<String, GeoIndex.Loc?> = items.mapIndexed { i, it ->
        it.key to if (i % 5 == 4) null else places[i % places.size].let { p -> GeoIndex.Loc(p.lat + i * 0.0004, p.lon + i * 0.0003) }
    }.toMap()

    val summary = Summary(
        Format.JPEG, places[0], LocalDateTime.of(2026, 8, 14, 20, 31, 7), ZoneOffset.ofHours(3),
        mapOf(TextField.AUTHOR to "Maria K.", TextField.COPYRIGHT to "© 2026 Maria K.", TextField.MAKE to "Xiaomi", TextField.MODEL to "17 Ultra"),
        width = 8192, height = 6144, orientation = 1, lens = "Leica Summilux 23mm f/1.63", iso = "50", exposure = "1/320 s",
        fNumber = "f/1.6", focal = "6.9 mm", software = "HyperOS 3",
    )
    const val ADDRESS = "Oia, Santorini, South Aegean, Greece"

    val tags = listOf(
        TagGroup("Exif IFD0", listOf("Make" to "Xiaomi", "Model" to "17 Ultra", "Orientation" to "Top, left side (Horizontal / normal)",
            "Date/Time" to "2026:08:14 20:31:07", "Artist" to "Maria K.", "Copyright" to "© 2026 Maria K.")),
        TagGroup("Exif SubIFD", listOf("Exposure Time" to "1/320 sec", "F-Number" to "f/1.6", "ISO Speed Ratings" to "50",
            "Date/Time Original" to "2026:08:14 20:31:07", "Offset Time Original" to "+03:00", "Focal Length" to "6.9 mm",
            "Lens Model" to "Leica Summilux 23mm f/1.63")),
        TagGroup("GPS", listOf("GPS Latitude" to "36° 27' 42.48\"", "GPS Longitude" to "25° 22' 31.08\"", "GPS Altitude" to "112 metres",
            "GPS Img Direction" to "285 degrees")),
        TagGroup("File Type", listOf("Detected File Type Name" to "JPEG", "Detected MIME Type" to "image/jpeg")),
    )

    val now: Long = 1_786_100_000_000L
    val history = listOf(
        HistoryEntry(1, now - 60_000, items[0].name, items[0].uri.toString(), "GPS", "", "b1", 3_400_000),
        HistoryEntry(2, now - 3_600_000, items[2].name, items[2].uri.toString(), "DATE", "", "b2", 3_400_000),
        HistoryEntry(3, now - 7_200_000, items[5].name, items[5].uri.toString(), "NOGPS", "", null, 3_400_000, undone = true),
        HistoryEntry(4, now - 86_400_000, items[8].name, items[8].uri.toString(), "TEXT", "", "b4", 3_400_000),
        HistoryEntry(5, now - 90_000_000, "IMG_20260810_181007_MetaPin.jpg", items[9].uri.toString(), "STRIP", "", null, 3_400_000, copy = true),
    )

    val track: Gpx.Track = run {
        val start = Instant.parse("2026-08-14T14:00:00Z")
        val pts = (0..120).map { k ->
            val t = k / 120.0
            Gpx.Pt(start.plusSeconds(k * 60L), 36.4618 - 0.04 * t + 0.004 * kotlin.math.sin(t * 9), 25.3753 + 0.05 * t, 100.0 + 50 * t)
        }
        Gpx.Track(pts, "Oia → Fira walk")
    }
    val gpxMatches = items.take(6).mapIndexed { i, it ->
        GpxMatch(it, LocalDateTime.of(2026, 8, 14, 17, 10 + i * 9), if (i == 5) null else GeoPoint(36.4618 - 0.006 * i, 25.3753 + 0.007 * i))
    }

    val settings = Settings(dynamicColor = false, copied = places[1])
    val status = Status(media = true, mediaLocation = true, manageMedia = false, version = "1.0.0")

    /** A made-up landscape per file, so the gallery looks like photos without shipping any. */
    fun thumb(item: MediaItem): Bitmap {
        val r = Random(item.id)
        val w = 256; val h = 256
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val skies = listOf(0xFF7DD3FC to 0xFFE0F2FE, 0xFFFB923C to 0xFFFDE68A, 0xFF60A5FA to 0xFFBFDBFE, 0xFFF472B6 to 0xFFFCD34D, 0xFF38BDF8 to 0xFFA5F3FC)
        val (s1, s2) = skies[r.nextInt(skies.size)]
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), s1.toInt(), s2.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0xFFFFF7D6.toInt(); c.drawCircle(60f + r.nextInt(140), 60f + r.nextInt(40), 22f + r.nextInt(14), p)
        val sea = r.nextBoolean()
        if (sea) { p.color = 0xFF0E7490.toInt(); c.drawRect(0f, h * 0.66f, w.toFloat(), h.toFloat(), p) }
        val cols = listOf(0xFF334155, 0xFF4C1D95, 0xFF166534, 0xFF7C2D12, 0xFF1E3A8A)
        repeat(2) { k ->
            p.color = cols[r.nextInt(cols.size)].toInt()
            val path = Path(); path.moveTo(0f, h * (0.72f + k * 0.08f))
            var x = 0f
            while (x < w) { x += 30 + r.nextInt(50); path.lineTo(x, h * (0.35f + r.nextFloat() * 0.35f + k * 0.12f)) }
            path.lineTo(w.toFloat(), h.toFloat()); path.lineTo(0f, h.toFloat()); path.close()
            c.drawPath(path, p)
        }
        if (!sea && r.nextBoolean()) { // white houses
            p.color = 0xFFFFFFFF.toInt()
            repeat(5) { c.drawRect(20f + it * 44f, h * 0.7f, 52f + it * 44f, h * 0.84f, p) }
            p.color = 0xFF2563EB.toInt(); c.drawCircle(150f, h * 0.68f, 14f, p)
        }
        return b
    }
}

class Shooter(private val rule: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>) {
    private val content = mutableStateOf<(@Composable () -> Unit)?>(null)
    private var started = false
    var outDir: File = File(System.getProperty("outDir") ?: ".", "app/build/layout").apply { mkdirs() }
    var enabled = System.getProperty("screenshots") == "true"

    fun show(lang: String, dark: Boolean, fontScale: Float, body: @Composable () -> Unit) {
        content.value = {
            val base = LocalContext.current
            val cfg = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag(lang))
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            val ctx: Context = base.createConfigurationContext(cfg)
            val d = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides ctx,
                LocalConfiguration provides cfg,
                LocalDensity provides Density(d.density, fontScale),
            ) {
                MetaTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamic = false) { body() }
            }
        }
        if (!started) {
            started = true
            rule.setContent { content.value?.invoke() }
        }
        settle()
    }

    fun settle() {
        repeat(6) {
            rule.mainClock.advanceTimeBy(500)
            ShadowLooper.idleMainLooper()
            Thread.sleep(40)
        }
        rule.waitForIdle()
    }

    fun save(name: String) {
        if (!enabled) return
        draw(name, rule.activity.window.decorView)
    }

    fun saveDialog(name: String) {
        val dialog = ShadowDialog.getLatestDialog() ?: error("no dialog for $name")
        if (enabled) draw(name, dialog.window!!.decorView)
        dialog.dismiss()
        rule.waitForIdle()
    }

    private fun draw(name: String, view: View) {
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.GRAY)
        view.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
