package com.music.vibe.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.music.vibe.data.DebugLog as Log
import java.net.URI
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val YOUTUBE_FALLBACK_ORIGIN = "https://www.youtube.com"

private const val LOGIN_URL =
    "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube&passive=true" +
    "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

private const val TAG = "VibeMusic"
private const val AUTO_DETECT_POLL_MS = 200L
private const val AUTO_DETECT_MAX_POLLS = 25
private const val AUTO_DETECT_COOKIE_FALLBACK_POLL = 15

/**
 * In-app Google sign-in for YouTube Music, and the way to change which channel
 * it listens as.
 *
 * [WebSessionMode.SIGN_IN] loads the standard Google web login with
 * `continue=music.youtube.com`. The user authenticates directly against
 * accounts.google.com (2FA, passkeys etc. all work — it's the real page). As
 * soon as Google redirects back to music.youtube.com with valid signing
 * cookies and a signed-in page session, cookies and `ytcfg` identity are
 * captured automatically without waiting for a manual button tap.
 *
 * [WebSessionMode.SWITCH_CHANNEL] keeps existing cookies and opens YouTube Music
 * itself, so the listener can use the avatar menu's own Accounts list and
 * confirm the selected profile via [captureRequest].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtMusicLoginScreen(
    mode: WebSessionMode,
    /** Cookie snapshot to install before opening an existing account's channel picker. */
    initialCookie: String? = null,
    onCaptured: (CapturedSession) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Raise to take the session from the page as it stands. Ignored at its
     * initial value, so arriving on the screen doesn't capture anything.
     */
    captureRequest: Int = 0,
    /** Told when a capture was asked for and there was no session to take. */
    onCaptureUnavailable: () -> Unit = {},
    /** True once a YouTube Music page is reached. */
    onPageReady: (Boolean) -> Unit = {},
    /** Invoked when automatic login detection starts verifying a captured session. */
    onAutoCaptureStarted: () -> Unit = {},
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var onMusicOrigin by remember(mode) { mutableStateOf(false) }
    var autoCaptureDispatched by remember(mode) { mutableStateOf(false) }

    val currentOnCaptured by rememberUpdatedState(onCaptured)
    val currentOnUnavailable by rememberUpdatedState(onCaptureUnavailable)
    val currentOnPageReady by rememberUpdatedState(onPageReady)
    val currentOnAutoCaptureStarted by rememberUpdatedState(onAutoCaptureStarted)

    LaunchedEffect(captureRequest) {
        if (captureRequest == 0) return@LaunchedEffect
        val view = webView
        if (view == null) currentOnUnavailable()
        else captureFrom(view, currentOnCaptured, currentOnUnavailable)
    }

    LaunchedEffect(mode, onMusicOrigin) {
        if (mode != WebSessionMode.SIGN_IN || !onMusicOrigin || autoCaptureDispatched) {
            return@LaunchedEffect
        }
        for (attempt in 0 until AUTO_DETECT_MAX_POLLS) {
            if (autoCaptureDispatched) return@LaunchedEffect
            val view = webView ?: return@LaunchedEffect
            if (!onMusicOrigin && !isMusicOriginUrl(view.url)) return@LaunchedEffect

            val cookies = readMusicCookies()
            if (cookies != null && AuthStore.hasApiSid(cookies)) {
                val rawConfig = evaluateJs(view, YTCFG_PROBE)
                val captured = parseCapturedSession(
                    cookies = cookies,
                    rawConfig = rawConfig,
                    allowCookieOnlyFallback = attempt >= AUTO_DETECT_COOKIE_FALLBACK_POLL,
                )
                if (captured != null) {
                    autoCaptureDispatched = true
                    runCatching { CookieManager.getInstance().flush() }
                    currentOnAutoCaptureStarted()
                    currentOnCaptured(captured)
                    return@LaunchedEffect
                }
            }
            delay(AUTO_DETECT_POLL_MS)
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            // Clearing the local jar is enough to show a fresh Google login.
            // Never visit accounts.google.com/Logout here: that invalidates a
            // previously saved account on Google's server, so adding account B
            // silently breaks account A.
            if (mode == WebSessionMode.SIGN_IN) BrowserSession.clearGoogleCookies()
            else initialCookie?.let(BrowserSession::installGoogleCookies)
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true

                webViewClient = object : WebViewClient() {
                    private fun handleNavigation(url: String?) {
                        val onMusic = isMusicOriginUrl(url)
                        onMusicOrigin = onMusic
                        currentOnPageReady(onMusic)
                    }

                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                        handleNavigation(url)
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        handleNavigation(url)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        handleNavigation(url)
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?,
                    ): Boolean = true
                }

                webView = this
                loadUrl(if (mode == WebSessionMode.SIGN_IN) LOGIN_URL else "$MUSIC_ORIGIN/")
            }
        },
    )
}

