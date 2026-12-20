package com.music.vibe.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.music.vibe.data.Http
import com.music.vibe.data.TrackLog
import com.music.vibe.data.innertube.StreamResolver
import com.music.vibe.playback.ChunkedDataSource
import com.music.vibe.playback.PlaybackPosition
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

private const val VIDEO_TAG = "MusicVideoPlayer"

/** Chunk size for ranged progressive googlevideo reads. */
private const val VIDEO_CHUNK_BYTES = 2L * 1024L * 1024L

/** Drift inside this deadband runs at exact 1.0x speed with zero correction. */
private const val SYNC_DEADBAND_MS = 180L

/** Moderate drift is absorbed smoothly via gentle playback-rate nudging (no decoder flush). */
private const val SOFT_SYNC_MAX_MS = 2_500L

/** Hard seek threshold for explicit user jumps (avoids re-seeking on minor jitter). */
private const val EXPLICIT_SEEK_TOLERANCE_MS = 200L

/** Minimum interval between automatic hard seeks so the decoder never enters a seek loop. */
private const val HARD_SEEK_COOLDOWN_MS = 3_000L

/** Cadence for checking audio-to-video alignment. */
private const val SYNC_POLL_MS = 600L

/** Grace window before releasing the shared ExoPlayer so inline <-> fullscreen / rotation swaps are seamless. */
private const val PLAYER_RELEASE_GRACE_MS = 650L

private const val MIN_NUDGE_SPEED = 0.96f
private const val MAX_NUDGE_SPEED = 1.04f

/**
 * Shared, reference-counted ExoPlayer holder for synchronized Music Video playback.
 *
 * Keeping one warm [ExoPlayer] across inline <-> fullscreen transitions, orientation changes,
 * lyrics/queue collapses, and track skips avoids:
 * 1. Tearing down and recreating hardware MediaCodec decoders on fullscreen toggle/rotation.
 * 2. Re-buffering the same video stream from the network during UI transitions.
 * 3. Leaving an AndroidView's TextureView bound to a released player when skipping tracks.
 */
@UnstableApi
private object SharedMusicVideoEngine {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var activeMounts: Int = 0
    private var pendingRelease: Runnable? = null

    @Volatile
    var currentHeaders: Map<String, String> = emptyMap()

    var loadedVideoId: String? = null
    var loadedUrl: String? = null
    var knownAspect: Float = 16f / 9f

    fun acquire(context: Context): ExoPlayer {
        cancelPendingRelease()
        activeMounts++
        return player ?: buildPlayer(context.applicationContext).also { player = it }
    }

    fun releaseMount() {
        activeMounts = (activeMounts - 1).coerceAtLeast(0)
        if (activeMounts == 0) {
            player?.playWhenReady = false
            scheduleRelease()
        }
    }

    private fun cancelPendingRelease() {
        pendingRelease?.let { mainHandler.removeCallbacks(it) }
        pendingRelease = null
    }

    private fun scheduleRelease() {
        cancelPendingRelease()
        val task = Runnable {
            if (activeMounts == 0) {
                player?.let { p ->
                    runCatching { p.stop() }
                    runCatching { p.clearMediaItems() }
                    runCatching { p.release() }
                }
                player = null
                loadedVideoId = null
                loadedUrl = null
                knownAspect = 16f / 9f
                currentHeaders = emptyMap()
            }
            pendingRelease = null
        }
        pendingRelease = task
        mainHandler.postDelayed(task, PLAYER_RELEASE_GRACE_MS)
    }

