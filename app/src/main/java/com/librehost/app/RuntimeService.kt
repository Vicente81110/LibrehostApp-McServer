package com.librehost.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class RuntimeService : Service() {
    private var wl: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel("lh_runtime", "LibreHost", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(this, "lh_runtime")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("LibreHost")
            .setContentText("Instalando el motor…")
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, 1, n, type)

        wl = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "librehost:install")
            .apply { acquire(2 * 60 * 60 * 1000L) }

        Thread {
            try {
                RuntimeInstaller.run(applicationContext)
            } finally {
                try { wl?.release() } catch (_: Exception) {}
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }
}
