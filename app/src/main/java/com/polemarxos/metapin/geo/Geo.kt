package com.polemarxos.metapin.geo

import android.content.Context
import android.location.Geocoder
import android.os.Build
import com.polemarxos.metapin.BuildConfig
import com.polemarxos.metapin.core.Coords
import com.polemarxos.metapin.core.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume

/** Addresses, place search, altitude and map links (all optional, need internet). */
object Geo {
    data class Place(val name: String, val detail: String, val point: GeoPoint)

    private const val NOMINATIM = "https://nominatim.openstreetmap.org"
    private var lastNominatim = 0L
    private val addressCache = object : LinkedHashMap<String, String?>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String?>) = size > 200
    }

    private fun agent() = "MetaPin/${BuildConfig.VERSION_NAME} (Android; github.com/polemarxos/Android-MetaPin)"

    private fun get(url: String, timeout: Int = 12_000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", agent())
        c.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.5")
        c.connectTimeout = timeout
        c.readTimeout = timeout
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Nominatim allows one request per second. */
    @Synchronized private fun nominatim(path: String): String {
        val wait = 1100 - (System.currentTimeMillis() - lastNominatim)
        if (wait > 0) Thread.sleep(wait)
        lastNominatim = System.currentTimeMillis()
        return get(NOMINATIM + path)
    }

    private fun key(p: GeoPoint) = String.format(Locale.US, "%.5f,%.5f", p.lat, p.lon)

    /** A short address for the place, or null (no network, no result). */
    suspend fun address(c: Context, p: GeoPoint): String? = withContext(Dispatchers.IO) {
        val k = key(p) + Locale.getDefault().language
        synchronized(addressCache) { if (addressCache.containsKey(k)) return@withContext addressCache[k] }
        val a = runCatching { androidAddress(c, p) }.getOrNull() ?: runCatching {
            val o = JSONObject(nominatim("/reverse?format=jsonv2&zoom=17&lat=${p.lat}&lon=${p.lon}"))
            o.optString("display_name").takeIf { it.isNotBlank() }?.split(", ")?.take(4)?.joinToString(", ")
        }.getOrNull()
        synchronized(addressCache) { addressCache[k] = a }
        a
    }

    @Suppress("DEPRECATION")
    private suspend fun androidAddress(c: Context, p: GeoPoint): String? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(c, Locale.getDefault())
        val list: List<android.location.Address>? = if (Build.VERSION.SDK_INT >= 33) {
            suspendCancellableCoroutine { cont ->
                g.getFromLocation(p.lat, p.lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<android.location.Address>) { cont.resume(addresses) }
                    override fun onError(errorMessage: String?) { cont.resume(null) }
                })
            }
        } else g.getFromLocation(p.lat, p.lon, 1)
        val a = list?.firstOrNull() ?: return null
        val line = a.getAddressLine(0) ?: listOfNotNull(a.thoroughfare, a.locality, a.countryName).joinToString(", ")
        return line.takeIf { it.isNotBlank() }
    }

    /** Places matching [q] (Nominatim), near [near] first when given. */
    suspend fun search(q: String, near: GeoPoint? = null): List<Place> = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(q, "UTF-8")
        val bias = near?.let { String.format(Locale.US, "&viewbox=%f,%f,%f,%f", it.lon - 2, it.lat + 2, it.lon + 2, it.lat - 2) }.orEmpty()
        val a = JSONArray(nominatim("/search?format=jsonv2&limit=8&q=$enc$bias"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
            val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
            val parts = o.optString("display_name").split(", ")
            Place(o.optString("name").ifBlank { parts.first() }, parts.drop(1).take(3).joinToString(", "), GeoPoint(lat, lon))
        }
    }

    /** Ground height in metres (Open-Meteo, Copernicus DEM). */
    suspend fun elevation(p: GeoPoint): Double? = withContext(Dispatchers.IO) {
        runCatching {
            val o = JSONObject(get(String.format(Locale.US, "https://api.open-meteo.com/v1/elevation?latitude=%.6f&longitude=%.6f", p.lat, p.lon)))
            o.getJSONArray("elevation").getDouble(0).takeIf { !it.isNaN() }
        }.getOrNull()
    }

    /** Follows a short map link (maps.app.goo.gl …) to the place it points at. */
    suspend fun resolve(url: String): GeoPoint? = withContext(Dispatchers.IO) {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) MetaPin")
            c.connectTimeout = 10_000; c.readTimeout = 10_000
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return@withContext null
                    u = URL(URL(u), loc).toString()
                    Coords.fromUrl(u)?.let { return@withContext it }
                } else {
                    Coords.fromUrl(u)?.let { return@withContext it }
                    // Some pages only have the place inside the HTML.
                    val body = c.inputStream.bufferedReader().use { r -> CharArray(200_000).let { b -> String(b, 0, r.read(b).coerceAtLeast(0)) } }
                    return@withContext Coords.fromUrl(body) ?: Regex("center=(-?\\d+\\.\\d+)%2C(-?\\d+\\.\\d+)").find(body)?.let {
                        GeoPoint(it.groupValues[1].toDouble(), it.groupValues[2].toDouble())
                    }
                }
            } finally { c.disconnect() }
        }
        null
    }
}
