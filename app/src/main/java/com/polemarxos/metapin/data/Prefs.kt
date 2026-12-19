package com.polemarxos.metapin.data

import android.content.Context
import android.content.SharedPreferences
import com.polemarxos.metapin.core.GeoPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class SaveMode { ASK, OVERWRITE, COPY }
enum class MapStyle { STREET, SATELLITE, TOPO }

data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val saveMode: SaveMode = SaveMode.ASK,
    val backups: Boolean = true,
    val backupMaxMb: Int = 300,
    val backupKeepDays: Int = 30,
    val mapStyle: MapStyle = MapStyle.STREET,
    val gpxGapMin: Int = 10,
    val autoUpdate: Boolean = true,
    val lastUpdateCheck: Long = 0,
    val copied: GeoPoint? = null,
)

object Prefs {
    private lateinit var sp: SharedPreferences
    private val state = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> get() = state
    val value get() = state.value

    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        state.value = load()
    }

    /** For tests and screenshots. */
    fun setForTest(s: Settings) { state.value = s }

    private fun load(): Settings {
        val d = Settings()
        val copied = sp.getString("copiedLatS", null)?.let { la ->
            runCatching {
                GeoPoint(la.toDouble(), sp.getString("copiedLonS", null)!!.toDouble(),
                    sp.getString("copiedAlt", null)?.toDoubleOrNull(), sp.getString("copiedDir", null)?.toDoubleOrNull())
            }.getOrNull()
        }
        return Settings(
            theme = runCatching { ThemeMode.valueOf(sp.getString("theme", d.theme.name)!!) }.getOrDefault(d.theme),
            dynamicColor = sp.getBoolean("dynamic", d.dynamicColor),
            saveMode = runCatching { SaveMode.valueOf(sp.getString("saveMode", d.saveMode.name)!!) }.getOrDefault(d.saveMode),
            backups = sp.getBoolean("backups", d.backups),
            backupMaxMb = sp.getInt("backupMaxMb", d.backupMaxMb),
            backupKeepDays = sp.getInt("backupKeepDays", d.backupKeepDays),
            mapStyle = runCatching { MapStyle.valueOf(sp.getString("mapStyle", d.mapStyle.name)!!) }.getOrDefault(d.mapStyle),
            gpxGapMin = sp.getInt("gpxGapMin", d.gpxGapMin),
            autoUpdate = sp.getBoolean("autoUpdate", d.autoUpdate),
            lastUpdateCheck = sp.getLong("lastUpdateCheck", 0),
            copied = copied,
        )
    }

    fun update(f: (Settings) -> Settings) {
        val n = f(state.value)
        state.value = n
        if (!::sp.isInitialized) return
        sp.edit().apply {
            putString("theme", n.theme.name)
            putBoolean("dynamic", n.dynamicColor)
            putString("saveMode", n.saveMode.name)
            putBoolean("backups", n.backups)
            putInt("backupMaxMb", n.backupMaxMb)
            putInt("backupKeepDays", n.backupKeepDays)
            putString("mapStyle", n.mapStyle.name)
            putInt("gpxGapMin", n.gpxGapMin)
            putBoolean("autoUpdate", n.autoUpdate)
            putLong("lastUpdateCheck", n.lastUpdateCheck)
            val c = n.copied
            if (c == null) {
                remove("copiedLatS"); remove("copiedLonS"); remove("copiedAlt"); remove("copiedDir")
            } else {
                putString("copiedLatS", c.lat.toString())
                putString("copiedLonS", c.lon.toString())
                putString("copiedAlt", c.alt?.toString())
                putString("copiedDir", c.direction?.toString())
            }
        }.apply()
    }
}
