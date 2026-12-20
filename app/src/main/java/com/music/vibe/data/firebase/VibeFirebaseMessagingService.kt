package com.music.vibe.data.firebase

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.music.vibe.MainActivity
import com.music.vibe.R
import com.music.vibe.VibeMusicApplication
import com.music.vibe.data.DebugLog
import java.util.concurrent.atomic.AtomicInteger

class VibeFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        DebugLog.d(TAG, "Refreshed FCM registration token")
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        val title = remoteMessage.notification?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: remoteMessage.data["title"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.app_name)
        val body = remoteMessage.notification?.body?.trim()?.takeIf { it.isNotEmpty() }
            ?: remoteMessage.data["body"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: remoteMessage.data["message"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""

        val url = NotificationUrlHandler.extractFromRemoteMessage(remoteMessage)
        if (body.isEmpty() && url == null) return

        showAnnouncementNotification(title, body, url)
    }

    private fun showAnnouncementNotification(title: String, body: String, url: String? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                VibeMusicApplication.ANNOUNCEMENTS_CHANNEL_ID,
                getString(R.string.announcements_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = getString(R.string.announcements_channel_description)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notificationId = notificationIdCounter.incrementAndGet()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!url.isNullOrBlank()) {
                putExtra(NotificationUrlHandler.EXTRA_NOTIFICATION_URL, url)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, VibeMusicApplication.ANNOUNCEMENTS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (body.isNotEmpty()) {
            builder
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        NotificationManagerCompat.from(this).notify(notificationId, builder.build())
    }

    companion object {
        private const val TAG = "VibeFCM"
        private val notificationIdCounter = AtomicInteger(9000)
    }
}
