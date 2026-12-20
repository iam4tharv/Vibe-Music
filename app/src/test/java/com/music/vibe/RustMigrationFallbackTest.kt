package com.music.vibe

import com.music.vibe.data.lyrics.EnhancedLrc
import com.music.vibe.data.lyrics.LyricAlignment
import com.music.vibe.data.lyrics.TtmlLyrics
import com.music.vibe.data.model.Song
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.download.FlacTagger
import com.music.vibe.download.Mp4Tagger
import com.music.vibe.download.WebmTagger
import com.music.vibe.playback.EqLayout
import com.music.vibe.playback.FilterKind
import com.music.vibe.playback.audio.RustCoreBridge
import com.music.vibe.playback.audio.RustDspBridge
import com.music.vibe.playback.blendTrimFor
import com.music.vibe.playback.eqResponseCurve
import com.music.vibe.playback.manualCurve
import com.music.vibe.playback.smart.AnalysisFallback
import com.music.vibe.playback.smart.MelSpectrogram
import com.music.vibe.playback.smart.TrackFeatures
import com.music.vibe.playback.smart.VocalSpectrogram
import com.music.vibe.playback.toneCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Verifies dual-path contracts and pure-Kotlin fallbacks for all 5 migrated Rust domains:
 * 1. Equalizer dual-shelf curve math, preamp, and loudness blend trim
 * 2. Enhanced A2 LRC, TTML duet/bg parsing, and single-pass astral entity decoding
 * 3. TrackMatcher kana-to-romaji transliteration and version/album scoring
 * 4. FLAC/MP4/WebM binary taggers (round-trip & exact reference-identity no-op)
 * 5. Automix AnalysisFallback (mel, bin-major stereo STFT, beat peak-picker, structure)
 * 6. RustDspBridge/RustCoreBridge unloaded ABI safety & LE binary wire decoders
 */
class RustMigrationFallbackTest {

    // ── 1. Equalizer Dual-Shelf Curve & Blend Trim ───────────────────────────

    @Test
    fun eqLayout_hasDualShelvesOnManualAndToneSlots() {
        assertEquals(FilterKind.LOW_SHELF, EqLayout.slots[0].kind)
        assertEquals(FilterKind.HIGH_SHELF, EqLayout.slots[6].kind)
        assertEquals(FilterKind.LOW_SHELF, EqLayout.slots[EqLayout.TONE_LOW].kind)
        assertEquals(FilterKind.BELL, EqLayout.slots[EqLayout.TONE_MID].kind)
        assertEquals(FilterKind.HIGH_SHELF, EqLayout.slots[EqLayout.TONE_HIGH].kind)
    }

    @Test
    fun eqCurve_responseAndPreampAndBlendTrim() {
        val single = manualCurve(listOf(0f, 0f, 0f, 6f, 0f, 0f, 0f))
        val pair = manualCurve(listOf(0f, 0f, 6f, 6f, 0f, 0f, 0f))
        assertTrue(single.preampDb <= -5.9f)
        assertTrue(pair.preampDb < single.preampDb - 1.0f)

        val response = eqResponseCurve(single.gainsDb, single.qs)
        assertEquals(96, response.size)
        assertTrue(response.all { it.isFinite() })

        val broad = toneCurve(5, -3, focused = false)
        val focused = toneCurve(5, -3, focused = true)
        assertTrue(focused.qs[EqLayout.TONE_MID] > broad.qs[EqLayout.TONE_MID])

        assertEquals((1.0 / sqrt(2.0)).toFloat(), blendTrimFor(1.0, 1.0), 1e-5f)
        assertEquals(0.5f, blendTrimFor(10.0, 10.0), 1e-6f)
        assertEquals(1.0f, blendTrimFor(0.2, 0.2), 1e-6f)
    }

    // ── 2. Lyrics Parsing & Single-Pass Astral Entity Decoder ────────────────

    @Test
    fun enhancedLrc_decodesEntitiesWithoutDoubleDecodeAndPreservesAstral() {
        val decoded = EnhancedLrc.decodeEntities("I&#x27;m &amp;#x27;here&apos; &#x1F3B5;")
        assertEquals("I'm &#x27;here' \uD83C\uDFB5", decoded)

        val lrc = "[00:05.00]<00:05.00>I <00:05.20>been <00:05.50>try&#x27;na\n[00:12.00]<00:12.00>call"
        val lines = EnhancedLrc.parse(lrc)
        assertTrue(lines.first().isGap) // intro gap >= 4000ms
        assertEquals("I been try'na", lines[1].text)
        assertEquals(3, lines[1].words.size)
    }

