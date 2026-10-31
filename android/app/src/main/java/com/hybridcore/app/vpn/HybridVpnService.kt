package com.hybridcore.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.hybridcore.app.MainActivity

/** Android VPN lifecycle shell. A real engine adapter must own and consume the TUN fd. */
class HybridVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopTunnel()
            ACTION_START -> startForeground(NOTIFICATION_ID, notification("Preview only · no VPN tunnel yet"))
        }
        return START_NOT_STICKY
    }

    private fun stopTunnel() {
        tun?.close()
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(text: String): Notification {
        val channelId = "hybrid_core_vpn"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channelId, "VPN status", NotificationManager.IMPORTANCE_LOW))
        }
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_warning).setContentTitle("Hybrid Core")
            .setContentText(text).setContentIntent(openApp).setOngoing(true).build()
        else @Suppress("DEPRECATION") Notification.Builder(this).setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Hybrid Core").setContentText(text).setContentIntent(openApp).setOngoing(true).build()
    }

    companion object {
        const val ACTION_START = "com.hybridcore.app.vpn.START"
        const val ACTION_STOP = "com.hybridcore.app.vpn.STOP"
        private const val NOTIFICATION_ID = 1001
    }
}
