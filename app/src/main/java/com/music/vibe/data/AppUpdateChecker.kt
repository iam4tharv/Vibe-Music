package com.music.vibe.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.music.vibe.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File

/**
 * Vibe Music ships as a sideloaded APK off GitHub Releases rather than through
 * a store, so there's nothing to push an update notice on its own — this
 * polls the repo's "latest release" once per launch and compares its tag
 * against the running build.
 *
 * The update itself is also handled here: the release's `.apk` asset is
 * downloaded into the app's cache and handed to the system package installer,
 * so the whole round trip stays inside the app instead of bouncing out to a
 * browser.
 */
object AppUpdateChecker {

    data class UpdateInfo(
        val version: String,
        val releaseUrl: String,
        val apkUrl: String?,
        /** The release's own Markdown body, shown as this update's "what's new". */
        val notes: String?,
    )

    data class ReleaseChangelog(
        val version: String,
        val title: String?,
        val markdownBody: String,
        val bullets: List<String>,
        val releaseUrl: String,
    )

    private const val CACHE_SUBDIR = "updates"

    const val RELEASES_PAGE_URL =
        "https://github.com/iam4tharv/vibe-music/releases"
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/iam4tharv/vibe-music/releases/latest"
    private const val TAG_RELEASE_API_PREFIX =
        "https://api.github.com/repos/iam4tharv/vibe-music/releases/tags/"

    private val json = Json { ignoreUnknownKeys = true }

    private val releaseNotesCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val releaseChangelogCache = java.util.concurrent.ConcurrentHashMap<String, ReleaseChangelog>()

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available = _available.asStateFlow()

