package com.music.vibe

import com.music.vibe.data.firebase.NotificationUrlHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationUrlHandlerTest {

    @Test
    fun normalizesValidHttpsHttpBareDomainsAndCustomPartyScheme() {
        assertEquals(
            "https://github.com/iam4tharv/vibe-music/releases",
            NotificationUrlHandler.normalizeNotificationUrl("https://github.com/iam4tharv/vibe-music/releases"),
        )
        assertEquals(
            "http://example.com/news",
            NotificationUrlHandler.normalizeNotificationUrl("  http://example.com/news  "),
        )
        assertEquals(
            "https://t.me/vibemusicupdates",
            NotificationUrlHandler.normalizeNotificationUrl("t.me/vibemusicupdates"),
        )
        assertEquals(
            "vibemusic://party/ABC123",
            NotificationUrlHandler.normalizeNotificationUrl("vibemusic://party/ABC123"),
        )
    }

    @Test
    fun rejectsUnsafeSchemesAndMalformedInputs() {
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("javascript:alert(1)"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("file:///etc/passwd"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("content://com.android.contacts/data"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("intent://scan/#Intent;end"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("data:text/html,<h1>x</h1>"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("vibemusic://settings/evil"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("https://example.com/has space"))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl("   "))
        assertNull(NotificationUrlHandler.normalizeNotificationUrl(null))
    }

    @Test
    fun externalLinkNormalizationAllowsUpiAndHttpsWhileBlockingUnsafeSchemes() {
        val upi = "upi://pay?pa=dev.atharv@fam&pn=Atharv&cu=INR&tn=Donation%20to%20Vibe%20Music"
        assertEquals(upi, NotificationUrlHandler.normalizeExternalLink(upi))
        assertEquals(
            "https://github.com/iam4tharv/vibe-music",
            NotificationUrlHandler.normalizeExternalLink("github.com/iam4tharv/vibe-music"),
        )
        assertNull(NotificationUrlHandler.normalizeExternalLink("javascript:alert(1)"))
        assertNull(NotificationUrlHandler.normalizeExternalLink("file:///sdcard/secret.txt"))
    }

    @Test
    fun resolvesNotificationUrlsToInAppRoutesOrExternalBrowser() {
        assertEquals(
            NotificationUrlHandler.Resolution.InAppJamInvite("vibemusic://party/AB12CD"),
            NotificationUrlHandler.resolve("vibemusic://party/AB12CD"),
        )
        assertEquals(
            NotificationUrlHandler.Resolution.InAppJamInvite("https://bitchord.kushagrasingh.in/invite/AB12CD"),
            NotificationUrlHandler.resolve("https://bitchord.kushagrasingh.in/invite/AB12CD"),
        )
        assertEquals(
            NotificationUrlHandler.Resolution.InAppMusic("https://music.youtube.com/watch?v=dQw4w9WgXcQ"),
            NotificationUrlHandler.resolve("https://music.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            NotificationUrlHandler.Resolution.InAppMusic("https://youtu.be/dQw4w9WgXcQ"),
            NotificationUrlHandler.resolve("https://youtu.be/dQw4w9WgXcQ"),
        )
        assertEquals(
            NotificationUrlHandler.Resolution.ExternalBrowser("https://t.me/vibemusicupdates"),
            NotificationUrlHandler.resolve("t.me/vibemusicupdates"),
        )
        assertEquals(
            NotificationUrlHandler.Resolution.ExternalBrowser("https://github.com/iam4tharv/vibe-music/releases/tag/v2.0.0"),
            NotificationUrlHandler.resolve("https://github.com/iam4tharv/vibe-music/releases/tag/v2.0.0"),
        )
    }
}
