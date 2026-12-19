package com.polemarxos.metapin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.ui.Actions
import com.polemarxos.metapin.ui.AppModel
import com.polemarxos.metapin.ui.AppScreen
import com.polemarxos.metapin.ui.DetailsScreen
import com.polemarxos.metapin.ui.FakeThumbs
import com.polemarxos.metapin.ui.PickerScreen
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Agora store pictures (max 3): 1 Gallery, 2 Details, 3 Map picker → store/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xxhdpi")
class StoreScreenshots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun store() {
        val shot = Shooter(rule)
        shot.outDir = File(System.getProperty("outDir") ?: ".", "store/screenshots").apply { mkdirs() }
        FakeThumbs.provider = { Demo.thumb(it) }
        GeoIndex.setForTest(Demo.geo)
        Prefs.setForTest(Demo.settings)
        History.setForTest(Demo.history)
        val m = AppModel().apply { items = Demo.items; loading = false }
        shot.show("en", false, 1f) { AppScreen(m, Demo.status, Actions.None) }
        shot.save("1")
        shot.show("en", false, 1f) { Surface(Modifier.fillMaxSize()) { DetailsScreen(m, Demo.items[0], Actions.None, Demo.summary, Demo.ADDRESS) } }
        shot.save("2")
        shot.show("en", false, 1f) {
            Surface(Modifier.fillMaxSize()) { PickerScreen(m, Demo.items.take(3), Demo.summary.gps, Actions.None, myLocation = { null }, presetAddress = Demo.ADDRESS) }
        }
        shot.save("3")
    }
}
