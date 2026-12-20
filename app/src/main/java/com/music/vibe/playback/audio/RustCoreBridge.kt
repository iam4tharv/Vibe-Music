package com.music.vibe.playback.audio

import com.music.vibe.data.lyrics.EnhancedLrc
import com.music.vibe.data.lyrics.LyricAlignment
import com.music.vibe.data.lyrics.LyricLine
import com.music.vibe.data.lyrics.LyricSyllable
import com.music.vibe.data.lyrics.LyricWord
import com.music.vibe.data.lyrics.LyricsNativeHooks
import com.music.vibe.data.sources.MatcherNativeHooks
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.playback.EqMathHooks
import com.music.vibe.playback.smart.AnalysisNativeHooks
import com.music.vibe.playback.smart.EnergySample
import com.music.vibe.playback.smart.TrackFeatures
import com.music.vibe.ui.theme.PaletteNativeHooks
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Safe JNI facade to the extended `vibe_dsp_rs` modules (`eq_math`, `taggers`, `lyrics`,
 * `matcher`, `palette`, `analysis`) declared in `native-rust/vibe-dsp/src/jni_extensions.rs`.
 *
 * Every method checks [RustDspBridge.isCapable] for its feature bitmask and returns `null` when
 * the native `.so` is absent, ABI-mismatched, or declines the input, so callers fall back
 * transparently to pure-Kotlin implementations.
 */
object RustCoreBridge {

    // ── EQ Curve & Loudness Math ─────────────────────────────────────────────

