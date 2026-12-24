package com.highmolee.venomsymbiote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder

/** Foreground keep-alive service with a low-priority ongoing notification. */
class VenomService : Service() {
    companion object {
        const val CHANNEL_ID = "venom_alive"
        const val NOTIFICATION_ID = 0x56454E
        const val ACTION_EXIT_DESKTOP = "com.highmolee.venomsymbiote.EXIT_DESKTOP"
        @Volatile var instance: VenomService? = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        PowerPolicy.init(applicationContext)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "共生体运行状态", NotificationManager.IMPORTANCE_LOW)
            ch.description = "保持毒液共生体在前台持续运行"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    /** Rebuild the ongoing notification, e.g. after toggling desktop-pet mode. */
    fun refreshNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val settings = Intent(this, MainActivity::class.java).apply {
            action = "com.highmolee.venomsymbiote.OPEN_CONSOLE"
            putExtra("console", true)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val settingsPi = PendingIntent.getActivity(this, 1, settings,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        val b = builder
            .setSmallIcon(R.drawable.ic_stat_venom)
            .setContentIntent(pi)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
        if (DesktopPetMode.active) {
            val exit = Intent(this, VenomService::class.java).apply {
                action = ACTION_EXIT_DESKTOP
            }
            val exitPi = PendingIntent.getService(this, 2, exit,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.setContentTitle("毒液共生体 · 桌宠形态")
            b.setContentText("正在桌面漫游 · 点按返回应用")
            b.addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_venom),
                "返回应用", pi).build())
            b.addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_venom),
                "关闭桌宠", exitPi).build())
        } else {
            b.setContentTitle("毒液共生体")
            b.setContentText("共生体正在运行")
            b.addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_venom),
                "调试台", settingsPi).build())
        }
        return b.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT_DESKTOP) {
            DesktopPetMode.exit(applicationContext)
            return START_STICKY
        }
        // Optional automation hook: adb shell am startservice ... --es demo crawl
        val demo = intent?.getStringExtra("demo")
        if (!demo.isNullOrEmpty()) {
            try { NativeBridge.nativeDemo(demo) } catch (_: Throwable) {}
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) instance = null
        if (DesktopPetMode.active) DesktopPetMode.exit(applicationContext)
        if (!MainActivity.alive) {
            try { AudioReader.stop() } catch (_: Throwable) {}
            try { NativeBridge.nativeShutdown() } catch (_: Throwable) {}
        }
        super.onDestroy()
    }
}
