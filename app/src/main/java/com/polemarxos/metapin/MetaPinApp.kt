package com.polemarxos.metapin

import android.app.Application
import com.polemarxos.metapin.data.Prefs
import org.osmdroid.config.Configuration
import java.io.File

class MetaPinApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        // Map tiles: a polite user agent and a cache inside the app (no storage permission needed).
        Configuration.getInstance().apply {
            userAgentValue = "$packageName/${BuildConfig.VERSION_NAME}"
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
        }
        // Leftovers of an earlier share or edit.
        File(cacheDir, "share").deleteRecursively()
        File(cacheDir, "edit").deleteRecursively()
    }
}
