package com.librehost.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

class ServerService : Service() {
    private var wl: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel("lh_server", "Servidor Minecraft", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(this, "lh_server")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("LibreHost")
            .setContentText("Servidor de Minecraft activo")
            .setOngoing(true)
            .build()
        startForeground(2, n)

        wl = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "librehost:server").apply { acquire() }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "librehost:wifi").apply { acquire() }

        Thread {
            try {
                ServerManager.runProcess(applicationContext)
            } finally {
                try { wl?.release() } catch (_: Exception) {}
                try { wifi?.release() } catch (_: Exception) {}
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }
}
