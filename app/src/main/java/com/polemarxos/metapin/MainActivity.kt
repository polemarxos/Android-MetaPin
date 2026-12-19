package com.polemarxos.metapin

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.polemarxos.metapin.core.Coords
import com.polemarxos.metapin.core.GeoPoint
import com.polemarxos.metapin.core.Gpx
import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.MetaReader
import com.polemarxos.metapin.data.GeoIndex
import com.polemarxos.metapin.data.History
import com.polemarxos.metapin.data.HistoryEntry
import com.polemarxos.metapin.data.Prefs
import com.polemarxos.metapin.data.SaveMode
import com.polemarxos.metapin.geo.Geo
import com.polemarxos.metapin.media.EditResult
import com.polemarxos.metapin.media.Editor
import com.polemarxos.metapin.media.MediaItem
import com.polemarxos.metapin.media.MediaRepo
import com.polemarxos.metapin.ui.Actions
import com.polemarxos.metapin.ui.AppModel
import com.polemarxos.metapin.ui.AppScreen
import com.polemarxos.metapin.ui.Dialog
import com.polemarxos.metapin.ui.Job
import com.polemarxos.metapin.ui.MetaTheme
import com.polemarxos.metapin.ui.OPENED
import com.polemarxos.metapin.ui.Screen
import com.polemarxos.metapin.ui.Status
import com.polemarxos.metapin.ui.UpdateState
import com.polemarxos.metapin.ui.UpdateUi
import com.polemarxos.metapin.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume

class MainActivity : AppCompatActivity(), Actions {
    private val model = AppModel()
    private val snackbar = SnackbarHostState()
    private var status by mutableStateOf(Status())
    private var scanJob: kotlinx.coroutines.Job? = null

    /** Edits waiting for the save-mode answer or the system's write permission. */
    private var pending: List<Pair<MediaItem, MetaEdit>> = emptyList()
    private var pendingCopy = false
    private var afterWrite: (() -> Unit)? = null
    private var afterLocation: (() -> Unit)? = null

