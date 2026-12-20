package com.music.vibe.data.firebase

import android.content.Intent
import android.net.Uri
import com.google.firebase.messaging.RemoteMessage
import com.music.vibe.data.listentogether.JamInviteLink
import com.music.vibe.playback.MusicLink
import java.net.URI

/**
 * Validates, normalizes, and classifies URLs delivered via Firebase Cloud Messaging
 * notifications or external release links.
 */
object NotificationUrlHandler {

    const val EXTRA_NOTIFICATION_URL = "url"

    internal val NOTIFICATION_URL_KEYS = listOf(
        "url",
        "link",
        "open_url",
        "deep_link",
        "gcm.notification.link",
        "click_action",
    )

    sealed interface Resolution {
        /** A Listen Together invite (`vibemusic://party/...` or official web invite URL). */
        data class InAppJamInvite(val url: String) : Resolution

        /** A YouTube / YouTube Music track, album, playlist, artist, or search link. */
        data class InAppMusic(val url: String) : Resolution

        /** A safe `http://` or `https://` URL to open in an external browser/app. */
        data class ExternalBrowser(val url: String) : Resolution
    }

    /** Extracts the first non-blank URL candidate from an incoming FCM [RemoteMessage]. */
    fun extractFromRemoteMessage(remoteMessage: RemoteMessage): String? {
        for (key in NOTIFICATION_URL_KEYS) {
            val candidate = remoteMessage.data[key]?.trim()
            if (!candidate.isNullOrEmpty() && normalizeNotificationUrl(candidate) != null) {
                return normalizeNotificationUrl(candidate)
            }
        }
        val notifLink = remoteMessage.notification?.link?.toString()?.trim()
        return normalizeNotificationUrl(notifLink)
    }

    /**
     * Extracts and consumes (removes) any notification URL extra from [intent] so
     * subsequent Activity recreations never re-trigger the navigation.
     */
    fun consumeUrlExtra(intent: Intent?): String? {
        if (intent == null) return null
        var extracted: String? = null
        for (key in NOTIFICATION_URL_KEYS) {
            if (intent.hasExtra(key)) {
                val raw = intent.getStringExtra(key)?.trim()
                intent.removeExtra(key)
                if (extracted == null && !raw.isNullOrEmpty()) {
                    extracted = normalizeNotificationUrl(raw)
                }
            }
        }
        return extracted
    }

    /**
     * Normalizes a raw notification URL string and rejects unsafe schemes (`javascript:`,
     * `file:`, `content:`, `intent:`, `data:`, etc.).
     *
     * Bare domains without a scheme (e.g. `t.me/vibemusicupdates`) are upgraded to `https://`.
     */
    fun normalizeNotificationUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null

        val candidate = if (trimmed.contains("://")) {
            trimmed
        } else if (trimmed.contains(':')) {
            // Contains a non-URL scheme (e.g., javascript:, file:, mailto:, tel:) — reject.
            return null
        } else if (trimmed.contains('.')) {
            "https://$trimmed"
        } else {
            return null
        }

        val parsed = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.trim()
        if (host.isNullOrEmpty()) return null

        return when (scheme) {
            "http", "https" -> candidate
            "vibemusic" -> if (host.equals("party", ignoreCase = true)) candidate else null
            else -> null
        }
    }

    /**
     * Normalizes an explicit in-app external URL click (e.g. GitHub, Telegram, or UPI donation).
     * Allows only `http`, `https`, and `upi`.
     */
    fun normalizeExternalLink(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        if (trimmed.startsWith("upi://", ignoreCase = true)) {
            return trimmed
        }
        return normalizeNotificationUrl(trimmed)?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    /**
     * Classifies a notification URL into an in-app deep link or safe external browser target.
     * Pure JVM-safe logic (does not require Android [Uri] parsing).
     */
    fun resolve(rawUrl: String?): Resolution? {
        val normalized = normalizeNotificationUrl(rawUrl) ?: return null
        if (JamInviteLink.parseInvite(normalized) != null) {
            return Resolution.InAppJamInvite(normalized)
        }
        if (isSupportedInAppMusicUrl(normalized)) {
            return Resolution.InAppMusic(normalized)
        }
        if (normalized.startsWith("http://", ignoreCase = true) ||
            normalized.startsWith("https://", ignoreCase = true)
        ) {
            return Resolution.ExternalBrowser(normalized)
        }
        return null
    }

    /**
     * Routes an in-app deep link into [JamInviteLink] or [MusicLink], or returns an
     * external [Uri] when the URL should be launched in the user's browser.
     */
    fun routeToInAppOrExternalUri(rawUrl: String?): Uri? {
        return when (val resolution = resolve(rawUrl)) {
            is Resolution.InAppJamInvite -> {
                val syntheticIntent = Intent(Intent.ACTION_VIEW, Uri.parse(resolution.url))
                JamInviteLink.consume(syntheticIntent)
                null
            }
            is Resolution.InAppMusic -> {
                val syntheticIntent = Intent(Intent.ACTION_VIEW, Uri.parse(resolution.url))
                if (MusicLink.consume(syntheticIntent)) {
                    null
                } else {
                    Uri.parse(resolution.url)
                }
            }
            is Resolution.ExternalBrowser -> Uri.parse(resolution.url)
            null -> null
        }
    }

    private fun isSupportedInAppMusicUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        if (host == "youtu.be") {
            return uri.path.orEmpty().trim('/').isNotEmpty()
        }
        if (host != "youtube.com" && host != "music.youtube.com" && host != "m.youtube.com") {
            return false
        }
        val firstSegment = uri.path.orEmpty().trim('/').substringBefore('/')
        val query = uri.rawQuery.orEmpty()
        return when (firstSegment) {
            "watch" -> query.contains("v=") || query.contains("list=")
            "playlist" -> query.contains("list=")
            "shorts", "embed", "v", "channel", "browse" ->
                uri.path.orEmpty().trim('/').contains('/')
            "search" -> query.contains("q=")
            else -> query.contains("list=")
        }
    }
}
