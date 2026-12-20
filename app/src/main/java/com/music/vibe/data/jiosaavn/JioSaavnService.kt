package com.music.vibe.data.jiosaavn

import android.util.Base64
import com.music.vibe.data.TrackLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@Serializable
data class RawArtistMapItem(
    val id: String = "",
    val name: String = "",
)

@Serializable
data class RawArtistMap(
    @SerialName("primary_artists") val primaryArtists: List<RawArtistMapItem> = emptyList(),
    @SerialName("featured_artists") val featuredArtists: List<RawArtistMapItem> = emptyList(),
    val artists: List<RawArtistMapItem> = emptyList(),
)

@Serializable
data class RawMoreInfo(
    val album_id: String = "",
    val album: String = "",
    @SerialName("encrypted_media_url") val encryptedMediaUrl: String = "",
    val duration: String = "",
    val music: String = "",
    @SerialName("primary_artists") val primaryArtistsText: String = "",
    val singers: String = "",
    /**
     * Whether a 320kbps rendition exists, as `"true"`/`"false"`.
     *
     * The catalogue states this per track and it is frequently false. Asking
     * the CDN for `_320` anyway does not produce one.
     */
    @SerialName("320kbps") val has320: String = "",
    val artistMap: RawArtistMap = RawArtistMap(),
) {
    val supports320: Boolean get() = has320.equals("true", ignoreCase = true)
}

/** A decoded CDN URL and the bitrate it will really deliver. */
data class SaavnStream(val url: String, val kbps: Int?)

