package com.hybridcore.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.hybridcore.app.MainActivity
import com.hybridcore.app.data.ProxyUriParser
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.SystemProxyStatus
import java.util.concurrent.Executors

/** Owns exactly one Android VPN TUN and one sing-box CommandServer instance. */
class HybridVpnService : VpnService(), CommandServerHandler {
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hybrid-core-vpn-worker").apply { isDaemon = true }
    }

    @Volatile private var commandServer: CommandServer? = null
    @Volatile private var platform: AndroidPlatformInterface? = null
    @Volatile private var tunDescriptor: ParcelFileDescriptor? = null
    @Volatile private var activeConfig: String? = null
    @Volatile private var stopping = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val profileUri = intent.getStringExtra(EXTRA_PROFILE_URI)
                val profileName = intent.getStringExtra(EXTRA_PROFILE_NAME) ?: "Selected server"
                if (profileUri.isNullOrBlank()) {
                    stopWithError(startId, "No server profile was supplied")
                    return START_NOT_STICKY
                }
                startForeground(NOTIFICATION_ID, notification("Starting $profileName…"))
                publishStatus(STATUS_CONNECTING)
                worker.execute { startEngine(profileUri, profileName, startId) }
            }
            ACTION_STOP -> worker.execute { stopEngine(requestNativeStop = true, finalStatus = STATUS_DISCONNECTED) }
        }
        return START_NOT_STICKY
    }

    private fun startEngine(profileUri: String, profileName: String, startId: Int) {
        if (commandServer != null) return
        stopping = false
        try {
            val runtime = SingBoxRuntime.initialize(this)
            Log.i(TAG, "Starting sing-box ${runtime.version} (Go ${runtime.goVersion})")

            val config = ProxyUriParser.buildSingBoxConfig(profileUri)
            SingBoxRuntime.checkConfig(config)
            val platformInterface = AndroidPlatformInterface(this)
            val server = CommandServer(this, platformInterface)
            platform = platformInterface
            commandServer = server
            activeConfig = config

            server.start()
            server.startOrReloadService(config, OverrideOptions())

            Log.i(TAG, "sing-box service started for $profileName")
            updateNotification("Connected · $profileName · sing-box ${runtime.version}")
            publishStatus(STATUS_CONNECTED)
        } catch (error: Throwable) {
            Log.e(TAG, "Unable to start sing-box", error)
            stopEngine(requestNativeStop = true, finalStatus = STATUS_ERROR, message = error.message ?: error.javaClass.simpleName)
            stopSelf(startId)
        }
    }

    private fun stopEngine(
        requestNativeStop: Boolean,
        finalStatus: String,
        message: String? = null,
    ) {
        if (stopping) return
        stopping = true
        val server = commandServer
        commandServer = null
        activeConfig = null
        if (server != null) {
            if (requestNativeStop) runCatching { server.closeService() }
                .onFailure { Log.w(TAG, "Error while closing sing-box service", it) }
            runCatching { server.close() }
                .onFailure { Log.w(TAG, "Error while closing libbox command server", it) }
        }
        tunDescriptor?.let { descriptor ->
            runCatching { descriptor.close() }
                .onFailure { Log.w(TAG, "Error while closing TUN descriptor", it) }
        }
        tunDescriptor = null
        platform?.dispose()
        platform = null
        updateNotification(if (message.isNullOrBlank()) finalStatus else "$finalStatus · $message")
        publishStatus(finalStatus, message)
        if (finalStatus == STATUS_DISCONNECTED || finalStatus == STATUS_ERROR) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        stopping = false
    }

    private fun stopWithError(startId: Int, message: String) {
        Log.e(TAG, message)
        publishStatus(STATUS_ERROR, message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    internal fun setTunDescriptor(descriptor: ParcelFileDescriptor) {
        tunDescriptor?.let { previous -> runCatching { previous.close() } }
        tunDescriptor = descriptor
    }

    override fun onRevoke() {
        worker.execute { stopEngine(requestNativeStop = true, finalStatus = STATUS_DISCONNECTED, message = "VPN permission revoked") }
        super.onRevoke()
    }

    override fun onDestroy() {
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.close() }
        }
        tunDescriptor?.let { runCatching { it.close() } }
        tunDescriptor = null
        platform?.dispose()
        platform = null
        worker.shutdown()
        super.onDestroy()
    }

    // CommandServerHandler callbacks
    override fun connectSSHAgent(): Int = -1

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        available = false
        enabled = false
    }

    override fun serviceReload() {
        val config = activeConfig ?: return
        worker.execute {
            runCatching { commandServer?.startOrReloadService(config, OverrideOptions()) }
                .onFailure { Log.e(TAG, "sing-box reload failed", it) }
        }
    }

    override fun serviceStop() {
        if (stopping) return
        worker.execute {
            if (!stopping) stopEngine(requestNativeStop = false, finalStatus = STATUS_DISCONNECTED)
        }
    }

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() {
        throw UnsupportedOperationException("Native crash trigger is disabled in Hybrid Core")
    }

    override fun writeDebugMessage(message: String?) {
        Log.d(TAG, message ?: "libbox debug message")
    }

    private fun notification(text: String): Notification {
        val channelId = "hybrid_core_vpn"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "VPN status", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Hybrid Core")
                .setContentText(text)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Hybrid Core")
                .setContentText(text)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        if (commandServer == null && text == STATUS_DISCONNECTED) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun publishStatus(status: String, message: String? = null) {
        sendBroadcast(
            Intent(ACTION_STATUS_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_MESSAGE, message),
        )
    }

    companion object {
        const val ACTION_START = "com.hybridcore.app.vpn.START"
        const val ACTION_STOP = "com.hybridcore.app.vpn.STOP"
        const val ACTION_STATUS_CHANGED = "com.hybridcore.app.vpn.STATUS_CHANGED"
        const val EXTRA_PROFILE_URI = "profile_uri"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_STATUS = "status"
        const val EXTRA_MESSAGE = "message"
        const val STATUS_DISCONNECTED = "DISCONNECTED"
        const val STATUS_CONNECTING = "CONNECTING"
        const val STATUS_CONNECTED = "CONNECTED"
        const val STATUS_ERROR = "ERROR"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "HybridVpnService"
    }
}
