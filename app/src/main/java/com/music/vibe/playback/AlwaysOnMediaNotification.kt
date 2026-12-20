package com.music.vibe.playback

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.collect.ImmutableList
import com.music.vibe.R
import com.music.vibe.data.TrackLog
import com.music.vibe.data.model.NOTIFICATION_ART_PX

/**
 * Wraps Media3's [DefaultMediaNotificationProvider] so the playback notification
 * remains marked ongoing across both playing and paused states, including after
 * asynchronous artwork updates complete.
 */
@OptIn(UnstableApi::class)
internal class AlwaysOnMediaNotificationProvider(
    private val delegate: DefaultMediaNotificationProvider,
) : MediaNotification.Provider {

    @Volatile
    var lastNotification: Notification? = null
        private set

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val wrappedCallback = MediaNotification.Provider.Callback { updated ->
            AlwaysOnMediaNotification.markOngoing(updated.notification)
            lastNotification = updated.notification
            onNotificationChangedCallback.onNotificationChanged(updated)
        }
        val created = delegate.createNotification(
            mediaSession,
            mediaButtonPreferences,
            actionFactory,
            wrappedCallback,
        )
        AlwaysOnMediaNotification.markOngoing(created.notification)
        lastNotification = created.notification
        return created
    }

    override fun handleCustomCommand(
        session: MediaSession,
        action: String,
        extras: Bundle,
    ): Boolean = delegate.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        delegate.getNotificationChannelInfo()
}

/**
 * Helpers for keeping [PlaybackService]'s media notification banner always visible
 * and backed by an active `mediaPlayback` foreground service even while idle or paused.
 */
@OptIn(UnstableApi::class)
internal object AlwaysOnMediaNotification {

    const val CHANNEL_ID: String = PlaybackDiagnostics.DEFAULT_PLAYBACK_CHANNEL_ID

    /** Shared with [DefaultMediaNotificationProvider] so standby and live playback update in-place. */
    const val NOTIFICATION_ID: Int = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID

    const val ACTION_KEEP_FOREGROUND = "com.music.vibe.action.KEEP_FOREGROUND"
    const val ACTION_NOTIFICATION_PLAY = "com.music.vibe.action.NOTIFICATION_PLAY"
    const val ACTION_NOTIFICATION_PREVIOUS = "com.music.vibe.action.NOTIFICATION_PREVIOUS"
    const val ACTION_NOTIFICATION_NEXT = "com.music.vibe.action.NOTIFICATION_NEXT"

    private const val REQUEST_PLAY = 4101
    private const val REQUEST_PREVIOUS = 4102
    private const val REQUEST_NEXT = 4103

    /**
     * Ensures [PlaybackService] is running as a persistent `mediaPlayback`
     * foreground service so the music notification banner stays active and
     * tapping Play starts playback immediately.
     */
    fun ensureForegroundServiceStarted(context: Context) {
        val app = context.applicationContext
        val intent = Intent(app, PlaybackService::class.java)
            .setAction(ACTION_KEEP_FOREGROUND)
        runCatching {
            ContextCompat.startForegroundService(app, intent)
        }.onFailure { err ->
            TrackLog.w("Vibe Music", "Could not start foreground PlaybackService: ${err.message}")
        }
    }

    fun ensurePlaybackChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.playback_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun markOngoing(notification: Notification): Notification = notification.apply {
        flags = flags or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR
    }

    fun buildStandbyNotification(
        context: Context,
        session: MediaSession?,
        currentItem: MediaItem?,
        hasPrevious: Boolean,
        hasNext: Boolean,
        artwork: Bitmap?,
        contentIntent: PendingIntent,
    ): Notification {
        ensurePlaybackChannel(context)
        val metadata = currentItem?.mediaMetadata
        val title = metadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.app_name)
        val subtitle = metadata?.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: if (currentItem != null) {
                context.getString(R.string.notification_ready_to_play)
            } else {
                context.getString(R.string.notification_tap_play_to_start)
            }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (artwork != null && !artwork.isRecycled) {
            builder.setLargeIcon(artwork)
        }

        val compactActionIndices = mutableListOf<Int>()
        var actionIndex = 0
        if (currentItem != null && hasPrevious) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_widget_previous,
                    context.getString(R.string.notification_action_previous),
                    serviceActionPendingIntent(context, ACTION_NOTIFICATION_PREVIOUS, REQUEST_PREVIOUS),
                ).build(),
            )
            compactActionIndices += actionIndex++
        }

        builder.addAction(
            NotificationCompat.Action.Builder(
                R.drawable.ic_widget_play,
                context.getString(R.string.play),
                serviceActionPendingIntent(context, ACTION_NOTIFICATION_PLAY, REQUEST_PLAY),
            ).build(),
        )
        compactActionIndices += actionIndex++

        if (currentItem != null && hasNext) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_widget_next,
                    context.getString(R.string.notification_action_next),
                    serviceActionPendingIntent(context, ACTION_NOTIFICATION_NEXT, REQUEST_NEXT),
                ).build(),
            )
            compactActionIndices += actionIndex
        }

        if (session != null) {
            val mediaStyle = MediaStyleNotificationHelper.MediaStyle(session)
                .setShowActionsInCompactView(*compactActionIndices.toIntArray())
            builder.setStyle(mediaStyle)
        }

        return markOngoing(builder.build())
    }

    /**
     * Promotes [service] to foreground with `mediaPlayback` service type.
     * Falls back to posting the notification directly if Android's background FGS
     * restrictions reject foreground promotion (e.g., on an OS-initiated sticky restart).
     */
    fun promoteToForeground(service: Service, notification: Notification): Boolean {
        markOngoing(notification)
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(service, NOTIFICATION_ID, notification, foregroundType)
            PlaybackDiagnostics.updateForeground(true)
            true
        } catch (e: Exception) {
            val isStartRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            if (isStartRestricted || e is SecurityException || e is IllegalStateException) {
                TrackLog.w("Vibe Music", "Foreground promotion skipped (${e.javaClass.simpleName}): ${e.message}")
                runCatching {
                    NotificationManagerCompat.from(service).notify(NOTIFICATION_ID, notification)
                }
                PlaybackDiagnostics.updateForeground(false)
                false
            } else {
                throw e
            }
        }
    }

    suspend fun loadArtworkBitmap(context: Context, artworkUri: Uri?): Bitmap? {
        val uri = artworkUri ?: return null
        val request = ImageRequest.Builder(context)
            .data(uri)
            .size(NOTIFICATION_ART_PX)
            .allowHardware(false)
            .build()
        val result = runCatching { SingletonImageLoader.get(context).execute(request) }.getOrNull()
        return (result as? SuccessResult)?.image?.toBitmap()
    }

    private fun serviceActionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, PlaybackService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, requestCode, intent, flags)
        } else {
            PendingIntent.getService(context, requestCode, intent, flags)
        }
    }
}