internal fun unescapeSaavnHtml(text: String): String {
    if (text.isEmpty() || !text.contains('&')) return text
    return text
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

internal fun RawSongItem.cleaned(): RawSongItem = copy(
    title = unescapeSaavnHtml(title),
    subtitle = unescapeSaavnHtml(subtitle),
    moreInfo = moreInfo.copy(
        album = unescapeSaavnHtml(moreInfo.album),
        music = unescapeSaavnHtml(moreInfo.music),
        primaryArtistsText = unescapeSaavnHtml(moreInfo.primaryArtistsText),
        singers = unescapeSaavnHtml(moreInfo.singers),
        artistMap = moreInfo.artistMap.copy(
            primaryArtists = moreInfo.artistMap.primaryArtists.map { it.copy(name = unescapeSaavnHtml(it.name)) },
            featuredArtists = moreInfo.artistMap.featuredArtists.map { it.copy(name = unescapeSaavnHtml(it.name)) },
            artists = moreInfo.artistMap.artists.map { it.copy(name = unescapeSaavnHtml(it.name)) },
        ),
    ),
)

/**
 * Select the highest JioSaavn CDN rendition without losing URL parameters.
 *
 * The encrypted URL normally names the 96 kbps file and the catalogue states
 * whether the parallel 320 kbps object exists. CDN URLs are not guaranteed to
 * end at `.mp4`: cache-busting or access query parameters may follow it. The
 * old end-anchored match missed those URLs, left `_96.mp4` in place, and still
 * reported 320 upstream. Playback and Downloads consequently displayed 320
 * while both fetched the 96 kbps object.
 */
internal fun selectBestSaavnStream(decryptedUrl: String, supports320: Boolean): SaavnStream? {
    if (decryptedUrl.isBlank()) return null
    val httpsUrl = decryptedUrl.replace(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
    val rendition = Regex(
        "_(48|96|160|320)\\.(mp4|aac|mp3|flac)(?=[?#]|$)",
        RegexOption.IGNORE_CASE,
    ).find(httpsUrl)
        // An unrecognised URL must not be labelled 320 merely because the
        // catalogue says that rendition exists; no rewrite was actually made.
        ?: return SaavnStream(httpsUrl, null)

    val offered = rendition.groupValues[1].toInt()
    if (!supports320) return SaavnStream(httpsUrl, offered)

    val extension = rendition.groupValues[2]
    return SaavnStream(
        httpsUrl.replaceRange(rendition.range, "_320.$extension"),
        320,
    )
}

@Serializable
data class RawSongItem(
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val image: String = "",
    /** JioSaavn sends this as the string `"1"` or `"0"`. */
    @SerialName("explicit_content") val explicitContent: String = "",
    @SerialName("more_info") val moreInfo: RawMoreInfo = RawMoreInfo()
) {
    val isExplicit: Boolean
        get() = explicitContent == "1" || explicitContent.equals("true", ignoreCase = true)

    fun resolvedArtistName(): String {
        val primary = moreInfo.artistMap.primaryArtists.map { it.name.trim() }.filter { it.isNotEmpty() }
        if (primary.isNotEmpty()) return primary.joinToString(", ")
        if (moreInfo.primaryArtistsText.isNotBlank()) return moreInfo.primaryArtistsText.trim()
        if (moreInfo.singers.isNotBlank()) return moreInfo.singers.trim()
        val allArtists = moreInfo.artistMap.artists.map { it.name.trim() }.filter { it.isNotEmpty() }
        if (allArtists.isNotEmpty()) return allArtists.joinToString(", ")
        if (moreInfo.music.isNotBlank()) return moreInfo.music.trim()
        if (subtitle.isNotBlank()) return subtitle.substringBefore(" - ").trim()
        return "Unknown Artist"
    }
}

@Serializable
data class RawSearchResponse(
    val results: List<RawSongItem> = emptyList()
)

@Serializable
data class RawSongsResponse(
    val songs: List<RawSongItem> = emptyList()
)

/**
 * Put uncensored catalogue rows ahead of their clean duplicates.
 *
 * Top-level so the pure ordering rule remains unit-testable without
 * initialising Android's Base64-backed service singleton on the JVM.
 */
internal fun prioritizeExplicit(songs: List<RawSongItem>): List<RawSongItem> =
    songs.sortedByDescending { it.isExplicit }

object JioSaavnService {
    private const val TAG = "VibeMusic"
    
    // https://www.jiosaavn.com/api.php
    private val BASE_URL = String(Base64.decode("aHR0cHM6Ly93d3cuamlvc2Fhdm4uY29tL2FwaS5waHA=", Base64.DEFAULT), Charsets.UTF_8)

    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, SaavnStream>()

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    // Note: Vibe Music uses OkHttp engine for ktor
    private val client by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) { json(json) }
            install(HttpTimeout) {
                requestTimeoutMillis = 8_000
                connectTimeoutMillis = 5_000
                socketTimeoutMillis = 8_000
            }
            defaultRequest {
                url(BASE_URL)
                headers.append(HttpHeaders.Accept, "application/json")
                headers.append(HttpHeaders.UserAgent, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36")
                headers.append("X-Forwarded-For", "49.36.0.1")
                headers.append("X-Real-IP", "49.36.0.1")
                headers.append("Accept-Language", "en-IN,en;q=0.9")
                headers.append(HttpHeaders.Cookie, "explicit_content=1")
            }
            expectSuccess = false
        }
    }

    private fun decryptUrl(encryptedUrl: String): String {
        if (encryptedUrl.isBlank()) return ""
        return try {
            val key = "38346591" // DES 8-byte key
            val secretKey = SecretKeySpec(key.toByteArray(Charsets.UTF_8), "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey)
            val decodedBytes = Base64.decode(encryptedUrl, Base64.DEFAULT)
            val decryptedBytes = cipher.doFinal(decodedBytes)
            String(decryptedBytes, Charsets.UTF_8).trim()
        } catch (e: Exception) {
            TrackLog.e(TAG, "JioSaavn URL decryption failed", e)
            ""
        }
    }

    private fun bestStream(encryptedUrl: String, supports320: Boolean): SaavnStream? {
        val decryptedUrl = decryptUrl(encryptedUrl)
        return selectBestSaavnStream(decryptedUrl, supports320)
    }

    private fun cacheStreamFor(item: RawSongItem) {
        if (item.id.isBlank() || item.moreInfo.encryptedMediaUrl.isBlank()) return
        bestStream(item.moreInfo.encryptedMediaUrl, item.moreInfo.supports320)?.let { stream ->
            streamCache[item.id] = stream
        }
    }

    suspend fun searchSongs(query: String): List<RawSongItem> = runCatching {
        val response = client.get(BASE_URL) {
            parameter("__call", "search.getResults")
            parameter("_format", "json")
            parameter("_marker", "0")
            parameter("api_version", "4")
            parameter("ctx", "web6dot0")
            parameter("q", query)
            parameter("p", "1")
            parameter("n", "15")
        }

        if (response.status != HttpStatusCode.OK) {
            TrackLog.w(TAG, "Saavn search failed: HTTP ${response.status.value}")
            return@runCatching emptyList()
        }

        val body = json.decodeFromString<RawSearchResponse>(response.bodyAsText())
        body.results.map { raw ->
            val cleaned = raw.cleaned()
            cacheStreamFor(cleaned)
            cleaned
        }
    }.getOrElse {
        TrackLog.w(TAG, "Saavn search error: ${it.message}")
        emptyList()
    }

    suspend fun getStreamUrl(saavnSongId: String): SaavnStream? {
        streamCache[saavnSongId]?.let { return it }
        val result = runCatching {
            val response = client.get(BASE_URL) {
                parameter("__call", "song.getDetails")
                parameter("_format", "json")
                parameter("_marker", "0")
                parameter("api_version", "4")
                parameter("ctx", "web6dot0")
                parameter("pids", saavnSongId)
            }

            if (response.status != HttpStatusCode.OK) {
                TrackLog.w(TAG, "Saavn getDetails failed: HTTP ${response.status.value}")
                return@runCatching null
            }

            val root = json.parseToJsonElement(response.bodyAsText()) as? JsonObject
                ?: return@runCatching null
            val songElement = (root["songs"] as? JsonArray)?.firstOrNull()
                ?: (root[saavnSongId] as? JsonObject)
                ?: root.values.firstOrNull { it is JsonObject }
                ?: run {
                    TrackLog.w(TAG, "Saavn getDetails held no song for $saavnSongId")
                    return@runCatching null
                }
            val rawSong = json.decodeFromJsonElement(RawSongItem.serializer(), songElement).cleaned()
            bestStream(rawSong.moreInfo.encryptedMediaUrl, rawSong.moreInfo.supports320)?.also {
                streamCache[saavnSongId] = it
            }
        }
        return result.onFailure { TrackLog.w(TAG, "Saavn getDetails error: ${it.message}") }.getOrNull()
    }
}
