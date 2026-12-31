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

/**
 * Owns exactly one Android VPN TUN and one sing-box CommandServer instance.
 *
 * All engine mutations run on a single worker thread and pass through
 * [VpnStateMachine], so duplicate connect/disconnect requests cannot create a
 * second TUN or free the same resource twice.
 */
class HybridVpnService : VpnService(), CommandServerHandler {
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hybrid-core-vpn-worker").apply { isDaemon = true }
    }
    private val stateMachine = VpnStateMachine()
    private val resourceLock = Any()

    @Volatile private var destroyed = false
    @Volatile private var commandServer: CommandServer? = null
    @Volatile private var platform: AndroidPlatformInterface? = null
    @Volatile private var tunDescriptor: ParcelFileDescriptor? = null
    @Volatile private var activeConfig: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (intent != null) handleStart(intent, startId) else stopSelf(startId)
            ACTION_STOP -> handleStop(startId)
            ACTION_QUERY_STATUS -> handleQueryStatus(startId)
            else -> {
                Log.w(TAG, "Ignoring service intent with action=${intent?.action}")
                if (stateMachine.current() == VpnState.DISCONNECTED && commandServer == null) {
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent, startId: Int) {
        if (!stateMachine.beginConnect()) {
            // A duplicate START while connecting/connected/disconnecting must
            // not create a second TUN or a second CommandServer. Keep the
            // service foreground in case this intent used startForegroundService().
            runCatching { startForeground(NOTIFICATION_ID, notification("VPN active")) }
                .onFailure { Log.w(TAG, "Unable to refresh foreground notification: ${VpnLog.describe(it)}") }
            publishStatus(stateMachine.current())
            return
        }

        val profileUri = intent.getStringExtra(EXTRA_PROFILE_URI)
        val profileName = intent.getStringExtra(EXTRA_PROFILE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: "Selected server"

        if (profileUri.isNullOrBlank()) {
            runCatching { startForeground(NOTIFICATION_ID, notification("Connection error")) }
            stateMachine.markError()
            publishStatus(VpnState.ERROR, "No server profile was supplied")
            stopSelf(startId)
            return
        }

        try {
            startForeground(
                NOTIFICATION_ID,
                notification("Starting ${VpnLog.sanitize(profileName, 80)}…"),
            )
        } catch (error: Throwable) {
            val message = VpnLog.describe(error)
            Log.e(TAG, "Unable to promote VPN service to foreground: $message")
            stateMachine.markError()
            publishStatus(VpnState.ERROR, message)
            stopSelf(startId)
            return
        }

        publishStatus(VpnState.CONNECTING)
        worker.execute { startEngine(profileUri, profileName) }
    }

    private fun handleStop(startId: Int) {
        if (!stateMachine.beginDisconnect()) {
            val state = stateMachine.current()
            publishStatus(state)
            if (state == VpnState.DISCONNECTED || state == VpnState.ERROR) {
                cleanupResources()
                stopSelf(startId)
            }
            return
        }
        publishStatus(VpnState.DISCONNECTING)
        worker.execute {
            stopEngine(
                finalState = VpnState.DISCONNECTED,
                message = null,
            )
        }
    }

    private fun handleQueryStatus(startId: Int) {
        val state = stateMachine.current()
        publishStatus(state)
        if (commandServer == null && (state == VpnState.DISCONNECTED || state == VpnState.ERROR)) {
            stopSelf(startId)
        }
    }

    private fun startEngine(profileUri: String, profileName: String) {
        if (destroyed) {
            cleanupResources()
            return
        }
        try {
            val runtime = SingBoxRuntime.initialize(this)
            Log.i(TAG, "Starting sing-box ${runtime.version} (Go ${runtime.goVersion})")

            val config = ProxyUriParser.buildSingBoxConfig(profileUri)
            SingBoxRuntime.checkConfig(config)

            val platformInterface = AndroidPlatformInterface(this)
            val server = Libbox.newCommandServer(this, platformInterface)
            if (!registerResources(platformInterface, server, config)) {
                runCatching { server.close() }
                runCatching { platformInterface.dispose() }
                return
            }

            server.start()
            server.startOrReloadService(config, OverrideOptions())

            if (destroyed || !stateMachine.markConnected()) {
                // A STOP request arrived while the engine was starting.
                cleanupResources()
                return
            }

            val safeName = VpnLog.sanitize(profileName, 80)
            Log.i(TAG, "sing-box service started for $safeName")
            updateNotification("Connected · $safeName · sing-box ${runtime.version}")
            publishStatus(VpnState.CONNECTED)
        } catch (error: Throwable) {
            if (destroyed) {
                cleanupResources()
                return
            }
            if (stateMachine.current() == VpnState.DISCONNECTING) {
                cleanupResources()
                return
            }
            val message = VpnLog.describe(error)
            Log.e(TAG, "Unable to start sing-box: $message")
            cleanupResources()
            stateMachine.markError()
            publishStatus(VpnState.ERROR, message)
            finishService()
        }
    }

    private fun stopEngine(
        finalState: VpnState,
        message: String?,
    ) {
        cleanupResources()
        if (finalState == VpnState.ERROR) {
            stateMachine.markError()
        } else {
            stateMachine.markDisconnected()
        }
        publishStatus(finalState, message)
        finishService()
    }

    /**
     * Releases every engine resource exactly once. Fields are detached under a
     * lock before closing, so a concurrent [onDestroy] or a duplicate stop call
     * cannot close the same descriptor or CommandServer twice.
     */
    private fun cleanupResources() {
        var server: CommandServer? = null
        var platformInterface: AndroidPlatformInterface? = null
        var descriptor: ParcelFileDescriptor? = null
        synchronized(resourceLock) {
            server = commandServer
            commandServer = null
            platformInterface = platform
            platform = null
            descriptor = tunDescriptor
            tunDescriptor = null
            activeConfig = null
        }

        server?.let { current ->
            runCatching { current.closeService() }
                .onFailure {
                    Log.w(TAG, "Error while closing sing-box service: ${VpnLog.describe(it)}")
                }
            runCatching { current.close() }
                .onFailure {
                    Log.w(TAG, "Error while closing libbox command server: ${VpnLog.describe(it)}")
                }
        }
        descriptor?.let { current ->
            runCatching { current.close() }
                .onFailure {
                    Log.w(TAG, "Error while closing TUN descriptor: ${VpnLog.describe(it)}")
                }
        }
        platformInterface?.let { current ->
            runCatching { current.dispose() }
                .onFailure {
                    Log.w(TAG, "Error while disposing platform interface: ${VpnLog.describe(it)}")
                }
        }
    }

    private fun registerResources(
        platformInterface: AndroidPlatformInterface,
        server: CommandServer,
        config: String,
    ): Boolean = synchronized(resourceLock) {
        if (destroyed) {
            false
        } else {
            platform = platformInterface
            commandServer = server
            activeConfig = config
            true
        }
    }

    private fun finishService() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            .onFailure {
                Log.w(TAG, "Unable to remove foreground notification: ${VpnLog.describe(it)}")
            }
        stopSelf()
    }

    internal fun setTunDescriptor(descriptor: ParcelFileDescriptor) {
        var previous: ParcelFileDescriptor? = null
        synchronized(resourceLock) {
            if (destroyed) {
                runCatching { descriptor.close() }
            } else {
                previous = tunDescriptor
                tunDescriptor = descriptor
            }
        }
        previous?.let { runCatching { it.close() } }
    }

    override fun onRevoke() {
        if (stateMachine.beginDisconnect()) {
            publishStatus(VpnState.DISCONNECTING, "VPN permission revoked")
            worker.execute {
                stopEngine(
                    finalState = VpnState.DISCONNECTED,
                    message = "VPN permission revoked",
                )
            }
        } else {
            worker.execute { cleanupResources() }
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        val connecting = stateMachine.current() == VpnState.CONNECTING
        destroyed = true
        if (!connecting) {
            // If a start is still running, startEngine() observes `destroyed`
            // and performs cleanup itself. Closing the CommandServer under a
            // running start would race with libbox.
            cleanupResources()
        }
        // Keep a real ERROR visible; otherwise the engine is gone, so the UI
        // must not keep showing CONNECTED after the service is destroyed.
        if (stateMachine.current() != VpnState.ERROR) {
            stateMachine.markDisconnected()
            publishStatus(VpnState.DISCONNECTED)
        }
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
            if (destroyed) return@execute
            val server = commandServer ?: return@execute
            try {
                server.startOrReloadService(config, OverrideOptions())
            } catch (error: Throwable) {
                if (destroyed) return@execute
                if (stateMachine.current() == VpnState.DISCONNECTING) return@execute
                val message = VpnLog.describe(error)
                Log.e(TAG, "sing-box reload failed: $message")
                cleanupResources()
                stateMachine.markError()
                publishStatus(VpnState.ERROR, message)
                finishService()
            }
        }
    }

    override fun serviceStop() {
        if (!stateMachine.beginDisconnect()) return
        publishStatus(VpnState.DISCONNECTING, "Stopped by sing-box")
        worker.execute {
            stopEngine(
                finalState = VpnState.DISCONNECTED,
                message = "Stopped by sing-box",
            )
        }
    }

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() {
        throw UnsupportedOperationException("Native crash trigger is disabled in Hybrid Core")
    }

    override fun writeDebugMessage(message: String?) {
        Log.d(TAG, VpnLog.sanitize(message ?: "libbox debug message"))
    }

    private fun notification(text: String): Notification {
        val channelId = "hybrid_core_vpn"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(channelId, "VPN status", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val safeText = VpnLog.sanitize(text, 120)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Hybrid Core")
                .setContentText(safeText)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Hybrid Core")
                .setContentText(safeText)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        if (destroyed) return
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, notification(text))
        }.onFailure {
            Log.w(TAG, "Unable to update VPN notification: ${VpnLog.describe(it)}")
        }
    }

    private fun publishStatus(state: VpnState, message: String? = null) {
        // Never leak profile URIs, UUIDs or configuration snapshots through the
        // status broadcast (the Activity also renders this text).
        val safeMessage = message?.let { VpnLog.sanitize(it) }
        sendBroadcast(
            Intent(ACTION_STATUS_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_STATUS, state.wireValue)
                .putExtra(EXTRA_MESSAGE, safeMessage),
        )
    }

    companion object {
        const val ACTION_START = "com.hybridcore.app.vpn.START"
        const val ACTION_STOP = "com.hybridcore.app.vpn.STOP"
        const val ACTION_QUERY_STATUS = "com.hybridcore.app.vpn.QUERY_STATUS"
        const val ACTION_STATUS_CHANGED = "com.hybridcore.app.vpn.STATUS_CHANGED"
        const val EXTRA_PROFILE_URI = "profile_uri"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_STATUS = "status"
        const val EXTRA_MESSAGE = "message"
        const val STATUS_DISCONNECTED = "DISCONNECTED"
        const val STATUS_CONNECTING = "CONNECTING"
        const val STATUS_CONNECTED = "CONNECTED"
        const val STATUS_DISCONNECTING = "DISCONNECTING"
        const val STATUS_ERROR = "ERROR"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "HybridVpnService"
    }
}