    @Test
    fun ttml_parsesDuetBackgroundAndSkipsTranslation() {
        val xml = """
            <tt><head><metadata>
              <ttm:agent xml:id="v1" type="person"/>
              <ttm:agent xml:id="v2" type="person"/>
            </metadata></head><body><div>
              <p begin="1.0s" ttm:agent="v1">
                <span begin="1.0s" end="1.4s">e</span><span begin="1.4s" end="2.0s">nough</span>
                <span ttm:role="x-translation">ignored</span>
                <span ttm:role="x-bg"><span begin="1.5s" end="2.5s">ooh</span></span>
              </p>
              <p begin="3.0s" ttm:agent="v2"><span begin="3.0s" end="4.0s">hey</span></p>
            </div></body></tt>
        """.trimIndent()
        val lines = TtmlLyrics.parse(xml)
        assertEquals(2, lines.size)
        assertEquals("enough", lines[0].text)
        assertEquals(2, lines[0].words[0].syllables.size)
        assertEquals("ooh", lines[0].background?.text)
        assertEquals(LyricAlignment.Start, lines[0].alignment)
        assertEquals(LyricAlignment.End, lines[1].alignment)
    }

    // ── 3. TrackMatcher Kana Romaji & Scoring ────────────────────────────────

    @Test
    fun trackMatcher_handlesKanaVersionSymmetryAndInstrumentalAlbum() {
        assertEquals("koikogare", TrackMatcher.romajiOf("コイコガレ"))
        assertEquals("renai", TrackMatcher.romajiOf("レンアイ"))

        val target = TrackMatcher.Target(title = "Midnight", artist = "Artist A", durationSec = 200)
        val exact = Song("1", "Midnight", "Artist A", null, durationText = "3:20")
        val remix = Song("2", "Midnight (Remix)", "Artist A", null, durationText = "3:20")
        val instAlbum = Song("3", "Midnight", "Artist A", null, durationText = "3:20", albumName = "Midnight (Instrumental Edition)")

        assertNotNull(TrackMatcher.score(exact, target))
        assertNull(TrackMatcher.score(remix, target))
        assertNull(TrackMatcher.score(instAlbum, target))
    }

    // ── 4. Binary Media Taggers (Reference Identity on Invalid Input) ────────

    @Test
    fun taggers_returnExactInputReferenceWhenInvalid() {
        val junk = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        assertNull(FlacTagger.header(junk, "T", "A", null, null, null, "image/jpeg"))
        assertSame(junk, FlacTagger.tag(junk, "T", "A", null, null, null, "image/jpeg"))
        assertSame(junk, Mp4Tagger.tag(junk, "T", "A", null, null, null, coverIsPng = false))
        assertSame(junk, WebmTagger.tag(junk, "T", "A", null, null, null, "image/jpeg"))
    }

    @Test
    fun flacTagger_roundTripsMinimalStreaminfo() {
        val flac = ByteArray(4 + 4 + 34 + 4)
        "fLaC".toByteArray(Charsets.US_ASCII).copyInto(flac, 0)
        flac[4] = 0x80.toByte() // last block, STREAMINFO (0)
        flac[7] = 34
        val rewrite = FlacTagger.header(flac, "Hello", "World", "Album", null, null, "image/jpeg")
        assertNotNull(rewrite)
        assertEquals(42, rewrite!!.audioStart)
        assertEquals("fLaC", String(rewrite.metadata, 0, 4, Charsets.US_ASCII))
    }

    // ── 5. Automix Analysis Fallback ─────────────────────────────────────────