    fun eqPreamp(gainsDb: FloatArray, qs: FloatArray): Float? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_EQ_MATH)) return null
        if (gainsDb.size < 10 || qs.size < 10) return null
        return runCatching { nativeEqPreamp(gainsDb, qs) }.getOrNull()
    }

    fun eqResponseCurve(gainsDb: FloatArray, qs: FloatArray): FloatArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_EQ_MATH)) return null
        if (gainsDb.size < 10 || qs.size < 10) return null
        return runCatching { nativeEqResponseCurve(gainsDb, qs) }.getOrNull()?.takeIf { it.size == 96 }
    }

    fun blendTrim(inGain: Double, outGain: Double): Float? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_EQ_MATH)) return null
        return runCatching { nativeBlendTrim(inGain, outGain) }.getOrNull()
    }

    // ── Binary Media Taggers (FLAC / MP4 / WebM) ─────────────────────────────

    class FlacRewritePayload(val metadata: ByteArray, val audioStart: Int)

    fun tagFlacHeader(
        head: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverMime: String,
    ): FlacRewritePayload? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_TAGGERS)) return null
        val packed = runCatching {
            nativeTagFlacHeader(head, title, artist, album, lyrics, wordLyrics, wordField, cover, coverMime)
        }.getOrNull() ?: return null
        if (packed.size < 4) return null
        val audioStart = ByteBuffer.wrap(packed, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (audioStart < 0 || audioStart > head.size) return null
        return FlacRewritePayload(packed.copyOfRange(4, packed.size), audioStart)
    }

    fun tagMp4(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverIsPng: Boolean,
    ): ByteArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_TAGGERS)) return null
        return runCatching {
            nativeTagMp4(bytes, title, artist, album, lyrics, wordLyrics, wordField, cover, coverIsPng)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun tagWebm(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverMime: String,
    ): ByteArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_TAGGERS)) return null
        return runCatching {
            nativeTagWebm(bytes, title, artist, album, lyrics, wordLyrics, wordField, cover, coverMime)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    // ── Lyrics Parsing & Entity Decoding ─────────────────────────────────────

    fun parseEnhancedLrc(lrc: String): List<LyricLine>? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_LYRICS)) return null
        val packed = runCatching { nativeParseEnhancedLrc(lrc) }.getOrNull() ?: return null
        if (packed.isEmpty()) return emptyList()
        return runCatching { decodeLinesBinary(packed) }.getOrNull()
    }

    fun parseTtml(ttml: String): List<LyricLine>? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_LYRICS)) return null
        val packed = runCatching { nativeParseTtml(ttml) }.getOrNull() ?: return null
        if (packed.isEmpty()) return emptyList()
        return runCatching { decodeLinesBinary(packed) }.getOrNull()
    }

    fun decodeEntities(text: String): String? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_LYRICS)) return null
        if ('&' !in text) return text
        return runCatching { nativeDecodeEntities(text) }.getOrNull()?.takeIf { it.isNotEmpty() || text.isEmpty() }
    }

    // ── Track Matching & Kana Romaji ─────────────────────────────────────────

    /** NFKC normalization kept on Kotlin side with an ASCII fast-path before JNI. */
    fun normalizeNfkc(text: String): String {
        for (i in text.indices) {
            if (text[i].code > 0x7F) {
                return Normalizer.normalize(text, Normalizer.Form.NFKC)
            }
        }
        return text
    }

    fun romajiOf(text: String): String? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_MATCHER)) return null
        return runCatching { nativeRomajiOf(normalizeNfkc(text)) }.getOrNull()
    }

    fun scoreCandidate(
        candTitle: String,
        candArtist: String,
        candDuration: String,
        candAlbum: String?,
        candExplicit: Boolean?,
        tgtTitle: String,
        tgtArtist: String,
        tgtDurationSec: Int?,
        tgtAlbum: String?,
        tgtExplicit: Boolean?,
        tgtIsVideo: Boolean,
    ): Pair<Boolean, Int?> {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_MATCHER)) return false to null
        val raw = runCatching {
            nativeScoreCandidate(
                candTitle = normalizeNfkc(candTitle),
                candArtist = normalizeNfkc(candArtist),
                candDuration = candDuration,
                candAlbum = candAlbum?.let(::normalizeNfkc),
                candExplicit = when (candExplicit) { true -> 1; false -> 0; null -> -1 },
                tgtTitle = normalizeNfkc(tgtTitle),
                tgtArtist = normalizeNfkc(tgtArtist),
                tgtDurationSec = tgtDurationSec ?: -1,
                tgtAlbum = tgtAlbum?.let(::normalizeNfkc),
                tgtExplicit = when (tgtExplicit) { true -> 1; false -> 0; null -> -1 },
                tgtIsVideo = tgtIsVideo,
            )
        }.getOrElse { return false to null }
        return true to (if (raw == Int.MIN_VALUE) null else raw)
    }

    // ── Artwork Palette & Luminance ──────────────────────────────────────────

    fun extractArtworkSeed(pixels: IntArray, width: Int, height: Int): PaletteNativeHooks.RawSeed? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_PALETTE)) return null
        if (width <= 0 || height <= 0 || pixels.size < width.toLong() * height.toLong()) return null
        val packed = runCatching { nativeExtractArtworkSeed(pixels, width, height) }.getOrNull()
        if (packed == null || packed.size != 5) return null
        return PaletteNativeHooks.RawSeed(
            dominantArgb = packed[0] or 0xFF000000.toInt(),
            vibrantArgb = packed[1] or 0xFF000000.toInt(),
            edgeArgb = packed[2] or 0xFF000000.toInt(),
            topBandLuminance = Float.fromBits(packed[3]),
            scrimAlpha = Float.fromBits(packed[4]),
        )
    }

    // ── Automix Analysis Engine ──────────────────────────────────────────────

    fun computeMel(samples: FloatArray, sampleRate: Double): FloatArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_ANALYSIS)) return null
        return runCatching { nativeComputeMel(samples, sampleRate) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun computeVocalStft(left: FloatArray, right: FloatArray, sampleRate: Double): FloatArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_ANALYSIS)) return null
        return runCatching { nativeComputeVocalStft(left, right, sampleRate) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun resampleMono(samples: FloatArray, inRate: Double, outRate: Double): FloatArray? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_ANALYSIS)) return null
        return runCatching { nativeResampleMono(samples, inRate, outRate) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun analyzeStructure(samples: FloatArray, sampleRate: Double, duration: Double): TrackFeatures.Features? {
        if (!RustDspBridge.isCapable(RustDspBridge.CAP_ANALYSIS)) return null
        val packed = runCatching { nativeAnalyzeStructure(samples, sampleRate, duration) }.getOrNull() ?: return null
        if (packed.isEmpty()) return null
        return runCatching { decodeStructureBinary(packed) }.getOrNull()
    }

    // ── Hook Installation ────────────────────────────────────────────────────

    /** Wires all shared KMP native hooks once at application startup. Safe when `.so` is absent. */
    fun installAllHooks() {
        EqMathHooks.preampFor = ::eqPreamp
        EqMathHooks.responseCurve = ::eqResponseCurve
        EqMathHooks.blendTrimFor = ::blendTrim

        LyricsNativeHooks.parseEnhancedLrc = ::parseEnhancedLrc
        LyricsNativeHooks.parseTtml = ::parseTtml
        LyricsNativeHooks.decodeEntities = ::decodeEntities

        MatcherNativeHooks.romajiOf = ::romajiOf
        MatcherNativeHooks.scoreCandidate = { cand, target ->
            val (handled, value) = scoreCandidate(
                candTitle = cand.title,
                candArtist = cand.artist,
                candDuration = cand.durationText.orEmpty(),
                candAlbum = cand.albumName,
                candExplicit = cand.isExplicit,
                tgtTitle = target.title,
                tgtArtist = target.artist,
                tgtDurationSec = target.durationSec,
                tgtAlbum = target.album,
                tgtExplicit = target.isExplicit,
                tgtIsVideo = target.isVideo,
            )
            if (handled) MatcherNativeHooks.ScoreResult.Handled(value) else MatcherNativeHooks.ScoreResult.Fallback
        }

        PaletteNativeHooks.extractSeed = ::extractArtworkSeed

        AnalysisNativeHooks.computeMel = ::computeMel
        AnalysisNativeHooks.computeVocalStft = ::computeVocalStft
        AnalysisNativeHooks.resampleMono = ::resampleMono
        AnalysisNativeHooks.analyzeStructure = ::analyzeStructure
    }

    // ── Compact Little-Endian Binary Decoders ────────────────────────────────

    internal fun decodeLinesBinary(bytes: ByteArray): List<LyricLine> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 4) return emptyList()
        val count = buf.int.coerceAtLeast(0)
        val out = ArrayList<LyricLine>(count)
        repeat(count) {
            out += decodeSingleLine(buf, allowBg = true)
        }
        return out
    }

    private fun decodeSingleLine(buf: ByteBuffer, allowBg: Boolean): LyricLine {
        val timeMs = buf.long
        val hasEnd = buf.get().toInt() != 0
        val sungUntilMs = buf.long.let { if (hasEnd) it else null }
        val alignment = if (buf.get().toInt() == 1) LyricAlignment.End else LyricAlignment.Start
        val text = readUtf8(buf)
        val wordCount = buf.int.coerceAtLeast(0)
        val words = ArrayList<LyricWord>(wordCount)
        repeat(wordCount) {
            val wStart = buf.long
            val wEnd = buf.long
            val wText = readUtf8(buf)
            val sylCount = buf.int.coerceAtLeast(0)
            val syllables = ArrayList<LyricSyllable>(sylCount)
            repeat(sylCount) {
                val sStart = buf.long
                val sEnd = buf.long
                val sChar = buf.int
                val eChar = buf.int
                syllables += LyricSyllable(sStart, sEnd, sChar, eChar)
            }
            words += LyricWord(wStart, wEnd, wText, syllables)
        }
        val hasBg = buf.get().toInt() != 0
        val background = if (allowBg && hasBg) decodeSingleLine(buf, allowBg = false) else null
        return LyricLine(
            timeMs = timeMs,
            text = text,
            words = words,
            sungUntilMs = sungUntilMs,
            background = background,
            alignment = alignment,
        )
    }

    internal fun decodeStructureBinary(bytes: ByteArray): TrackFeatures.Features {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val duration = buf.double
        val bpm = buf.double
        val beatInterval = buf.double
        val firstBeat = buf.double
        val beatConfidence = buf.double
        val keyConfidence = buf.double
        val audibleStart = buf.double
        val introEnd = buf.double
        val outroStart = buf.double
        val contentEnd = buf.double
        val mixIn = buf.double
        val mixOut = buf.double
        val key = readUtf8(buf)
        val energyCurve = readEnergyCurve(buf)
        val lowEnergyCurve = readEnergyCurve(buf)
        return TrackFeatures.Features(
            duration = duration,
            bpm = bpm,
            beatInterval = beatInterval,
            firstBeat = firstBeat,
            beatConfidence = beatConfidence,
            key = key,
            keyConfidence = keyConfidence,
            audibleStartTime = audibleStart,
            pickupTime = audibleStart,
            introEndTime = introEnd,
            outroStartTime = outroStart,
            contentEndTime = contentEnd,
            mixInTime = mixIn,
            mixOutTime = mixOut,
            vocalProbability = 0.0,
            downbeats = emptyList(),
            phraseBoundaries = emptyList(),
            vocalActivityMask = emptyList(),
            energyCurve = energyCurve,
            lowEnergyCurve = lowEnergyCurve,
            mixInCandidates = emptyList(),
            mixOutCandidates = emptyList(),
        )
    }

    private fun readUtf8(buf: ByteBuffer): String {
        val len = buf.int.coerceAtLeast(0)
        if (len == 0) return ""
        val data = ByteArray(len)
        buf.get(data)
        return String(data, Charsets.UTF_8)
    }

    private fun readEnergyCurve(buf: ByteBuffer): List<EnergySample> {
        val count = buf.int.coerceAtLeast(0)
        val out = ArrayList<EnergySample>(count)
        repeat(count) {
            val t = buf.double
            val e = buf.double
            if (t.isFinite() && e.isFinite()) {
                out += EnergySample(t, e)
            }
        }
        return out
    }

    // ── JNI External Declarations (matching jni_extensions.rs) ───────────────

    @JvmStatic private external fun nativeEqPreamp(gainsDb: FloatArray, qs: FloatArray): Float
    @JvmStatic private external fun nativeEqResponseCurve(gainsDb: FloatArray, qs: FloatArray): FloatArray
    @JvmStatic private external fun nativeBlendTrim(inGain: Double, outGain: Double): Float

    @JvmStatic private external fun nativeTagFlacHeader(
        head: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyricsStr: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverMime: String,
    ): ByteArray

    @JvmStatic private external fun nativeTagMp4(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyricsStr: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverIsPng: Boolean,
    ): ByteArray

    @JvmStatic private external fun nativeTagWebm(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyricsStr: String?,
        wordLyrics: String?,
        wordField: String,
        cover: ByteArray?,
        coverMime: String,
    ): ByteArray

    @JvmStatic private external fun nativeParseEnhancedLrc(lrc: String): ByteArray
    @JvmStatic private external fun nativeParseTtml(ttml: String): ByteArray
    @JvmStatic private external fun nativeDecodeEntities(input: String): String

    @JvmStatic private external fun nativeRomajiOf(input: String): String
    @JvmStatic private external fun nativeScoreCandidate(
        candTitle: String,
        candArtist: String,
        candDuration: String,
        candAlbum: String?,
        candExplicit: Int,
        tgtTitle: String,
        tgtArtist: String,
        tgtDurationSec: Int,
        tgtAlbum: String?,
        tgtExplicit: Int,
        tgtIsVideo: Boolean,
    ): Int

    @JvmStatic private external fun nativeExtractArtworkSeed(pixels: IntArray, width: Int, height: Int): IntArray

    @JvmStatic private external fun nativeComputeMel(samples: FloatArray, sampleRate: Double): FloatArray
    @JvmStatic private external fun nativeComputeVocalStft(left: FloatArray, right: FloatArray, sampleRate: Double): FloatArray
    @JvmStatic private external fun nativeResampleMono(samples: FloatArray, inRate: Double, outRate: Double): FloatArray
    @JvmStatic private external fun nativeAnalyzeStructure(samples: FloatArray, sampleRate: Double, duration: Double): ByteArray
}
