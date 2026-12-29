package com.music.vibe.data.innertube.potoken

import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.music.vibe.data.MonotonicClock
import com.music.vibe.data.TrackLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One loaded BotGuard: a browser page that has run the challenge, holds an
 * integrity token, and mints PoTokens from it until it expires or dies. The
 * phone's is an Android WebView, the desktop's a JavaFX one; both drive the
 * same [PO_TOKEN_HTML].
 */
interface PoTokenMinter {
    /** Past the integrity token's lifetime, less a margin. */
    val isExpired: Boolean

    /** The page crashed, threw after start-up, or a mint timed out. */
    val isDead: Boolean

    /** A PoToken bound to [identifier] — a visitor data or a video id. */
    suspend fun generatePoToken(identifier: String): String

    /** Tears the page down, on whatever thread the browser needs. */
    fun close()
}

/**
 * BotGuard PoTokens for YouTube's web clients, minted in a browser page.
 *
 * Keeps one loaded page per session (visitor data): the session's streaming
 * token is minted once when the page is made, and each track's player token is
 * minted from the same page.
 *
 * Minter initialization is coalesced onto an internal background scope so:
 * - Concurrent callers share one WebView boot instead of spawning competing WebViews.
 * - A caller's wait timeout does not kill a cold WebView boot mid-flight; once the
 *   background boot finishes, every subsequent track mints in milliseconds.
 * - Any non-cancellation failure returns `null` (with a brief retry cooldown) so
 *   InnerTubeX can cleanly fall through to non-BotGuard clients rather than aborting.
 */
