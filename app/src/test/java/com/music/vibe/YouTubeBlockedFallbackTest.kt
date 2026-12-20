package com.music.vibe

import com.music.vibe.data.innertube.StreamResolver
import com.music.vibe.data.innertube.potoken.PoTokenGenerator
import com.music.vibe.data.innertube.potoken.PoTokenMinter
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.sources.SourceResolver
import com.music.vibe.data.sources.TrackMatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeBlockedFallbackTest {

    private class FakeMinter(
        override var isExpired: Boolean = false,
        override var isDead: Boolean = false,
    ) : PoTokenMinter {
        var closed: Boolean = false
        override suspend fun generatePoToken(identifier: String): String = "pot_$identifier"
        override fun close() {
            closed = true
        }
    }

    @Test
    fun poTokenGeneratorReportsReadyAfterMintAndClearsOnCloseOrDeath() = runBlocking {
        val fakeMinter = FakeMinter()
        var readyCallbacks = 0
        val generator = PoTokenGenerator(
            createMinter = { fakeMinter },
            available = { true },
            onMinterReady = { readyCallbacks++ },
        )

        assertFalse(generator.isReady)

        val token = generator.getWebClientPoToken(videoId = "abc123", sessionId = "visitor_1")
        assertNotNull(token)
        assertEquals("pot_visitor_1", token?.playerRequestPoToken)
        assertEquals("pot_abc123", token?.streamingDataPoToken)

        // Completion handler marks activeSession asynchronously on IO; wait briefly.
        val deadline = System.currentTimeMillis() + 2_000L
        while (!generator.isReady && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertTrue(generator.isReady)
        assertTrue(readyCallbacks >= 1)

        fakeMinter.isDead = true
        assertFalse(generator.isReady)

        fakeMinter.isDead = false
        assertTrue(generator.isReady)

        generator.close()
        assertFalse(generator.isReady)
        assertTrue(fakeMinter.closed)
    }

    @Test
    fun fallbackForBlockedYouTubeSkipsBlankAndVideoTargets() = runBlocking {
        assertNull(
            SourceResolver.fallbackForBlockedYouTube(
                TrackMatcher.Target(title = "", artist = "Artist", isVideo = false),
            ),
        )
        assertNull(
            SourceResolver.fallbackForBlockedYouTube(
                TrackMatcher.Target(title = "Song", artist = "Artist", isVideo = true),
            ),
        )
    }

    @Test
    fun sourceRegistryAwaitInitializedDoesNotHangWhenNotExpected() = runBlocking {
        SourceRegistry.awaitInitialized(timeoutMs = 200L)
        assertNull(StreamResolver.failureMessageFor("unknown_video_id_for_test"))
    }
}
