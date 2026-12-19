package com.apyaar.castcore.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps casting alive while the app is in the background. Android may stop an app's
 * work soon after the screen turns off or the user leaves; while this service runs
 * (with a visible notification), the phone keeps serving the video to the TV and
 * keeps Wi-Fi and the CPU awake so playback stays smooth.
 */
class CastKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CASTING -> {
                stopHandler?.invoke()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_SERVICE -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val tvName = intent?.getStringExtra(EXTRA_TV_NAME)
        startInForeground(buildNotification(tvName))
        acquireLocks()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(tvName: String?): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Casting to TV", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, flags)
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, CastKeepAliveService::class.java).setAction(ACTION_STOP_CASTING),
            flags,
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Casting to TV")
            .setContentText(if (tvName.isNullOrBlank()) "Playing on your TV" else "Playing on $tvName")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop casting", stop).build())
            .build()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castcore:casting").apply {
                setReferenceCounted(false)
                acquire(MAX_LOCK_MS) // safety limit
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "castcore:casting")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (e: Exception) {
            // already released
        }
        wakeLock = null
        wifiLock = null
    }

    companion object {
        private const val CHANNEL_ID = "castcore_casting"
        private const val NOTIFICATION_ID = 4711
        private const val EXTRA_TV_NAME = "tv_name"
        private const val ACTION_STOP_CASTING = "com.apyaar.castcore.STOP_CASTING"
        private const val ACTION_STOP_SERVICE = "com.apyaar.castcore.STOP_SERVICE"
        private const val MAX_LOCK_MS = 6L * 60 * 60 * 1000 // 6 hours

        /** Called when the user taps "Stop casting" in the notification. Set by the app. */
        @Volatile
        var stopHandler: (() -> Unit)? = null

        /** Starts the background service. Safe to call again; it just updates the notification. */
        fun start(context: Context, tvName: String?) {
            val intent = Intent(context, CastKeepAliveService::class.java).putExtra(EXTRA_TV_NAME, tvName)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            } catch (e: Exception) {
                // Android refused to start it. Casting still works while the app is open.
            }
        }

        fun stop(context: Context) {
            try {
                context.applicationContext.startService(
                    Intent(context, CastKeepAliveService::class.java).setAction(ACTION_STOP_SERVICE),
                )
            } catch (e: Exception) {
                // not running
            }
        }
    }
}
