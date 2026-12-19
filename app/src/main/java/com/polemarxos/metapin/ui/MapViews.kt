package com.polemarxos.metapin.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.polemarxos.metapin.R
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.data.MapStyle
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.util.GeoPoint as OGeo

object Tiles {
    val street: ITileSource = TileSourceFactory.MAPNIK

    val satellite: ITileSource = object : OnlineTileSourceBase(
        "EsriWorldImagery", 0, 19, 256, ".jpg",
        arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
        "Esri, Maxar, Earthstar Geographics, GIS User Community",
    ) {
        override fun getTileURLString(index: Long) =
            baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
    }

    val topo: ITileSource = XYTileSource(
        "OpenTopoMap", 0, 17, 256, ".png",
        arrayOf("https://a.tile.opentopomap.org/", "https://b.tile.opentopomap.org/", "https://c.tile.opentopomap.org/"),
        "© OpenStreetMap contributors, SRTM | © OpenTopoMap (CC-BY-SA)",
    )

    fun of(s: MapStyle) = when (s) { MapStyle.STREET -> street; MapStyle.SATELLITE -> satellite; MapStyle.TOPO -> topo }
}

fun GeoPoint.o() = OGeo(lat, lon)
fun org.osmdroid.api.IGeoPoint.g() = GeoPoint(latitude.coerceIn(-90.0, 90.0), ((longitude + 540) % 360) - 180)

/** Lets screens move the map from code. */
class MapHandle {
    var view: MapView? = null
    fun moveTo(p: GeoPoint, zoom: Double? = null, animate: Boolean = true) {
        val v = view ?: return
        if (zoom != null) { if (animate) v.controller.animateTo(p.o(), zoom, 600L) else { v.controller.setZoom(zoom); v.controller.setCenter(p.o()) } }
        else if (animate) v.controller.animateTo(p.o()) else v.controller.setCenter(p.o())
    }
    val center: GeoPoint? get() = view?.mapCenter?.g()
    val zoom: Double get() = view?.zoomLevelDouble ?: 3.0
}

@android.annotation.SuppressLint("ClickableViewAccessibility")
@Composable
fun OsmMap(
    modifier: Modifier,
    style: MapStyle,
    start: GeoPoint?,
    startZoom: Double,
    handle: MapHandle = remember { MapHandle() },
    interactive: Boolean = true,
    onMove: ((GeoPoint, Double) -> Unit)? = null,
    onLongPress: ((GeoPoint) -> Unit)? = null,
    onTap: ((GeoPoint) -> Unit)? = null,
    update: (MapView) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val map = remember {
        MapView(context).apply {
            setMultiTouchControls(interactive)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            minZoomLevel = 2.0
            maxZoomLevel = 20.0
            isVerticalMapRepetitionEnabled = false
            setScrollableAreaLimitLatitude(MapView.getTileSystem().maxLatitude, MapView.getTileSystem().minLatitude, 0)
            controller.setZoom(startZoom)
            controller.setCenter((start ?: GeoPoint(38.5, 23.5)).o())
            if (!interactive) setOnTouchListener { _, _ -> true }
            overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: OGeo): Boolean { onTap?.invoke(p.g()); return onTap != null }
                override fun longPressHelper(p: OGeo): Boolean { onLongPress?.invoke(p.g()); return onLongPress != null }
            }))
            overlays.add(CopyrightOverlay(context).apply { setTextSize(9) })
            addMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean { onMove?.invoke(mapCenter.g(), zoomLevelDouble); return false }
                override fun onZoom(event: ZoomEvent?): Boolean { onMove?.invoke(mapCenter.g(), zoomLevelDouble); return false }
            })
        }
    }
    handle.view = map
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            map.onPause()
            map.onDetach()
            if (handle.view === map) handle.view = null
        }
    }
    AndroidView(factory = { map }, modifier = modifier, update = { v ->
        val src = Tiles.of(style)
        if (v.tileProvider.tileSource.name() != src.name()) v.setTileSource(src)
        update(v)
        v.invalidate()
    })
}

/** Marker pictures for osmdroid. */
object MapIcons {
    fun pin(c: Context): Drawable = ContextCompat.getDrawable(c, R.drawable.ic_map_pin)!!

    private val clusterCache = HashMap<String, BitmapDrawable>()

    fun cluster(c: Context, count: Int, color: Int): Drawable {
        val label = if (count > 999) "${count / 1000}k" else count.toString()
        val key = "$label/$color"
        clusterCache[key]?.let { return it }
        val d = c.resources.displayMetrics.density
        val size = ((if (count < 10) 30 else if (count < 100) 36 else 42) * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = color; cv.drawCircle(size / 2f, size / 2f, size / 2f - 2.5f * d, p)
        p.color = 0xFFFFFFFF.toInt(); p.textSize = 13 * d; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
        cv.drawText(label, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
        return BitmapDrawable(c.resources, bmp).also { clusterCache[key] = it }
    }
}