private suspend fun evaluateJs(view: WebView, script: String): String? =
    suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(script) { raw ->
            if (cont.isActive) cont.resume(raw)
        }
    }

private fun readMusicCookies(): String? {
    val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return null
    val primary = runCatching { manager.getCookie(MUSIC_ORIGIN) }.getOrNull()
    if (primary != null && AuthStore.hasApiSid(primary)) return primary
    val fallback = runCatching { manager.getCookie(YOUTUBE_FALLBACK_ORIGIN) }.getOrNull()
    if (fallback != null && AuthStore.hasApiSid(fallback)) return fallback
    return primary ?: fallback
}

/**
 * Takes the session from [view], if it is holding one.
 *
 * @return whether there was one to take. False means the cookie jar has no
 *   signing secret in it yet — the page is mid-login, or is not a YouTube page
 *   at all — and the caller should leave the screen open rather than saving
 *   something that cannot sign a request. See [AuthStore.hasApiSid].
 */
private fun captureFrom(
    view: WebView,
    onCaptured: (CapturedSession) -> Unit,
    onUnavailable: () -> Unit,
) {
    val cookies = readMusicCookies()
    if (cookies == null || !AuthStore.hasApiSid(cookies)) {
        onUnavailable()
        return
    }
    // Flushed here rather than left to the WebView's own schedule: the screen
    // is usually closing in the next frame, and a cookie jar written after
    // that is a jar the next sign-in reads instead of this one.
    runCatching { CookieManager.getInstance().flush() }

    view.evaluateJavascript(YTCFG_PROBE) { raw ->
        val session = parseCapturedSession(cookies = cookies, rawConfig = raw)
        if (session == null) {
            Log.w(TAG, "confirmation requested before the page exposed a signed-in identity")
            onUnavailable()
            return@evaluateJavascript
        }
        onCaptured(session)
    }
}

@VisibleForTesting
internal fun isMusicOriginUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("music.youtube.com", ignoreCase = true)
}

@VisibleForTesting
internal fun parseCapturedSession(
    cookies: String?,
    rawConfig: String?,
    allowCookieOnlyFallback: Boolean = false,
): CapturedSession? {
    if (cookies.isNullOrBlank() || !AuthStore.hasApiSid(cookies)) return null
    val config = rawConfig.parseConfig()
    val loggedIn = config?.get("loggedIn").let {
        it is JsonPrimitive && it.content == "true"
    }
    if (config == null || !loggedIn) {
        if (!allowCookieOnlyFallback) return null
        return CapturedSession(
            cookie = cookies,
            pageId = null,
            dataSyncId = null,
            authUser = null,
            visitorData = null,
            clientVersion = null,
            loggedIn = true,
        )
    }
    val pageId = config.string("pageId")
    return CapturedSession(
        cookie = cookies,
        // A delegated identity is the most specific answer the live
        // page can give. Otherwise normalise its DATASYNC_ID.
        dataSyncId = pageId ?: normalizeDataSyncId(config.string("dataSyncId")),
        pageId = pageId,
        authUser = config.string("authUser"),
        visitorData = config.string("visitorData"),
        clientVersion = config.string("clientVersion"),
        loggedIn = true,
    )
}

/**
 * The identity of the page as the page itself has it.
 *
 * Returns an object rather than a string so the WebView serialises it — a
 * probe that stringified its own result would come back double-encoded. A page
 * without `ytcfg` (an error page, a redirect that hasn't landed) returns null,
 * which is a fine answer and not an error.
 */
private const val YTCFG_PROBE = """
(function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})()
"""

private val json = Json { ignoreUnknownKeys = true }

/** The probe's result, or null for anything that isn't the object it promises. */
private fun String?.parseConfig(): JsonObject? =
    this?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
