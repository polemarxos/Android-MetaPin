package com.polemarxos.metapin.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Where each gallery file was taken, kept so the photo map and the location badges don't re-read every file. */
object GeoIndex {
    data class Loc(val lat: Double, val lon: Double)

    private var db: SQLiteDatabase? = null
    private val cache = HashMap<String, Loc?>()
    private val version = MutableStateFlow(0)
    /** Bumps whenever locations change, so screens can redraw. */
    val changes: StateFlow<Int> get() = version
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)

    fun init(c: Context) {
        if (db != null) return
        db = object : SQLiteOpenHelper(c, "geo.db", null, 1) {
            override fun onCreate(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE loc (k TEXT PRIMARY KEY, mod INTEGER, size INTEGER, lat REAL, lon REAL)")
            }
            override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {}
        }.writableDatabase
        db!!.rawQuery("SELECT k, lat, lon FROM loc", null).use { c2 ->
            while (c2.moveToNext()) cache[c2.getString(0)] = if (c2.isNull(1)) null else Loc(c2.getDouble(1), c2.getDouble(2))
        }
        version.value++
    }

    fun setForTest(map: Map<String, Loc?>) { cache.clear(); cache.putAll(map); version.value++ }

    fun known(item: MediaItem) = cache.containsKey(item.key)
    fun get(item: MediaItem): Loc? = cache[item.key]
    fun all(): Map<String, Loc?> = HashMap(cache)

    @Synchronized fun put(item: MediaItem, loc: Loc?) {
        cache[item.key] = loc
        db?.insertWithOnConflict("loc", null, ContentValues().apply {
            put("k", item.key); put("mod", item.modified); put("size", item.size)
            if (loc != null) { put("lat", loc.lat); put("lon", loc.lon) } else { putNull("lat"); putNull("lon") }
        }, SQLiteDatabase.CONFLICT_REPLACE)
        version.value++
    }

    private fun stale(item: MediaItem): Boolean {
        val d = db ?: return true
        d.rawQuery("SELECT mod, size FROM loc WHERE k=?", arrayOf(item.key)).use { c ->
            if (!c.moveToFirst()) return true
            return c.getLong(0) != item.modified || c.getLong(1) != item.size
        }
    }

    /** Reads the location of every gallery file that is new or changed. */
    suspend fun scan(c: Context, items: List<MediaItem>) = withContext(Dispatchers.IO) {
        if (!MediaRepo.canReadLocation(c)) return@withContext
        val todo = items.filter { stale(it) }
        if (todo.isEmpty()) return@withContext
        var done = 0
        progress.value = 0 to todo.size
        try {
            for (item in todo) {
                if (!coroutineContext.isActive) break
                val loc = runCatching {
                    MediaRepo.openRead(c, item).use { d -> MetaReader.summary(d, item.name, light = true).gps?.let { Loc(it.lat, it.lon) } }
                }.getOrNull()
                cache[item.key] = loc
                db?.insertWithOnConflict("loc", null, ContentValues().apply {
                    put("k", item.key); put("mod", item.modified); put("size", item.size)
                    if (loc != null) { put("lat", loc.lat); put("lon", loc.lon) } else { putNull("lat"); putNull("lon") }
                }, SQLiteDatabase.CONFLICT_REPLACE)
                done++
                if (done % 25 == 0) { progress.value = done to todo.size; version.value++ }
            }
        } finally {
            progress.value = null
            version.value++
        }
    }
}
