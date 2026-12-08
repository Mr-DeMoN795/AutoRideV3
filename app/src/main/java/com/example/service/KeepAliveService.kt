package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.R

/**
 * Isolated minimal foreground service to improve AutoRide process/background survival
 * while the user has an active AutoRide RUN session.
 *
 * KeepAliveService is completely decoupled from the automation engine and must never be a dependency
 * for order scanning, parsing, matching, accept, reject, sound, or navigation.
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    @Volatile
    private var isPromotedToForeground = false

    override fun onCreate() {
        super.onCreate()
        promoteToForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isPromotedToForeground) promoteToForeground()
        return if (isPromotedToForeground) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        isKeepAliveRunning = false
        isPromotedToForeground = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
            // Best-effort teardown must never prevent service destruction.
        }
        super.onDestroy()
    }

    fun getHealthSnapshot(): ServiceHealth.ServiceHealthSnapshot = ServiceHealth.getSnapshot()

    private fun promoteToForeground() {
        if (isPromotedToForeground) return
        try {
            ensureNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isKeepAliveRunning = true
            isPromotedToForeground = true
        } catch (e: Throwable) {
            isKeepAliveRunning = false
            isPromotedToForeground = false
            // Fail-open: Notification or foreground promotion errors must never crash the service or app
            Log.w(TAG, "Fail-open: Could not promote KeepAliveService to foreground: ${e.message}")
            try {
                stopSelf()
            } catch (_: Throwable) {
                // Best-effort cleanup
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java) ?: return
            if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = CHANNEL_DESCRIPTION
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                notificationManager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(NOTIFICATION_TITLE)
            .setContentText(NOTIFICATION_TEXT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val TAG = "KeepAliveService"
        const val CHANNEL_ID = "autoride_keepalive_channel"
        const val CHANNEL_NAME = "AutoRide"
        const val CHANNEL_DESCRIPTION = "AutoRide background survival service"
        const val NOTIFICATION_ID = 2001
        const val NOTIFICATION_TITLE = "AutoRide"
        const val NOTIFICATION_TEXT = "Protection active"

        @Volatile
        var isKeepAliveRunning: Boolean = false
            internal set

        fun start(context: Context) {
            try {
                val intent = Intent(context, KeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                // Fail-open: Catch ForegroundServiceStartNotAllowedException, SecurityException,
                // IllegalStateException, or any other runtime failure.
                Log.w(TAG, "Fail-open: Best-effort KeepAliveService start failed: ${e.message}")
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, KeepAliveService::class.java)
                context.stopService(intent)
            } catch (e: Throwable) {
                // Fail-open: Stopping must also be exception-safe
                Log.w(TAG, "Fail-open: Best-effort KeepAliveService stop failed: ${e.message}")
            }
        }

        fun getHealthSnapshot(): ServiceHealth.ServiceHealthSnapshot = ServiceHealth.getSnapshot()
    }
}