    private fun buildPlayer(appContext: Context): ExoPlayer {
        val httpFactory = OkHttpDataSource.Factory(Http.client)
        val headerFactory = ResolvingDataSource.Factory(httpFactory) { dataSpec ->
            val headers = currentHeaders.ifEmpty {
                StreamResolver.mediaHeadersFor(dataSpec.uri.toString())
            }
            if (headers.isEmpty()) {
                dataSpec
            } else {
                dataSpec.buildUpon().setHttpRequestHeaders(headers).build()
            }
        }
        val chunkedFactory = ChunkedDataSource.Factory(headerFactory, VIDEO_CHUNK_BYTES)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 30_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000,
            )
            .build()
        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)
        return ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(chunkedFactory))
            .setLoadControl(loadControl)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_OFF
                // EXACT ensures seeks land right on the master audio timestamp rather than snapping
                // 2-5 seconds away to a coarse YouTube keyframe (which caused repeated seek loops).
                setSeekParameters(SeekParameters.EXACT)
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .setMaxVideoSize(1280, 720)
                    .setMaxVideoBitrate(3_500_000)
                    .setForceHighestSupportedBitrate(false)
                    .build()
            }
    }
}

/**
 * Dedicated muted ExoPlayer surface that decodes and renders the actual YouTube Music Video
 * synchronized to the master audio transport ([PlaybackPosition]).
 *
 * Audio track decoding is completely disabled so Vibe Music's primary audio pipeline
 * (EQ, USB DAC bit-perfect routing, Spatial Audio, MediaSession, background audio)
 * remains undisturbed.
 *
 * Sync uses three tiers so playback stays silky smooth:
 * - `< 180ms`: exact `1.0x` playback speed.
 * - `180ms..2500ms`: quantized gentle speed nudge (`0.96x..1.04x`) after consecutive confirmation.
 * - `> 2500ms` (or explicit user seek): cooldown-gated `EXACT` seek.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun AndroidMusicVideoPlayer(
    spec: MusicVideoSpec,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val directVideoUrl = spec.song.podcastVideoUrl?.takeIf(::isDirectHttpUrl)
        ?: spec.song.videoId.takeIf { isDirectHttpUrl(it) && isDirectVideoUrl(it) }
    val videoId = directVideoUrl ?: spec.song.videoId

    // Acquire a single shared ExoPlayer across inline <-> fullscreen / rotation / track skips.
    val player = remember { SharedMusicVideoEngine.acquire(context) }

    val initiallyLoaded = SharedMusicVideoEngine.loadedVideoId == videoId &&
        SharedMusicVideoEngine.loadedUrl != null &&
        player.playbackState == Player.STATE_READY

    var resolvedStream by remember(videoId) {
        mutableStateOf(
            if (directVideoUrl != null) {
                directVideoStreamOf(directVideoUrl)
            } else {
                StreamResolver.cachedVideo(videoId)
            },
        )
    }
    var loading by remember(videoId) {
        mutableStateOf(resolvedStream == null && !initiallyLoaded)
    }
    var failed by remember(videoId) { mutableStateOf(false) }
    var rendered by remember(videoId) { mutableStateOf(initiallyLoaded) }
    var videoAspect by remember(videoId) {
        mutableFloatStateOf(
            if (SharedMusicVideoEngine.loadedVideoId == videoId) SharedMusicVideoEngine.knownAspect else 16f / 9f,
        )
    }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var surfaceGeneration by remember { mutableIntStateOf(0) }
    var autoRetryCount by remember(videoId) { mutableIntStateOf(0) }
    var internalReloadTick by remember(videoId) { mutableIntStateOf(0) }

    // Non-observable counters so per-frame TextureView callbacks never invalidate Compose.
    val frameCounter = remember { AtomicInteger(0) }
    val lastHardSeekAtMs = remember { AtomicLong(0L) }
    val lastHandledSeeks = remember(videoId) { AtomicInteger(spec.position.seeks) }
    val lastTransformState = remember { TransformState() }

    val currentSpec by rememberUpdatedState(spec)
    val currentVideoId by rememberUpdatedState(videoId)
    val currentVideoAspect by rememberUpdatedState(videoAspect)

    // Keep headers synced before any new MediaItem prepares.
    resolvedStream?.headers?.let { headers ->
        if (headers.isNotEmpty()) {
            SharedMusicVideoEngine.currentHeaders = headers
        }
    }

    LaunchedEffect(videoId, directVideoUrl, spec.retryToken, internalReloadTick) {
        val forceRefresh = spec.retryToken > 0 || internalReloadTick > 0
        if (directVideoUrl != null) {
            if (forceRefresh && SharedMusicVideoEngine.loadedVideoId == videoId) {
                SharedMusicVideoEngine.loadedUrl = null
            }
            resolvedStream = directVideoStreamOf(directVideoUrl)
            loading = !initiallyLoaded && !rendered
            failed = false
            return@LaunchedEffect
        }
        if (forceRefresh) {
            StreamResolver.invalidateVideo(videoId)
            resolvedStream = null
            if (SharedMusicVideoEngine.loadedVideoId == videoId) {
                SharedMusicVideoEngine.loadedUrl = null
            }
        }
        val cached = StreamResolver.cachedVideo(videoId)
        if (cached != null) {
            resolvedStream = cached
            loading = player.playbackState == Player.STATE_BUFFERING && !rendered
            failed = false
            return@LaunchedEffect
        }
        loading = true
        failed = false
        rendered = false
        val found = StreamResolver.resolveVideo(videoId)
        resolvedStream = found
        if (found == null) {
            loading = false
            failed = true
        }
    }

    LaunchedEffect(loading) { currentSpec.onLoadingChanged(loading) }
    LaunchedEffect(failed) { currentSpec.onErrorChanged(failed) }
    LaunchedEffect(rendered) { currentSpec.onRenderedChanged(rendered) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = videoSize.width * videoSize.pixelWidthHeightRatio
                if (w.isFinite() && w > 0f && videoSize.height > 0) {
                    val aspect = w / videoSize.height
                    SharedMusicVideoEngine.knownAspect = aspect
                    videoAspect = aspect
                    textureView?.applyFitTransformIfNeeded(aspect, lastTransformState)
                }
            }

            override fun onRenderedFirstFrame() {
                rendered = true
                loading = false
                failed = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        loading = false
                        val target = expectedAudioPositionMs(currentSpec.position, currentSpec.isPlaying)
                        val maxPos = if (player.duration > 0) player.duration else Long.MAX_VALUE
                        val clamped = target.coerceIn(0L, maxPos)
                        val now = SystemClock.elapsedRealtime()
                        if (abs(player.currentPosition - clamped) > 450L &&
                            now - lastHardSeekAtMs.get() >= HARD_SEEK_COOLDOWN_MS
                        ) {
                            lastHardSeekAtMs.set(now)
                            if (player.playbackParameters.speed != 1f) {
                                player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                            }
                            player.seekTo(clamped)
                        }
                    }
                    Player.STATE_BUFFERING -> {
                        if (!rendered) loading = true
                        if (player.playbackParameters.speed != 1f) {
                            player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                        }
                    }
                    else -> {
                        if (player.playbackParameters.speed != 1f) {
                            player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                TrackLog.w(
                    VIDEO_TAG,
                    "video playback error for $currentVideoId: ${error.errorCodeName}: ${error.message}",
                )
                SharedMusicVideoEngine.loadedUrl = null
                if (autoRetryCount < 1) {
                    autoRetryCount++
                    loading = true
                    failed = false
                    internalReloadTick++
                } else {
                    rendered = false
                    loading = false
                    failed = true
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            SharedMusicVideoEngine.releaseMount()
        }
    }

    LaunchedEffect(videoId, resolvedStream) {
        val stream = resolvedStream ?: return@LaunchedEffect
        val alreadyPrepared = SharedMusicVideoEngine.loadedVideoId == videoId &&
            SharedMusicVideoEngine.loadedUrl == stream.url &&
            player.playbackState != Player.STATE_IDLE &&
            player.playerError == null

        if (alreadyPrepared) {
            // Seamless handoff (e.g., inline <-> fullscreen or rotation): keep current buffer & decoder!
            loading = player.playbackState == Player.STATE_BUFFERING && !rendered
            failed = false
            return@LaunchedEffect
        }

        rendered = false
        failed = false
        loading = true
        SharedMusicVideoEngine.currentHeaders = stream.headers
        SharedMusicVideoEngine.loadedVideoId = videoId
        SharedMusicVideoEngine.loadedUrl = stream.url
        val item = MediaItem.Builder()
            .setUri(stream.url)
            .apply {
                if (stream.mimeType.isNotBlank()) setMimeType(stream.mimeType)
            }
            .build()
        player.setPlaybackParameters(PlaybackParameters.DEFAULT)
        val initialTarget = expectedAudioPositionMs(currentSpec.position, currentSpec.isPlaying)
        if (initialTarget > 0L) {
            lastHardSeekAtMs.set(SystemClock.elapsedRealtime())
            player.setMediaItem(item, initialTarget)
        } else {
            player.setMediaItem(item)
        }
        player.prepare()
    }

    val foreground = rememberVideoForeground()
    val shouldPlay = foreground && spec.isPlaying && !spec.pausedForTransition && resolvedStream != null && !failed
    LaunchedEffect(shouldPlay) {
        if (!shouldPlay && player.playbackParameters.speed != 1f) {
            player.setPlaybackParameters(PlaybackParameters.DEFAULT)
        }
        player.playWhenReady = shouldPlay
    }

    // Snap immediately ONLY when the audio transport actually jumps (explicit seek / restart / skip).
    val seeks = spec.position.seeks
    LaunchedEffect(seeks, resolvedStream) {
        if (resolvedStream == null) return@LaunchedEffect
        if (seeks == lastHandledSeeks.get()) return@LaunchedEffect
        lastHandledSeeks.set(seeks)
        if (player.playbackState == Player.STATE_IDLE) return@LaunchedEffect
        val target = expectedAudioPositionMs(currentSpec.position, currentSpec.isPlaying)
        val maxPos = if (player.duration > 0) player.duration else Long.MAX_VALUE
        val clamped = target.coerceIn(0L, maxPos)
        if (abs(player.currentPosition - clamped) > EXPLICIT_SEEK_TOLERANCE_MS) {
            lastHardSeekAtMs.set(SystemClock.elapsedRealtime())
            if (player.playbackParameters.speed != 1f) {
                player.setPlaybackParameters(PlaybackParameters.DEFAULT)
            }
            player.seekTo(clamped)
        }
    }

    // Smooth three-zone A/V sync loop with confirmation strikes and quantized speed nudges.
    LaunchedEffect(shouldPlay, resolvedStream, videoId) {
        if (!shouldPlay || resolvedStream == null) return@LaunchedEffect
        var appliedSpeed = 1f
        var outOfBandStrikes = 0
        try {
            while (true) {
                delay(SYNC_POLL_MS)
                if (player.playbackState != Player.STATE_READY || !player.playWhenReady) {
                    outOfBandStrikes = 0
                    if (appliedSpeed != 1f) {
                        appliedSpeed = 1f
                        player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                    }
                    continue
                }
                val target = expectedAudioPositionMs(currentSpec.position, currentSpec.isPlaying)
                val maxPos = if (player.duration > 0) player.duration else Long.MAX_VALUE
                val clamped = target.coerceIn(0L, maxPos)
                val signedDrift = clamped - player.currentPosition
                val absDrift = abs(signedDrift)

                when {
                    absDrift <= SYNC_DEADBAND_MS -> {
                        outOfBandStrikes = 0
                        if (appliedSpeed != 1f) {
                            appliedSpeed = 1f
                            player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                        }
                    }
                    absDrift <= SOFT_SYNC_MAX_MS -> {
                        outOfBandStrikes++
                        if (outOfBandStrikes >= 2) {
                            // Quantize to 0.02x steps so MediaCodec isn't churned every poll.
                            val raw = (1f + (signedDrift / 4_000f))
                                .coerceIn(MIN_NUDGE_SPEED, MAX_NUDGE_SPEED)
                            val desiredSpeed = (raw * 50f).roundToInt() / 50f
                            if (abs(desiredSpeed - appliedSpeed) >= 0.015f) {
                                appliedSpeed = desiredSpeed
                                player.setPlaybackParameters(PlaybackParameters(desiredSpeed))
                            }
                        }
                    }
                    else -> {
                        outOfBandStrikes++
                        val now = SystemClock.elapsedRealtime()
                        if (outOfBandStrikes >= 2 &&
                            now - lastHardSeekAtMs.get() >= HARD_SEEK_COOLDOWN_MS
                        ) {
                            outOfBandStrikes = 0
                            lastHardSeekAtMs.set(now)
                            if (appliedSpeed != 1f) {
                                appliedSpeed = 1f
                                player.setPlaybackParameters(PlaybackParameters.DEFAULT)
                            }
                            player.seekTo(clamped)
                        }
                    }
                }
            }
        } finally {
            if (appliedSpeed != 1f) {
                runCatching { player.setPlaybackParameters(PlaybackParameters.DEFAULT) }
            }
        }
    }

    // Repaint recovery only when paused and a fresh TextureView surface is recreated.
    LaunchedEffect(surfaceGeneration) {
        if (surfaceGeneration == 0) return@LaunchedEffect
        val before = frameCounter.get()
        if (player.playbackState == Player.STATE_READY && !player.playWhenReady) {
            player.seekTo(player.currentPosition)
        }
        val deadline = SystemClock.elapsedRealtime() + 500L
        while (frameCounter.get() == before && SystemClock.elapsedRealtime() < deadline) {
            delay(30L)
        }
        if (frameCounter.get() > before) rendered = true
    }

    LaunchedEffect(viewSize, videoAspect) {
        if (viewSize.width > 0 && viewSize.height > 0) {
            textureView?.applyFitTransformIfNeeded(videoAspect, lastTransformState)
        }
    }

    val revealAlpha by animateFloatAsState(
        targetValue = if (rendered) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "musicVideoReveal",
    )

    Box(
        modifier = modifier.onSizeChanged { viewSize = it },
        contentAlignment = Alignment.Center,
    ) {
        // Use a clean TextureView (no redundant LAYER_TYPE_HARDWARE FBO copy) for both inline
        // and fullscreen modes:
        // - Respects Compose z-ordering, clipping, alpha, and HUD overlays without punching holes.
        // - Uses exact Matrix fit-inside scaling so 16:9 / 21:9 / 4:3 videos never stretch or
        //   overflow on tall 20:9 landscape screens.
        // - Swaps output surfaces smoothly on the shared ExoPlayer without codec buffer-type resets.
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    keepScreenOn = shouldPlay
                    player.setVideoTextureView(this)
                    val exoListener = surfaceTextureListener
                    var hadSurface = false
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) {
                            exoListener?.onSurfaceTextureAvailable(surface, width, height)
                            lastTransformState.invalidate()
                            applyFitTransformIfNeeded(currentVideoAspect, lastTransformState)
                            if (hadSurface) {
                                surfaceGeneration++
                            }
                            hadSurface = true
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) {
                            exoListener?.onSurfaceTextureSizeChanged(surface, width, height)
                            lastTransformState.invalidate()
                            applyFitTransformIfNeeded(currentVideoAspect, lastTransformState)
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            return exoListener?.onSurfaceTextureDestroyed(surface) ?: true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                            exoListener?.onSurfaceTextureUpdated(surface)
                            frameCounter.incrementAndGet()
                            if (!rendered && player.playbackState == Player.STATE_READY) {
                                rendered = true
                                loading = false
                            }
                        }
                    }
                    textureView = this
                }
            },
            update = { view ->
                view.keepScreenOn = shouldPlay
                view.applyFitTransformIfNeeded(videoAspect, lastTransformState)
            },
            onRelease = { view ->
                player.clearVideoTextureView(view)
                if (textureView === view) textureView = null
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = revealAlpha },
        )
    }
}

/**
 * Manages immersive system bars and optional landscape orientation while the fullscreen
 * music video overlay is open, restoring defaults cleanly ONLY when fullscreen is dismissed
 * (never flickering bars or resetting orientation when toggling landscape).
 */
