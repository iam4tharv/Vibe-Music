package com.music.vibe.data.lyrics

/**
 * Enhanced ("A2") LRC — a normal LRC line with a stamp in front of each word:
 *
 * ```
 * [00:27.39]<00:27.39>I <00:27.54>been <00:27.74>tryna <00:28.07>call
 * ```
 *
 * This is what Musixmatch's rich sync becomes, and it is what SimpMusic
 * serves. Only starts are written down, so each word runs until the next one
 * begins, and the last word of a line until the next line does.
 */
/**
 * Optional native accelerator hooks for lyrics parsing and entity decoding.
 * Pure-Kotlin implementations remain the default whenever no hook is installed
 * or when a hook returns null.
 */
object LyricsNativeHooks {
    @Volatile var parseEnhancedLrc: ((lrc: String) -> List<LyricLine>?)? = null
    @Volatile var parseTtml: ((ttml: String) -> List<LyricLine>?)? = null
    @Volatile var decodeEntities: ((text: String) -> String?)? = null
}

object EnhancedLrc {

    private val LINE = Regex("""^\[(\d{1,3}):(\d{2})[.:](\d{2,3})](.*)$""")
    private val WORD = Regex("""<(\d{1,3}):(\d{2})[.:](\d{2,3})>([^<]*)""")

    /** Empty when [lrc] carries no word stamps — the caller can then fall back. */
    fun parse(lrc: String): List<LyricLine> {
        LyricsNativeHooks.parseEnhancedLrc?.invoke(lrc)?.let { return it }
        val rows = lrc.lineSequence()
            .mapNotNull { line -> LINE.matchEntire(line.trim()) }
            .map { match ->
                Row(
                    timeMs = stamp(match.groupValues[1], match.groupValues[2], match.groupValues[3]),
                    words = WORD.findAll(match.groupValues[4]).toList(),
                    plain = match.groupValues[4].trim(),
                )
            }
            .sortedBy { it.timeMs }
            .toList()
        // Nothing word-stamped in here: this is an ordinary LRC file and the
        // caller is better served parsing it as one.
        if (rows.none { it.words.isNotEmpty() }) return emptyList()

        return rows.mapIndexedNotNull { index, row ->
            if (row.words.isEmpty()) {
                val text = decodeEntities(row.plain)
                return@mapIndexedNotNull if (text.isEmpty()) null else LyricLine(row.timeMs, text)
            }
            // A word runs until the next one starts; the last runs until the
            // next line does. Without a next line — the closing word of the
            // song — give it a beat rather than zero, or its sweep never runs.
            val lineEnd = rows.getOrNull(index + 1)?.timeMs
                ?: (stamp(row.words.last()) + TAIL_MS)

            // Kept as written, spacing and all: a run with no space after it
            // is a syllable of a word that carries on into the next one.
            val runs = row.words.mapIndexed { i, match ->
                val wordStart = stamp(match)
                val wordEnd = row.words.getOrNull(i + 1)?.let { stamp(it) } ?: lineEnd
                TimedRun(wordStart, wordEnd, decodeEntities(match.groupValues[4]))
            }
            val words = wordsFromRuns(runs)
            if (words.isEmpty()) return@mapIndexedNotNull null
            LyricLine(
                timeMs = minOf(row.timeMs, words.first().startMs),
                text = words.joinToString(" ") { it.text },
                words = words,
            )
        }.withInstrumentalGaps()
    }

    private class Row(val timeMs: Long, val words: List<MatchResult>, val plain: String)

    private fun stamp(match: MatchResult): Long =
        stamp(match.groupValues[1], match.groupValues[2], match.groupValues[3])

    private fun stamp(minutes: String, seconds: String, fraction: String): Long {
        // Two digits mean centiseconds, three mean milliseconds.
        val fractionMs = if (fraction.length == 3) fraction.toLong() else fraction.toLong() * 10
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs
    }

    /**
     * SimpMusic serves its rich sync HTML-escaped, so an apostrophe arrives as
     * `&#x27;` and would be sung literally. Single-pass scanning prevents
     * `&amp;#x27;` double-decoding and preserves astral codepoints such as `&#x1F3B5;`.
     */
    fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        LyricsNativeHooks.decodeEntities?.invoke(text)?.let { return it }
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '&') {
                val semi = text.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = text.substring(i + 1, semi)
                    val decoded = decodeSingleEntity(entity)
                    if (decoded != null) {
                        out.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }

    private fun decodeSingleEntity(entity: String): String? = when {
        entity.startsWith("#x") || entity.startsWith("#X") -> {
            val cp = entity.substring(2).toIntOrNull(16) ?: return null
            if (Character.isValidCodePoint(cp) && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null
        }
        entity.startsWith("#") -> {
            val cp = entity.substring(1).toIntOrNull(10) ?: return null
            if (Character.isValidCodePoint(cp) && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null
        }
        entity == "apos" -> "'"
        entity == "quot" -> "\""
        entity == "nbsp" -> " "
        entity == "lt" -> "<"
        entity == "gt" -> ">"
        entity == "amp" -> "&"
        else -> null
    }

    private const val TAIL_MS = 800L
}