class PoTokenGenerator(
    private val createMinter: suspend () -> PoTokenMinter,
    private val available: () -> Boolean = { true },
    private val onMinterReady: (() -> Unit)? = null,
) {
    private val TAG = "PoTokenGenerator"

    private data class SessionMinter(
        val sessionId: String,
        val minter: PoTokenMinter,
        val streamingPot: String,
    )

    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Mutex()

    @Volatile
    private var webViewBadImpl = false

    @Volatile
    private var lastFailureAtMs = 0L

    @Volatile
    private var activeSession: SessionMinter? = null
    private var inFlightInit: Deferred<SessionMinter>? = null
    private var inFlightSessionId: String? = null

    /** Whether a live, unexpired BotGuard PoToken minter is currently warmed and ready. */
    val isReady: Boolean
        get() = activeSession?.let { !it.minter.isExpired && !it.minter.isDead } == true

    /**
     * Kicks off background WebView + BotGuard warm-up for [sessionId] so the minter
     * is already ready before the first playback tap.
     */
    fun prewarm(sessionId: String) {
        if (sessionId.isBlank() || !available() || webViewBadImpl) return
        initScope.launch {
            runCatching { getOrStartSessionInit(sessionId, forceRecreate = false)?.await() }
        }
    }

    suspend fun getWebClientPoToken(videoId: String, sessionId: String): PoTokenResult? {
        val supported = available()
        TrackLog.d(TAG, "WebView state: supported=$supported, badImpl=$webViewBadImpl")
        if (!supported || webViewBadImpl) {
            TrackLog.d(TAG, "WebView not available: supported=$supported, badImpl=$webViewBadImpl")
            return null
        }
        return try {
            mintForVideo(videoId, sessionId, allowRetry = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            TrackLog.w(TAG, "Could not obtain PO token because WebView is unavailable")
            webViewBadImpl = true
            null
        } catch (e: Exception) {
            // Return null rather than throwing so InnerTubeX can try clients that do not
            // require a Web BotGuard PoToken.
            TrackLog.w(TAG, "PO token unavailable (${e::class.simpleName ?: "unknown"}): ${e.message}")
            null
        }
    }

    suspend fun close() {
        stateLock.withLock {
            inFlightInit?.cancel()
            inFlightInit = null
            inFlightSessionId = null
            activeSession?.let { old ->
                runCatching { old.minter.close() }
                    .onFailure { TrackLog.w(TAG, "PO token WebView cleanup failed: ${it.message}") }
            }
            activeSession = null
        }
    }

    private suspend fun mintForVideo(
        videoId: String,
        sessionId: String,
        allowRetry: Boolean,
    ): PoTokenResult? {
        val existing = currentHealthySession(sessionId)
        val (session, freshlyCreated) = if (existing != null) {
            existing to false
        } else {
            val deferred = getOrStartSessionInit(sessionId, forceRecreate = false) ?: return null
            val waited = withTimeoutOrNull(COLD_WAIT_TIMEOUT_MS) {
                deferred.await()
            }
            if (waited == null) {
                // Do NOT cancel `deferred`: let the cold WebView finish warming in the
                // background so the very next playback request gets a warm minter immediately.
                TrackLog.w(TAG, "PoToken warm-up still running after ${COLD_WAIT_TIMEOUT_MS}ms; proceeding without PoToken")
                return null
            }
            waited to true
        }

        val playerPot = try {
            withTimeoutOrNull(MINT_WAIT_TIMEOUT_MS) {
                session.minter.generatePoToken(videoId)
            } ?: run {
                TrackLog.w(TAG, "PoToken mint timed out after ${MINT_WAIT_TIMEOUT_MS}ms; proceeding without PoToken")
                return null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            throw e
        } catch (e: Exception) {
            if (!freshlyCreated && allowRetry) {
                TrackLog.w(TAG, "PO-token mint failed on existing WebView (${e.message}); recreating")
                val recreated = getOrStartSessionInit(sessionId, forceRecreate = true) ?: return null
                val newSession = withTimeoutOrNull(COLD_WAIT_TIMEOUT_MS) { recreated.await() } ?: return null
                val retryPot = withTimeoutOrNull(MINT_WAIT_TIMEOUT_MS) {
                    newSession.minter.generatePoToken(videoId)
                } ?: return null
                return PoTokenResult(
                    playerRequestPoToken = newSession.streamingPot,
                    streamingDataPoToken = retryPot,
                )
            }
            TrackLog.w(TAG, "PO-token mint failed (${e::class.simpleName ?: "unknown"}): ${e.message}")
            return null
        }

        TrackLog.d(TAG, "PO token generated successfully")
        return PoTokenResult(
            playerRequestPoToken = session.streamingPot,
            streamingDataPoToken = playerPot,
        )
    }

    private suspend fun currentHealthySession(sessionId: String): SessionMinter? =
        stateLock.withLock {
            activeSession?.takeIf {
                it.sessionId == sessionId && !it.minter.isExpired && !it.minter.isDead
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun getOrStartSessionInit(
        sessionId: String,
        forceRecreate: Boolean,
    ): Deferred<SessionMinter>? = stateLock.withLock {
        val now = MonotonicClock.nowMs()
        if (!forceRecreate) {
            activeSession
                ?.takeIf { it.sessionId == sessionId && !it.minter.isExpired && !it.minter.isDead }
                ?.let { ready ->
                    return@withLock initScope.async { ready }
                }
            inFlightInit
                ?.takeIf { it.isActive && inFlightSessionId == sessionId }
                ?.let { return@withLock it }
            if (lastFailureAtMs > 0L && now - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
                TrackLog.d(TAG, "Skipping PoToken WebView boot during failure cooldown")
                return@withLock null
            }
        } else {
            inFlightInit?.cancel()
            inFlightInit = null
            inFlightSessionId = null
        }

        // Tear down stale minter before starting a fresh one.
        activeSession?.let { old ->
            runCatching { old.minter.close() }
        }
        activeSession = null
        inFlightSessionId = sessionId

        val deferred = initScope.async {
            TrackLog.d(TAG, "Creating new PoTokenWebView (forceRecreate=$forceRecreate)")
            val newGenerator = createMinter()
            val newStreamingPot = try {
                newGenerator.generatePoToken(sessionId)
            } catch (t: Throwable) {
                runCatching { newGenerator.close() }
                throw t
            }
            SessionMinter(
                sessionId = sessionId,
                minter = newGenerator,
                streamingPot = newStreamingPot,
            )
        }
        inFlightInit = deferred

        deferred.invokeOnCompletion { cause ->
            initScope.launch {
                stateLock.withLock {
                    if (inFlightInit === deferred) {
                        inFlightInit = null
                        inFlightSessionId = null
                    }
                    if (cause == null) {
                        val ready = runCatching { deferred.getCompleted() }.getOrNull()
                        if (ready != null) {
                            activeSession = ready
                            lastFailureAtMs = 0L
                            TrackLog.d(TAG, "Streaming PO token ready")
                            onMinterReady?.invoke()
                        }
                    } else if (cause !is CancellationException) {
                        if (cause is BadWebViewException) {
                            webViewBadImpl = true
                        } else {
                            lastFailureAtMs = MonotonicClock.nowMs()
                        }
                    }
                }
            }
        }
        deferred
    }

    /** This generator as InnerTubeX's token provider, for WEB_REMIX and the other BotGuard clients. */
    fun asTokenProvider(): TokenProvider = object : TokenProvider {
        override val capabilities = TokenProviderCapabilities(
            providers = setOf(PoTokenProviderKind.WEB_BOTGUARD),
            usesWebView = true,
        )

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?,
        ): com.metrolist.innertubex.extraction.PoTokenResult? =
            getWebClientPoToken(videoId, visitorData)?.let { token ->
                com.metrolist.innertubex.extraction.PoTokenResult(
                    playerRequestToken = token.playerRequestPoToken,
                    streamingDataToken = token.streamingDataPoToken,
                    visitorData = visitorData,
                )
            }

        override suspend fun close() {
            this@PoTokenGenerator.close()
        }
    }

    private companion object {
        /** Cold WebView + BotGuard boot budget before a caller proceeds without waiting further. */
        const val COLD_WAIT_TIMEOUT_MS = 18_000L

        /** Per-track mint budget once the minter WebView is already initialized. */
        const val MINT_WAIT_TIMEOUT_MS = 6_000L

        /** Cooldown after a genuine WebView/network init failure so concurrent calls don't thrash. */
        const val FAILURE_COOLDOWN_MS = 20_000L
    }
}
