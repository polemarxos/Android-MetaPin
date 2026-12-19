package com.polemarxos.metapin.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What was changed in one file. [backup] is the original file kept for undo. */
data class HistoryEntry(
    val id: Long,
    val time: Long,
    val name: String,
    val uri: String,
    val action: String,
    val detail: String,
    val backup: String?,
    val size: Long,
    val copy: Boolean = false,
    val undone: Boolean = false,
)

object History {
    private const val MAX = 500
    private val state = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val flow: StateFlow<List<HistoryEntry>> get() = state
    private var file: File? = null
    private var dir: File? = null

    fun init(c: Context) {
        if (file != null) return
        file = File(c.filesDir, "history.json")
        dir = File(c.filesDir, "backups").apply { mkdirs() }
        state.value = load()
        cleanup(Prefs.value.backupKeepDays)
    }

    fun setForTest(list: List<HistoryEntry>) { state.value = list }

    fun backupDir(): File = dir!!

    fun backupFile(e: HistoryEntry): File? = e.backup?.let { File(dir, it) }?.takeIf { it.exists() }

    private fun load(): List<HistoryEntry> = runCatching {
        val a = JSONArray(file!!.readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            HistoryEntry(o.getLong("id"), o.getLong("time"), o.getString("name"), o.getString("uri"), o.getString("action"),
                o.optString("detail"), o.optString("backup").ifEmpty { null }, o.optLong("size"), o.optBoolean("copy"), o.optBoolean("undone"))
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<HistoryEntry>) {
        state.value = list
        val f = file ?: return
        val a = JSONArray()
        for (e in list) a.put(JSONObject().apply {
            put("id", e.id); put("time", e.time); put("name", e.name); put("uri", e.uri); put("action", e.action)
            put("detail", e.detail); put("backup", e.backup ?: ""); put("size", e.size); put("copy", e.copy); put("undone", e.undone)
        })
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(f)
    }

    @Synchronized fun add(e: HistoryEntry) {
        val list = (listOf(e) + state.value).toMutableList()
        while (list.size > MAX) list.removeAt(list.lastIndex).let { old -> old.backup?.let { File(dir, it).delete() } }
        save(list)
    }

    @Synchronized fun markUndone(id: Long) {
        save(state.value.map { if (it.id == id) it.copy(undone = true) else it })
    }

    @Synchronized fun deleteBackup(id: Long) {
        save(state.value.map { e ->
            if (e.id == id) { e.backup?.let { File(dir, it).delete() }; e.copy(backup = null) } else e
        })
    }

    @Synchronized fun clearBackups() {
        dir?.listFiles()?.forEach { it.delete() }
        save(state.value.map { it.copy(backup = null) })
    }

    @Synchronized fun clear() {
        dir?.listFiles()?.forEach { it.delete() }
        save(emptyList())
    }

    /** Deletes backups older than [days] (0 = keep forever). */
    @Synchronized fun cleanup(days: Int) {
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 86_400_000L
        var changed = false
        val list = state.value.map { e ->
            if (e.backup != null && e.time < limit) { File(dir, e.backup).delete(); changed = true; e.copy(backup = null) } else e
        }
        if (changed) save(list)
        // Files no entry points to any more.
        val known = list.mapNotNull { it.backup }.toSet()
        dir?.listFiles()?.filter { it.name !in known }?.forEach { it.delete() }
    }

    fun backupBytes(): Long = dir?.listFiles()?.sumOf { it.length() } ?: 0
}
