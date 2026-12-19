package ru.billy.watchadb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class KeepAliveService : Service() {

    companion object {
        @Volatile var status: String = "служба не запущена"
        @Volatile var busy: Boolean = false
    }

    @Volatile private var running = false
    private var worker: Thread? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_STICKY
        running = true

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("keep", "Связь с часами", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "keep")
            .setContentTitle("Watch ADB")
            .setContentText("Держу связь с часами")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "watchadb").apply {
            setReferenceCounted(false)
            acquire()
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "watchadb:keep").apply {
            setReferenceCounted(false)
            acquire()
        }

        status = "запускаюсь…"
        worker = Thread {
            while (running) {
                try {
                    if (!busy) tick()
                } catch (e: Throwable) {
                    status = "ошибка: ${e.message}"
                }
                try {
                    Thread.sleep(8000)
                } catch (_: InterruptedException) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        return START_STICKY
    }

    private fun ping(mgr: AdbMgr): Boolean {
        val st = mgr.openStream("shell:echo ok")
        try {
            return st.openInputStream().readBytes().toString(Charsets.UTF_8).contains("ok")
        } finally {
            st.close()
        }
    }

    private fun tick() {
        val mgr = AdbMgr.get(this)
        val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        var ok = false
        if (mgr.isConnected) {
            ok = try { ping(mgr) } catch (e: Throwable) { false }
        }
        if (!ok) {
            val a = getSharedPreferences("p", MODE_PRIVATE).getString("conn", "") ?: ""
            val i = a.lastIndexOf(':')
            if (i <= 0) {
                status = "укажите адрес подключения"
                return
            }
            status = "связь потеряна, переподключаюсь…"
            try { mgr.disconnect() } catch (_: Throwable) { }
            ok = try {
                mgr.connect(a.substring(0, i).trim(), a.substring(i + 1).trim().toInt())
            } catch (e: Throwable) {
                status = "нет связи: ${e.message}"
                false
            }
        }
        if (ok) status = "подключено ✔ ($now)"
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        try { wifiLock?.release() } catch (_: Throwable) { }
        try { wakeLock?.release() } catch (_: Throwable) { }
        status = "служба остановлена"
        super.onDestroy()
    }
}