    @Test
    fun analysisFallback_producesExpectedShapesAndTempo() {
        val melSamples = FloatArray(AnalysisFallback.MEL_SAMPLE_RATE.toInt()) { i ->
            sin(2.0 * PI * 440.0 * i / AnalysisFallback.MEL_SAMPLE_RATE).toFloat()
        }
        val mel = MelSpectrogram.compute(melSamples, AnalysisFallback.MEL_SAMPLE_RATE)
        assertNotNull(mel)
        assertEquals(AnalysisFallback.MEL_BANDS, mel!!.mels)
        assertTrue(mel.values.all { it.isFinite() && it >= 0f })

        val stereoLen = 8192
        val left = FloatArray(stereoLen) { 0.2f }
        val right = FloatArray(stereoLen) { -0.2f }
        val stft = VocalSpectrogram.compute(left, right, AnalysisFallback.VOCAL_SAMPLE_RATE)
        assertNotNull(stft)
        assertEquals(AnalysisFallback.VOCAL_BINS, stft!!.bins)
        assertTrue(stft.values.all { it.isFinite() })

        val logits = FloatArray(500) { -1f }
        for (i in 25 until 475 step 25) logits[i] = 3f // 120 BPM at 50 fps
        val peaks = AnalysisFallback.pickBeatPeaks(logits)
        val bpm = AnalysisFallback.tempoFromBeats(DoubleArray(peaks.size) { peaks[it] / 50.0 })
        assertTrue("Expected ~120 BPM, got $bpm", abs(bpm - 120.0) < 1.0)

        val structLen = (AnalysisFallback.ANALYSIS_SAMPLE_RATE * 4.0).toInt()
        val structSig = FloatArray(structLen) { i ->
            (sin(2.0 * PI * 440.0 * i / AnalysisFallback.ANALYSIS_SAMPLE_RATE) * 0.5).toFloat()
        }
        val features = TrackFeatures.analyze(structSig, 4.0)
        assertNotNull(features)
        assertTrue(features!!.energyCurve.isNotEmpty())
        assertTrue(features.key.isNotEmpty())
    }

    // ── 6. ABI Safety & Binary Wire Decoders ─────────────────────────────────

    @Test
    fun bridge_failsClosedWhenNativeAbsentAndDecodesBinaryWireFormats() {
        assertFalse(RustDspBridge.isCapable(RustDspBridge.CAP_ANALYSIS))
        assertNull(RustCoreBridge.eqPreamp(FloatArray(10), FloatArray(10)))
        assertEquals("plain", RustCoreBridge.normalizeNfkc("plain"))
        assertEquals("A", RustCoreBridge.normalizeNfkc("\uFF21")) // full-width A -> ASCII A

        // Test encode_lines_binary wire format decoder
        val lyricBytes = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1) // 1 line
            putLong(1500L) // time_ms
            put(1.toByte()) // has_end
            putLong(3200L) // sung_until_ms
            put(1.toByte()) // alignment = End
            val txt = "hello".toByteArray(Charsets.UTF_8)
            putInt(txt.size); put(txt)
            putInt(0) // word_count
            put(0.toByte()) // has_bg
        }.let { it.array().copyOf(it.position()) }
        val decodedLines = RustCoreBridge.decodeLinesBinary(lyricBytes)
        assertEquals(1, decodedLines.size)
        assertEquals(1500L, decodedLines[0].timeMs)
        assertEquals(3200L, decodedLines[0].sungUntilMs)
        assertEquals(LyricAlignment.End, decodedLines[0].alignment)
        assertEquals("hello", decodedLines[0].text)

        // Test nativeAnalyzeStructure wire format decoder
        val structBytes = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
            putDouble(180.0); putDouble(124.0); putDouble(0.4839); putDouble(0.5)
            putDouble(0.8); putDouble(0.6); putDouble(0.2); putDouble(12.0)
            putDouble(160.0); putDouble(178.0); putDouble(4.0); putDouble(170.0)
            val key = "A minor".toByteArray(Charsets.UTF_8)
            putInt(key.size); put(key)
            putInt(1); putDouble(0.0); putDouble(0.5) // energy curve
            putInt(1); putDouble(0.0); putDouble(0.25) // low energy curve
        }.let { it.array().copyOf(it.position()) }
        val decodedStruct = RustCoreBridge.decodeStructureBinary(structBytes)
        assertEquals(124.0, decodedStruct.bpm, 1e-6)
        assertEquals("A minor", decodedStruct.key)
        assertEquals(1, decodedStruct.energyCurve.size)
        assertEquals(0.25, decodedStruct.lowEnergyCurve[0].energy, 1e-6)
    }
}