@Composable
internal fun AndroidMusicVideoFullscreenEffect(
    active: Boolean,
    landscape: Boolean,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val savedOrientation = remember(activity) { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }

    DisposableEffect(activity, active) {
        if (activity == null || !active) {
            return@DisposableEffect onDispose {}
        }
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previousBehavior = controller.systemBarsBehavior
        savedOrientation.intValue = activity.requestedOrientation

        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = previousBehavior
            activity.requestedOrientation = savedOrientation.intValue
        }
    }

    LaunchedEffect(activity, active, landscape) {
        if (activity == null || !active) return@LaunchedEffect
        activity.requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            savedOrientation.intValue
        }
    }
}

private class TransformState {
    var width: Int = -1
    var height: Int = -1
    var aspect: Float = -1f
    val matrix = Matrix()

    fun invalidate() {
        width = -1
        height = -1
        aspect = -1f
    }
}

private fun expectedAudioPositionMs(position: PlaybackPosition, isPlaying: Boolean): Long {
    val base = position.positionMs.coerceAtLeast(0L)
    if (!isPlaying || !position.advancing || position.sampledAtNanos == 0L) return base
    val elapsedMs = ((System.nanoTime() - position.sampledAtNanos) / 1_000_000L).coerceIn(0L, 1_500L)
    return base + elapsedMs
}

