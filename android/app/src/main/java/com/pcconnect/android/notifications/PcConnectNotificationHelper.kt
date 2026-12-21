package com.pcconnect.android.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pcconnect.android.MainActivity
import com.pcconnect.android.R
import com.pcconnect.android.TroubleshootTopic
import java.util.UUID

enum class NotificationCategory(val label: String) {
    SESSION("Session"),
    PAIRING("Pairing"),
    FILE("File"),
    ALERT("Alert"),
    SYSTEM("System"),
}

data class AppNotificationEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val body: String,
    val category: NotificationCategory,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isRead: Boolean = false,
    val troubleshootTopic: TroubleshootTopic? = null,
)

interface NotificationDispatcher {
    fun updateLiveSessionNotification(title: String, body: String, isConnected: Boolean)
    fun clearLiveSessionNotification()
    fun postAlertNotification(title: String, body: String, category: NotificationCategory)
}

class AndroidNotificationDispatcher(
    private val context: Context,
) : NotificationDispatcher {

    init {
        ensureChannels()
    }

    override fun updateLiveSessionNotification(title: String, body: String, isConnected: Boolean) {
        if (!canPostNotifications(context)) return
        val contentIntent = launchAppIntent()
        val notification = NotificationCompat.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_pcconnect)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(isConnected)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_SESSION, notification)
        }
    }

    override fun clearLiveSessionNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_SESSION)
        }
    }

    override fun postAlertNotification(title: String, body: String, category: NotificationCategory) {
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_pcconnect)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(launchAppIntent())
            .build()

        val id = NOTIFICATION_ID_ALERT_BASE + ((category.ordinal * 31 + title.hashCode()) and 0xFF)
        runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    private fun launchAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val sessionChannel = NotificationChannel(
            CHANNEL_SESSION,
            "Live Remote Session",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows active Wi-Fi TLS or Bluetooth connection status and latency."
            setShowBadge(false)
        }

        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Pairing, Files & Alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Pairing approvals, saved PC files, and connection troubleshooting alerts."
        }

        manager.createNotificationChannel(sessionChannel)
        manager.createNotificationChannel(alertChannel)
    }

    companion object {
        const val CHANNEL_SESSION = "pcconnect_live_session"
        const val CHANNEL_ALERTS = "pcconnect_events"
        private const val NOTIFICATION_ID_SESSION = 48201
        private const val NOTIFICATION_ID_ALERT_BASE = 48300

        fun requiresRuntimePermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }
}
