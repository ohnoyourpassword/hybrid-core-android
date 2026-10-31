package com.hybridcore.app.vpn

import android.content.Context
import android.os.Build
import android.util.Log
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import org.json.JSONObject
import java.util.Locale

/** One-time initialization for the generated SagerNet libbox Android binding. */
object SingBoxRuntime {
    private const val TAG = "HybridCore/libbox"
    @Volatile private var initialized = false
    private val lock = Any()

    data class RuntimeInfo(val version: String, val goVersion: String)

    fun initialize(context: Context): RuntimeInfo {
        if (!initialized) synchronized(lock) {
            if (!initialized) {
                val app = context.applicationContext
                val baseDir = app.filesDir.apply { mkdirs() }
                val workingDir = (app.getExternalFilesDir(null) ?: app.filesDir.resolve("libbox")).apply { mkdirs() }
                val tempDir = app.cacheDir.apply { mkdirs() }

                runCatching { Libbox.setLocale(Locale.getDefault().toLanguageTag()) }
                    .onFailure { Log.w(TAG, "Unable to set libbox locale", it) }

                val packageInfo = app.packageManager.getPackageInfo(app.packageName, 0)
                val options = SetupOptions().apply {
                    basePath = baseDir.absolutePath
                    workingPath = workingDir.absolutePath
                    tempPath = tempDir.absolutePath
                    fixAndroidStack = true
                    logMaxLines = 3000L
                    debug = (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                    appVersion = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode.toString() else packageInfo.versionCode.toString()
                    appMarketingVersion = packageInfo.versionName ?: "0.1.0"
                    platformMetadata = JSONObject()
                        .put("os", "Android ${Build.VERSION.RELEASE}")
                        .put("sdk", Build.VERSION.SDK_INT)
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("model", Build.MODEL)
                        .toString()
                }
                Libbox.setup(options)
                initialized = true
                Log.i(TAG, "libbox initialized: ${Libbox.version()} / ${Libbox.goVersion()}")
            }
        }
        return RuntimeInfo(Libbox.version(), Libbox.goVersion())
    }

    fun checkConfig(configJson: String) {
        check(initialized) { "libbox has not been initialized" }
        require(configJson.isNotBlank()) { "sing-box configuration is empty" }
        Libbox.checkConfig(configJson)
    }
}