private fun TextureView.applyFitTransformIfNeeded(videoAspect: Float, state: TransformState) {
    val w = width
    val h = height
    if (w <= 0 || h <= 0 || !videoAspect.isFinite() || videoAspect <= 0f) return
    if (state.width == w && state.height == h && abs(state.aspect - videoAspect) < 0.001f) return
    state.width = w
    state.height = h
    state.aspect = videoAspect

    val viewAspect = w.toFloat() / h.toFloat()
    val scaleX: Float
    val scaleY: Float
    if (videoAspect > viewAspect) {
        scaleX = 1f
        scaleY = viewAspect / videoAspect
    } else {
        scaleX = videoAspect / viewAspect
        scaleY = 1f
    }
    state.matrix.reset()
    state.matrix.setScale(scaleX, scaleY, w / 2f, h / 2f)
    setTransform(state.matrix)
}

@Composable
private fun rememberVideoForeground(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return foreground
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun isDirectHttpUrl(value: String): Boolean =
    value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)

private fun isDirectVideoUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase(java.util.Locale.ROOT)
    return path.endsWith(".mp4") || path.endsWith(".m4v") ||
        path.endsWith(".mov") || path.endsWith(".webm") ||
        path.endsWith(".m3u8")
}

private fun directVideoStreamOf(url: String): StreamResolver.VideoStream {
    val path = url.substringBefore('?').substringBefore('#').lowercase(java.util.Locale.ROOT)
    val mimeType = when {
        path.endsWith(".m3u8") -> "application/x-mpegurl"
        path.endsWith(".webm") -> "video/webm"
        path.endsWith(".mov") -> "video/quicktime"
        else -> "video/mp4"
    }
    return StreamResolver.VideoStream(
        url = url,
        mimeType = mimeType,
        width = 0,
        height = 0,
        headers = emptyMap(),
    )
}
