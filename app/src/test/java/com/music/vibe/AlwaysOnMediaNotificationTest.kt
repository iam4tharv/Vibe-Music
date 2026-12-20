package com.music.vibe

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.music.vibe.playback.AlwaysOnMediaNotification
import com.music.vibe.playback.PlaybackDiagnostics
import com.music.vibe.playback.PlaybackService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlwaysOnMediaNotificationTest {

    class DummyService : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
    }

    @Test
    fun buildStandbyNotification_emptyQueue_isOngoingWithPlayAction() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = AlwaysOnMediaNotification.buildStandbyNotification(
            context = context,
            session = null,
            currentItem = null,
            hasPrevious = false,
            hasNext = false,
            artwork = null,
            contentIntent = contentIntent,
        )

        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and Notification.FLAG_NO_CLEAR != 0)
        assertEquals(1, notification.actions?.size)
        assertEquals(context.getString(R.string.play), notification.actions?.first()?.title?.toString())
        assertEquals(
            context.getString(R.string.app_name),
            notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            context.getString(R.string.notification_tap_play_to_start),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
    }

    @Test
    fun buildStandbyNotification_restoredTrack_showsMetadataAndTransportActions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val item = MediaItem.Builder()
            .setMediaId("track-1")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Midnight City")
                    .setArtist("M83")
                    .build(),
            )
            .build()

        val notification = AlwaysOnMediaNotification.buildStandbyNotification(
            context = context,
            session = null,
            currentItem = item,
            hasPrevious = true,
            hasNext = true,
            artwork = null,
            contentIntent = contentIntent,
        )

        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and Notification.FLAG_NO_CLEAR != 0)
        assertEquals("Midnight City", notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("M83", notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals(3, notification.actions?.size)
        assertEquals(context.getString(R.string.notification_action_previous), notification.actions!![0].title?.toString())
        assertEquals(context.getString(R.string.play), notification.actions!![1].title?.toString())
        assertEquals(context.getString(R.string.notification_action_next), notification.actions!![2].title?.toString())
    }

    @Test
    fun promoteToForeground_startsForegroundServiceWithSharedNotificationId() {
        val controller = Robolectric.buildService(DummyService::class.java).create()
        val service = controller.get()
        val contentIntent = PendingIntent.getActivity(
            service,
            0,
            Intent(service, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = AlwaysOnMediaNotification.buildStandbyNotification(
            context = service,
            session = null,
            currentItem = null,
            hasPrevious = false,
            hasNext = false,
            artwork = null,
            contentIntent = contentIntent,
        )

        val promoted = AlwaysOnMediaNotification.promoteToForeground(service, notification)

        assertTrue(promoted)
        val shadow = Shadows.shadowOf(service)
        assertEquals(AlwaysOnMediaNotification.NOTIFICATION_ID, shadow.lastForegroundNotificationId)
        assertNotNull(shadow.lastForegroundNotification)
        assertTrue(PlaybackDiagnostics.snapshot.foregroundRunning)
    }

    @Test
    fun ensureForegroundServiceStarted_dispatchesKeepForegroundIntent() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val shadowApp = Shadows.shadowOf(context as android.app.Application)
        shadowApp.clearStartedServices()

        AlwaysOnMediaNotification.ensureForegroundServiceStarted(context)

        val startedIntent = shadowApp.nextStartedService
        assertNotNull(startedIntent)
        assertEquals(PlaybackService::class.java.name, startedIntent.component?.className)
        assertEquals(AlwaysOnMediaNotification.ACTION_KEEP_FOREGROUND, startedIntent.action)
    }
}