    private val mediaLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshStatus(); refresh() }
    private val locationLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) afterLocation?.invoke() else toast(getString(R.string.location_denied))
        afterLocation = null
    }
    private val writeLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val next = afterWrite
        afterWrite = null
        if (r.resultCode == RESULT_OK) next?.invoke() else toast(getString(R.string.write_denied))
    }
    private val openLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) openUris(uris, true) }
    private val gpxLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { loadGpx(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        History.init(this)
        GeoIndex.init(this)
        refreshStatus()
        UpdateUi.onDownload = ::downloadUpdate
        setContent {
            val s by Prefs.flow.collectAsState()
            MetaTheme(s.theme, s.dynamicColor) {
                AppScreen(
                    model, status, this, snackbar,
                    myLocation = ::myLocation,
                    onPickSource = { screen, item -> pickedSource(screen.targets, item) },
                    onSaveMode = { _, copy, remember ->
                        model.dialog = null
                        if (remember) Prefs.update { it.copy(saveMode = if (copy) SaveMode.COPY else SaveMode.OVERWRITE) }
                        proceed(copy)
                    },
                )
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
        refresh()
        autoUpdateCheck()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val before = status
        refreshStatus()
        if (before.media != status.media || before.mediaLocation != status.mediaLocation || before.partial != status.partial) refresh()
    }

    private fun refreshStatus() {
        status = Status(
            media = MediaRepo.canRead(this),
            partial = MediaRepo.partial(this),
            mediaLocation = MediaRepo.canReadLocation(this),
            manageMedia = MediaRepo.canManageMedia(this),
            language = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',').substringBefore('-'),
            version = BuildConfig.VERSION_NAME,
        )
    }

    // ---------- loading ----------

    override fun refresh() {
        lifecycleScope.launch {
            model.loading = true
            model.items = MediaRepo.load(this@MainActivity)
            model.loading = false
            scanJob?.cancel()
            scanJob = launch { GeoIndex.scan(this@MainActivity, model.items) }
        }
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        when (i.action) {
            Intent.ACTION_SEND -> {
                if (i.type?.startsWith("text/") == true) {
                    i.getStringExtra(Intent.EXTRA_TEXT)?.let { placeFromText(it) }
                } else {
                    @Suppress("DEPRECATION") val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else i.getParcelableExtra(Intent.EXTRA_STREAM)
                    u?.let { openUris(listOf(it), false) }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION") val list = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                list?.let { openUris(it, false) }
            }
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                val u = i.data ?: return
                val type = i.type ?: contentResolver.getType(u) ?: ""
                if (type.contains("gpx") || u.toString().lowercase().endsWith(".gpx")) loadGpx(u) else openUris(listOf(u), false)
            }
        }
    }

    /** Files from other apps or the file picker: shown under "Opened files"; one file opens straight away. */
    private fun openUris(uris: List<Uri>, persist: Boolean) {
        lifecycleScope.launch {
            val items = uris.mapNotNull { u ->
                if (persist) runCatching {
                    contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }.recoverCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                runCatching { MediaRepo.describe(this@MainActivity, u) }.getOrNull()
            }
            if (items.isEmpty()) { toast(getString(R.string.cant_open)); return@launch }
            val keys = items.map { it.key }.toSet()
            val outside = items.filter { !it.inGallery }
            model.opened = outside + model.opened.filter { it.key !in keys }
            model.stack.clear()
            model.tab = com.polemarxos.metapin.ui.Tab.GALLERY
            if (items.size == 1) model.push(Screen.Details(items[0]))
            else {
                model.album = if (outside.size == items.size) OPENED else null
                model.selection = keys
            }
        }
    }

    private fun placeFromText(t: String) {
        lifecycleScope.launch {
            val p = when (val r = Coords.parse(t)) {
                is Coords.Result.Ok -> r.point
                is Coords.Result.Resolve -> Geo.resolve(r.url)
                Coords.Result.Fail -> null
            }
            if (p == null) { toast(getString(R.string.not_a_place)); return@launch }
            Prefs.update { it.copy(copied = p) }
            toast(getString(R.string.place_received, Coords.format(p)))
        }
    }

    // ---------- permissions ----------

    override fun requestMedia() {
        val perms = MediaRepo.readPermissions()
        val denied = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        // After "don't ask again" the system shows nothing: open the app's settings instead.
        if (denied.isNotEmpty() && denied.none { shouldShowRequestPermissionRationale(it) } && getPreferences(MODE_PRIVATE).getBoolean("asked", false)
            && !MediaRepo.partial(this)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
            mediaLauncher.launch(perms)
        }
    }

    override fun requestManageMedia() {
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:$packageName")))
        }
    }

    override fun requestLocation(after: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) { after(); return }
        afterLocation = after
        locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @SuppressLint("MissingPermission")
    private suspend fun myLocation(): GeoPoint? {
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val providers = if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        else listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val provider = providers
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        val loc = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine { cont ->
                    lm.getCurrentLocation(provider, null, mainExecutor) { cont.resume(it) }
                }
            }
        }.getOrNull() ?: runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        return loc?.let { GeoPoint(it.latitude, it.longitude, if (it.hasAltitude()) it.altitude else null) }
    }

    /** Asks Android for permission to change these gallery files (one dialog for all of them). */
    private fun withWriteAccess(items: List<MediaItem>, then: () -> Unit) {
        val uris = items.filter { it.inGallery }.map { it.uri }.distinct()
        if (uris.isEmpty()) { then(); return }
        val pi = MediaStore.createWriteRequest(contentResolver, uris)
        afterWrite = then
        writeLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
    }

    // ---------- editing ----------

    override fun edit(targets: List<MediaItem>, edit: MetaEdit) = editEach(targets.map { it to edit })

    override fun editEach(edits: List<Pair<MediaItem, MetaEdit>>) {
        if (edits.isEmpty()) return
        if (!status.mediaLocation && edits.any { it.first.inGallery }) {
            toast(getString(R.string.need_location_access)); requestMedia(); return
        }
        pending = edits
        when (Prefs.value.saveMode) {
            SaveMode.ASK -> model.dialog = Dialog.SaveMode(edits.map { it.first }, edits.first().second)
            SaveMode.OVERWRITE -> proceed(false)
            SaveMode.COPY -> proceed(true)
        }
    }

    private fun proceed(copy: Boolean) {
        pendingCopy = copy
        val list = pending
        if (copy) run(list, true) else withWriteAccess(list.map { it.first }) { run(list, false) }
    }

    private fun run(list: List<Pair<MediaItem, MetaEdit>>, copy: Boolean) {
        lifecycleScope.launch {
            val results = ArrayList<EditResult>()
            model.job = Job(list.size, 0, list.first().first.name)
            for ((i, pair) in list.withIndex()) {
                model.job = Job(list.size, i, pair.first.name)
                results += Editor.apply(this@MainActivity, pair.first, pair.second, copy)
            }
            model.job = null
            pending = emptyList()
            afterEdits(results)
        }
    }

    private suspend fun afterEdits(results: List<EditResult>) {
        model.revision++
        model.selection = emptySet()
        // Changed files get their new size and dates; copies are new gallery files.
        val byKey = results.mapNotNull { r -> r.output?.let { r.item.key to it } }.toMap()
        model.items = model.items.map { byKey[it.key] ?: it }
        model.opened = model.opened.map { byKey[it.key] ?: it }
        if (results.any { it.status == EditResult.Status.COPIED }) model.items = MediaRepo.load(this)
        // An open page shows the file that now holds the edit.
        val top = model.top
        if (top is Screen.Details) byKey[top.item.key]?.let { out -> model.stack[model.stack.lastIndex] = Screen.Details(out) }
        val ok = results.all { it.status == EditResult.Status.CHANGED }
        if (results.size == 1 && ok) toast(getString(R.string.saved)) else model.dialog = Dialog.Results(results)
    }

    private fun pickedSource(targets: List<MediaItem>, source: MediaItem) {
        lifecycleScope.launch {
            val p = withContext(Dispatchers.IO) {
                runCatching { MediaRepo.openRead(this@MainActivity, source).use { MetaReader.summary(it, source.name).gps } }.getOrNull()
            }
            if (p == null) { toast(getString(R.string.source_no_location)); return@launch }
            model.pop()
            model.dialog = Dialog.ConfirmSource(targets, source, p)
        }
    }

    override fun copyLocation(p: GeoPoint) {
        Prefs.update { it.copy(copied = p) }
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("location", Coords.format(p)))
        toast(getString(R.string.location_copied))
    }

    override fun pasteLocation(targets: List<MediaItem>) {
        lifecycleScope.launch {
            val clip = runCatching { getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() }.getOrNull()
            val fromClip = clip?.let { t ->
                when (val r = Coords.parse(t)) {
                    is Coords.Result.Ok -> r.point
                    is Coords.Result.Resolve -> Geo.resolve(r.url)
                    Coords.Result.Fail -> null
                }
            }
            // The clipboard holds only the numbers; keep height and direction if it is the place copied in MetaPin.
            val copied = Prefs.value.copied
            val p = when {
                fromClip == null -> copied
                copied != null && Math.abs(copied.lat - fromClip.lat) < 1e-6 && Math.abs(copied.lon - fromClip.lon) < 1e-6 -> copied
                else -> fromClip
            }
            if (p == null) { toast(getString(R.string.nothing_to_paste)); return@launch }
            edit(targets, MetaEdit(gps = com.polemarxos.metapin.core.GpsChange.Set(p)))
        }
    }

    override fun share(items: List<MediaItem>, everything: Boolean) {
        lifecycleScope.launch {
            model.job = Job(items.size, 0, items.first().name)
            val files = ArrayList<File>()
            for ((i, it) in items.withIndex()) {
                model.job = Job(items.size, i, it.name)
                runCatching { Editor.cleanCopy(this@MainActivity, it, everything) }.getOrNull()?.let { f -> files += f }
            }
            model.job = null
            if (files.isEmpty()) { toast(getString(R.string.share_failed)); return@launch }
            val uris = ArrayList(files.map { FileProvider.getUriForFile(this@MainActivity, "$packageName.files", it) })
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            send.type = items.map { it.mime }.distinct().singleOrNull() ?: "*/*"
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { u -> addItem(ClipData.Item(u)) } }
            startActivity(Intent.createChooser(send, getString(R.string.share)))
        }
    }

    override fun openMap(p: GeoPoint) {
        val u = Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}")
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }.onFailure {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/?mlat=${p.lat}&mlon=${p.lon}#map=17/${p.lat}/${p.lon}"))) }
        }
    }

    override fun undo(e: HistoryEntry) {
        lifecycleScope.launch {
            val item = MediaRepo.describe(this@MainActivity, Uri.parse(e.uri))
            if (item == null) { toast(getString(R.string.undo_failed)); return@launch }
            withWriteAccess(listOf(item)) {
                lifecycleScope.launch {
                    val ok = runCatching { Editor.undo(this@MainActivity, e) }.getOrDefault(false)
                    toast(getString(if (ok) R.string.undo_done else R.string.undo_failed))
                    model.revision++
                    model.items = model.items.map { if (it.key == item.key) MediaRepo.reload(this@MainActivity, it) else it }
                }
            }
        }
    }

    override fun openFiles() = openLauncher.launch(arrayOf("image/*", "video/*", "application/octet-stream"))

    override fun pickGpx() = gpxLauncher.launch(arrayOf("application/gpx+xml", "application/octet-stream", "text/xml", "application/xml", "*/*"))

    private fun loadGpx(u: Uri) {
        lifecycleScope.launch {
            val t = withContext(Dispatchers.IO) { runCatching { contentResolver.openInputStream(u)!!.use { Gpx.parse(it) } }.getOrNull() }
            if (t == null || t.points.isEmpty()) { toast(getString(R.string.gpx_bad)); return@launch }
            model.track = t
            if (model.top !is Screen.Gpx) model.push(Screen.Gpx(emptyList()))
        }
    }

    override fun exportTags(item: MediaItem, json: Boolean) {
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) {
                val groups = MediaRepo.openRead(this@MainActivity, item).use { MetaReader.allTags(it, item.name) }
                val dir = File(cacheDir, "export").apply { mkdirs() }
                val out = File(dir, item.name.substringBeforeLast('.') + if (json) "-tags.json" else "-tags.txt")
                if (json) {
                    val o = JSONObject()
                    for (g in groups) o.put(g.name, JSONObject().apply { g.tags.forEach { (k, v) -> put(k, v) } })
                    out.writeText(JSONObject().put("file", item.name).put("groups", o).toString(2))
                } else out.writeText(buildString {
                    appendLine(item.name)
                    for (g in groups) { appendLine(); appendLine("[${g.name}]"); g.tags.forEach { (k, v) -> appendLine("$k: $v") } }
                })
                out
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(if (json) "application/json" else "text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), getString(R.string.export)))
        }
    }

    override fun setLanguage(tag: String) {
        AppCompatDelegate.setApplicationLocales(if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
    }

    override fun toast(text: String) {
        lifecycleScope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) }
    }

    // ---------- updates ----------

    private fun autoUpdateCheck() {
        val s = Prefs.value
        if (!s.autoUpdate || System.currentTimeMillis() - s.lastUpdateCheck < 20 * 3600_000L) return
        lifecycleScope.launch {
            val r = runCatching { Updater.check() }.getOrNull()
            Prefs.update { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            if (r != null) UpdateUi.state = UpdateState.Available(r)
        }
    }

    override fun checkUpdates() {
        UpdateUi.state = UpdateState.Checking
        lifecycleScope.launch {
            UpdateUi.state = try {
                Updater.check()?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun downloadUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) { startActivity(Updater.allowInstallIntent(this)); return }
        lifecycleScope.launch {
            try {
                val f = Updater.download(this@MainActivity, r) { UpdateUi.state = UpdateState.Downloading(it) }
                UpdateUi.state = null
                Updater.install(this@MainActivity, f)
            } catch (e: Exception) {
                UpdateUi.state = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    @Suppress("unused") private fun unusedJson() = JSONArray()
}