    /** Where this update's APK download currently stands, for the dialog's progress row. */
    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(val fraction: Float) : DownloadState
        data class Ready(val file: File) : DownloadState
        data class Failed(val message: String) : DownloadState
    }

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download = _download.asStateFlow()

    /** Set from the UI thread when the user cancels; polled between network reads. */
    @Volatile
    private var downloadCancelled = false

    fun releaseTagUrl(versionName: String): String {
        val cleanVersion = versionName.removePrefix("v").trim()
        return if (cleanVersion.isEmpty()) {
            RELEASES_PAGE_URL
        } else {
            "$RELEASES_PAGE_URL/tag/v$cleanVersion"
        }
    }

    /**
     * Fetches the full GitHub release changelog for [versionName] (matching tags `v<version>`
     * and `<version>` first, then base version, and finally `/releases/latest` as a fallback),
     * caching the parsed markdown and bullets for the session.
     */
    suspend fun fetchReleaseChangelog(versionName: String): ReleaseChangelog? = withContext(Dispatchers.IO) {
        val cleanVersion = versionName.removePrefix("v").trim()
        if (cleanVersion.isEmpty()) return@withContext null

        releaseChangelogCache[cleanVersion]?.let { return@withContext it }

        // Reuse already-fetched notes only when `_available` is actually for this version
        _available.value?.let { availableInfo ->
            val availableVersion = availableInfo.version.removePrefix("v").trim()
            val availableNotes = availableInfo.notes?.trim().orEmpty()
            if (availableVersion == cleanVersion && availableNotes.isNotEmpty()) {
                val bullets = parseReleaseBodyToBullets(availableNotes)
                val changelog = ReleaseChangelog(
                    version = availableVersion,
                    title = null,
                    markdownBody = availableNotes,
                    bullets = bullets,
                    releaseUrl = availableInfo.releaseUrl,
                )
                releaseChangelogCache[cleanVersion] = changelog
                if (bullets.isNotEmpty()) {
                    releaseNotesCache[cleanVersion] = bullets
                }
                return@withContext changelog
            }
        }

        val baseVersion = cleanVersion.substringBefore('-').trim()
        val urlsToTry = buildList {
            add("${TAG_RELEASE_API_PREFIX}v$cleanVersion")
            add("${TAG_RELEASE_API_PREFIX}$cleanVersion")
            if (baseVersion.isNotEmpty() && baseVersion != cleanVersion) {
                add("${TAG_RELEASE_API_PREFIX}v$baseVersion")
                add("${TAG_RELEASE_API_PREFIX}$baseVersion")
            }
            add(LATEST_RELEASE_URL)
        }

        for (url in urlsToTry) {
            val parsed = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "VibeMusic-Android")
                    .build()
                val rawJson = Http.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) null else response.body.string()
                } ?: return@runCatching null

                val release = json.parseToJsonElement(rawJson) as? JsonObject ?: return@runCatching null
                val body = release["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (body.isEmpty()) return@runCatching null

                val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull
                    ?.removePrefix("v")
                    ?.trim()
                    .orEmpty()
                    .ifBlank { cleanVersion }
                val title = release["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                val htmlUrl = release["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: releaseTagUrl(tag)

                ReleaseChangelog(
                    version = tag,
                    title = title,
                    markdownBody = body,
                    bullets = parseReleaseBodyToBullets(body),
                    releaseUrl = htmlUrl,
                )
            }.getOrNull()

            if (parsed != null) {
                releaseChangelogCache[cleanVersion] = parsed
                if (parsed.bullets.isNotEmpty()) {
                    releaseNotesCache[cleanVersion] = parsed.bullets
                }
                return@withContext parsed
            }
        }
        null
    }

    /**
     * Fetches the release changelog for [versionName] from GitHub Releases (trying the
     * matching tag first and falling back to `/releases/latest`), parses its markdown body
     * into concise bullet lines, and caches the result in memory for the session.
     */
    suspend fun fetchReleaseNotes(versionName: String): List<String> = withContext(Dispatchers.IO) {
        val cleanVersion = versionName.removePrefix("v").trim()
        releaseNotesCache[cleanVersion]?.let { return@withContext it }
        fetchReleaseChangelog(cleanVersion)?.bullets.orEmpty()
    }

    internal fun parseReleaseBodyToBullets(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        val bullets = body.lines()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("#") &&
                    !line.startsWith("```") &&
                    !line.startsWith("---") &&
                    !line.startsWith("![") &&
                    !line.startsWith("<img", ignoreCase = true) &&
                    !line.startsWith("**Full Changelog**", ignoreCase = true)
            }
            .map { line ->
                line
                    .removePrefix("- ")
                    .removePrefix("* ")
                    .removePrefix("• ")
                    .replace(Regex("^\\d+\\.\\s+"), "")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "")
                    .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
                    .trim()
            }
            .filter { it.length >= 4 }
            .distinct()
            .take(8)
        return bullets
    }

    suspend fun check(): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("User-Agent", "VibeMusic-Android")
                .build()
            val body = Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body.string()
            } ?: error("Failed to fetch release info")
            val release = json.parseToJsonElement(body) as? JsonObject ?: error("Failed to parse release JSON")
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: error("No tag_name in release")
            val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: error("No html_url in release")
            val apkUrl = apkAssetUrl(release)
            val notes = release["body"]?.jsonPrimitive?.contentOrNull
            val latest = tag.removePrefix("v")
            if (isNewer(latest, BuildConfig.VERSION_NAME)) {
                UpdateInfo(latest, url, apkUrl, notes).also {
                    _available.value = it
                }
            } else {
                _available.value = null
                null
            }
        }
    }

    /**
     * Wipes any APK left over from a previous run. Called once at cold start
     * so a downloaded update is only ever "Install Now" for the session that
     * downloaded it — the next launch starts clean rather than trying to work
     * out whether a leftover file is still good.
     */
    suspend fun clearCache(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
    }

    /**
     * The release usually carries exactly one `.apk`; take its direct download
     * URL. A release without one (source-only draft, renamed asset) leaves
     * [UpdateInfo.apkUrl] null and the UI falls back to opening the releases
     * page as before.
     */
    private fun apkAssetUrl(release: JsonObject): String? = runCatching {
        release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { asset ->
                asset["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
            }
            ?.get("browser_download_url")
            ?.jsonPrimitive
            ?.contentOrNull
    }.getOrNull()

    /**
     * Streams the current update's APK into the app cache, reporting progress
     * through [download]. A finished file survives a cancelled dialog: until
     * the state is reset, "Install Now" comes straight back without a second
     * download.
     */
    suspend fun downloadApk(context: Context): Unit = withContext(Dispatchers.IO) {
        val info = _available.value ?: return@withContext
        val url = info.apkUrl ?: return@withContext
        downloadCancelled = false
        _download.value = DownloadState.Downloading(0f)

        runCatching {
            val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
            // Drop anything left over from an earlier attempt.
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "vibe-music-${info.version}.apk")

            val request = Request.Builder().url(url).build()
            Http.client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Download failed: HTTP ${response.code}" }
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 }

                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var readTotal = 0L
                        while (true) {
                            if (downloadCancelled) {
                                break
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            readTotal += read
                            total?.let {
                                _download.value =
                                    DownloadState.Downloading((readTotal.toFloat() / it).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                if (downloadCancelled) {
                    target.delete()
                    _download.value = DownloadState.Idle
                    return@withContext
                }
            }
            _download.value = DownloadState.Ready(target)
        }.onFailure { error ->
            runCatching {
                File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
            }
            _download.value = if (downloadCancelled) {
                DownloadState.Idle
            } else {
                DownloadState.Failed(error.message ?: "Download failed")
            }
        }
    }

    /** Stops an in-flight download; the next read loop sees this and bails. */
    fun cancelDownload() {
        downloadCancelled = true
    }

    /** Back to square one after a failure, so the dialog offers Download again. */
    fun resetDownload() {
        _download.value = DownloadState.Idle
    }

    /**
     * Hands a downloaded APK to the system installer.
     *
     * Sideloaded apps need the user's blessing per app ("install unknown apps");
     * without it the installer intent silently does nothing on most ROMs, so
     * the user is sent to that one switch first and taps Install again after.
     */
    fun installApk(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { err ->
                _download.value = DownloadState.Failed(
                    err.message ?: "Could not open install permission settings",
                )
            }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK,
                )
            }
            context.startActivity(installIntent)
        }.onFailure { err ->
            _download.value = DownloadState.Failed(
                err.message ?: "Could not launch package installer",
            )
        }
    }

    /** A version split into its numeric dotted parts and whether it carries a "-suffix" (e.g. "-beta2"). */
    private data class ParsedVersion(val parts: List<Int>, val isPreRelease: Boolean)

    private fun parseVersion(raw: String): ParsedVersion {
        val dash = raw.indexOf('-')
        val base = if (dash >= 0) raw.substring(0, dash) else raw
        return ParsedVersion(base.split(".").map { it.toIntOrNull() ?: 0 }, dash >= 0)
    }

    /**
     * Numeric, dot-separated comparison — "1.10" outranks "1.9" — with one
     * extra rule: a "-betaN" build (see the debug build type's
     * `versionNameSuffix` in app/build.gradle.kts) is treated as older than a
     * plain release of the same numbers, since the beta by definition predates
     * the tag it was testing toward. Without this, a beta and the release it
     * matches compare equal and testers never get nudged onto the real build.
     */
    private fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest)
        val c = parseVersion(current)
        for (i in 0 until maxOf(l.parts.size, c.parts.size)) {
            val a = l.parts.getOrElse(i) { 0 }
            val b = c.parts.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return c.isPreRelease && !l.isPreRelease
    }
}
