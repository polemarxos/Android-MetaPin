package com.polemarxos.metapin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.media.EditResult
import com.polemarxos.metapin.ui.Actions
import com.polemarxos.metapin.ui.AppModel
import com.polemarxos.metapin.ui.AppScreen
import com.polemarxos.metapin.ui.DetailsScreen
import com.polemarxos.metapin.ui.Dialog
import com.polemarxos.metapin.ui.Dialogs
import com.polemarxos.metapin.ui.FakeThumbs
import com.polemarxos.metapin.ui.GpxScreen
import com.polemarxos.metapin.ui.PickerScreen
import com.polemarxos.metapin.ui.Tab
import com.polemarxos.metapin.ui.TagsScreen
import com.polemarxos.metapin.ui.UpdateDialog
import com.polemarxos.metapin.ui.UpdateState
import com.polemarxos.metapin.ui.UpdateUi
import com.polemarxos.metapin.update.Updater
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * GUI check: every screen and dialog at 320 dp wide with 130 % text, English + Greek, light + dark.
 *   ./gradlew testDebugUnitTest -Pscreenshots --tests LayoutCheck   → PNGs in app/build/layout
 * Without -Pscreenshots it still composes everything (catches crashes).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h1400dp-xhdpi")
class LayoutCheck {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        FakeThumbs.provider = { Demo.thumb(it) }
        GeoIndex.setForTest(Demo.geo)
        Prefs.setForTest(Demo.settings)
        History.setForTest(Demo.history)
    }

    private fun model(tab: Tab = Tab.GALLERY) = AppModel().apply { items = Demo.items; loading = false; this.tab = tab }

    /** The launcher icon as a phone shows it (round mask), to check the drawing. */
    @Test fun launcherIcon() {
        val c = rule.activity
        val px = 432
        for ((name, id) in listOf("icon" to R.drawable.ic_launcher_foreground, "icon-mono" to R.drawable.ic_launcher_monochrome)) {
            val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(bmp)
            val path = android.graphics.Path().apply { addCircle(px / 2f, px / 2f, px * 0.36f / 0.5f / 2f * 0.66f / 0.36f * 0.5f, android.graphics.Path.Direction.CW) }
            cv.clipPath(path)
            if (name == "icon") c.getDrawable(R.drawable.ic_launcher_background)!!.apply { setBounds(0, 0, px, px); draw(cv) }
            else cv.drawColor(0xFFE8EAF6.toInt())
            c.getDrawable(id)!!.apply { setBounds(0, 0, px, px); if (name != "icon") setTint(0xFF3730A3.toInt()); draw(cv) }
            if (System.getProperty("screenshots") == "true") java.io.File(System.getProperty("outDir") ?: ".", "app/build/layout/$name.png").outputStream().use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun allScreens() {
        val shot = Shooter(rule)
        for (lang in listOf("en", "el")) for (dark in listOf(false, true)) {
            val tag = "$lang-${if (dark) "dark" else "light"}"
            for (t in Tab.entries) {
                val m = model(t)
                shot.show(lang, dark, 1.3f) { AppScreen(m, Demo.status, Actions.None) }
                shot.save("$tag-tab-${t.name.lowercase()}")
            }
            val sel = model().apply { selection = Demo.items.take(3).map { it.key }.toSet() }
            shot.show(lang, dark, 1.3f) { AppScreen(sel, Demo.status, Actions.None) }
            shot.save("$tag-gallery-selection")

            shot.show(lang, dark, 1.3f) { AppScreen(model().apply { items = emptyList() }, Demo.status.copy(media = false), Actions.None) }
            shot.save("$tag-gallery-no-access")

            shot.show(lang, dark, 1.3f) { AppScreen(model(), Demo.status.copy(mediaLocation = false), Actions.None) }
            shot.save("$tag-gallery-no-location-access")

            shot.show(lang, dark, 1.3f) {
                Surface(Modifier.fillMaxSize()) { DetailsScreen(model(), Demo.items[0], Actions.None, Demo.summary, Demo.ADDRESS) }
            }
            shot.save("$tag-details")

            shot.show(lang, dark, 1.3f) {
                Surface(Modifier.fillMaxSize()) { DetailsScreen(model(), Demo.items[1], Actions.None,
                    Demo.summary.copy(gps = null, text = emptyMap(), lens = null, iso = null, exposure = null, fNumber = null, focal = null, software = null), null) }
            }
            shot.save("$tag-details-empty")

            shot.show(lang, dark, 1.3f) {
                Surface(Modifier.fillMaxSize()) { DetailsScreen(model(), Demo.items[2], Actions.None,
                    Demo.summary.copy(format = com.polemarxos.metapin.core.Format.RAW), Demo.ADDRESS) }
            }
            shot.save("$tag-details-readonly")

            shot.show(lang, dark, 1.3f) {
                Surface(Modifier.fillMaxSize()) { PickerScreen(model(), Demo.items.take(3), Demo.summary.gps, Actions.None, myLocation = { null }, presetAddress = Demo.ADDRESS) }
            }
            shot.save("$tag-picker")

            shot.show(lang, dark, 1.3f) { Surface(Modifier.fillMaxSize()) { TagsScreen(model(), Demo.items[0], Actions.None, Demo.tags) } }
            shot.save("$tag-tags")

            shot.show(lang, dark, 1.3f) {
                Surface(Modifier.fillMaxSize()) { GpxScreen(model().apply { track = Demo.track }, Demo.items.take(6), Actions.None, Demo.gpxMatches) }
            }
            shot.save("$tag-gpx")

            shot.show(lang, dark, 1.3f) { Surface(Modifier.fillMaxSize()) { GpxScreen(model(), emptyList(), Actions.None, emptyList()) } }
            shot.save("$tag-gpx-empty")

            val dialogs = listOf(
                "date" to Dialog.Date(Demo.items.take(1)),
                "date-batch" to Dialog.Date(Demo.items.take(4)),
                "text" to Dialog.Text(Demo.items.take(1)),
                "text-batch" to Dialog.Text(Demo.items.take(4)),
                "remove" to Dialog.RemoveGps(Demo.items.take(4)),
                "strip" to Dialog.Strip(Demo.items.take(1)),
                "share" to Dialog.ShareClean(Demo.items.take(2)),
                "savemode" to Dialog.SaveMode(Demo.items.take(5), MetaEdit()),
                "source" to Dialog.ConfirmSource(Demo.items.take(3), Demo.items[4], Demo.summary.gps!!),
                "results" to Dialog.Results(listOf(
                    EditResult(Demo.items[0], EditResult.Status.CHANGED), EditResult(Demo.items[1], EditResult.Status.CHANGED),
                    EditResult(Demo.items[2], EditResult.Status.SAME),
                    EditResult(Demo.items[3], EditResult.Status.NOT_SUPPORTED, "MKV / WebM"),
                    EditResult(Demo.items[4], EditResult.Status.FAILED, "No permission to change this file"))),
            )
            for ((name, d) in dialogs) {
                val m = model().apply { dialog = d }
                shot.show(lang, dark, 1.3f) { Dialogs(m, Actions.None) { _, _, _ -> } }
                shot.saveDialog("$tag-dialog-$name")
            }
            val busy = model().apply { job = com.polemarxos.metapin.ui.Job(12, 5, Demo.items[5].name) }
            shot.show(lang, dark, 1.3f) { Dialogs(busy, Actions.None) { _, _, _ -> } }
            shot.saveDialog("$tag-dialog-progress")

            UpdateUi.state = UpdateState.Available(Updater.Release("1.1.0", "• Faster saving\n• New map styles", "", 0))
            shot.show(lang, dark, 1.3f) { UpdateDialog() }
            shot.saveDialog("$tag-dialog-update")
            UpdateUi.state = null
        }
    }
}
