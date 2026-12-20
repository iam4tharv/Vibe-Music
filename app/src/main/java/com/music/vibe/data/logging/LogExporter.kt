package com.music.vibe.data.logging

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.music.vibe.BuildConfig
import com.music.vibe.R
import com.music.vibe.data.DebugLog
import com.music.vibe.data.TrackLog
import com.music.vibe.playback.PlaybackDiagnostics
import com.music.vibe.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Collects device diagnostics, persistent rolling logs, in-memory app buffers, and own-process
 * live logcat into a timestamped `.txt` file under `cacheDir/shared_logs/` exposed via FileProvider.
 */
object LogExporter {

    private const val SHARED_LOGS_DIR = "shared_logs"
    private const val FILE_PREFIX = "vibe_music_logs_"
    private const val FILE_EXT = ".txt"
    private const val MAX_LOGCAT_LINES = 5_000
    private const val MAX_LOGCAT_BYTES = 2 * 1024 * 1024
    private const val LOGCAT_TIMEOUT_MS = 1_500L

    private val OEM_PROPERTIES = listOf(
        "ro.build.version.opporom",
        "ro.build.version.oplusrom",
        "ro.vivo.os.version",
        "ro.miui.ui.version.name",
        "ro.miui.ui.version.code",
        "ro.build.version.oneui",
        "ro.build.version.emui",
        "ro.oxygen.version",
        "ro.rom.version",
    )

    data class ExportResult(
        val uri: Uri,
        val warnings: List<String>,
    )

    /**
     * Collects logs on [Dispatchers.IO] and returns a shareable [FileProvider] content URI.
     */
    suspend fun exportLogs(context: Context): Uri = exportLogsWithResult(context).uri

    /**
     * Collects logs on [Dispatchers.IO] and returns both the shareable URI and any non-fatal
     * warnings encountered while reading individual log sources.
     */
    suspend fun exportLogsWithResult(context: Context): ExportResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val warnings = mutableListOf<String>()

        val header = runCatching { buildDiagnosticHeader(appContext) }
            .getOrElse { error ->
                warnings += "Diagnostic header partially unavailable: ${error.message ?: error::class.simpleName}"
                "=== DIAGNOSTIC HEADER ===\n[Failed to build diagnostic header: ${error.message}]\n"
            }

        val persistentLogs = runCatching { PersistentLogStore.readLogs() }
            .getOrElse { error ->
                warnings += "Persistent log unavailable: ${error.message ?: error::class.simpleName}"
                "[Failed to read persistent log: ${error.message}]\n"
            }

        val trackBuffer = runCatching { TrackLog.dumpRecent() }
            .getOrElse { error ->
                warnings += "TrackLog buffer unavailable: ${error.message ?: error::class.simpleName}"
                "[Failed to read TrackLog buffer: ${error.message}]"
            }

        val debugBuffer = runCatching { formatDebugLogBuffer() }
            .getOrElse { error ->
                warnings += "DebugLog buffer unavailable: ${error.message ?: error::class.simpleName}"
                "[Failed to read DebugLog buffer: ${error.message}]"
            }

        val logcatResult = collectLogcat()
        logcatResult.warning?.let { warnings += it }

        val dir = File(appContext.cacheDir, SHARED_LOGS_DIR).apply { mkdirs() }
        // Clean older exported files before creating the new one.
        dir.listFiles()?.forEach { existing ->
            if (existing.isFile) {
                runCatching { existing.delete() }
            }
        }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "$FILE_PREFIX$stamp$FILE_EXT")

        outFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(header)
            writer.write("\n")

            writer.write("========================================================================\n")
            writer.write("PERSISTENT ROLLING LOG (WARN / ERROR / CRASHES)\n")
            writer.write("========================================================================\n")
            if (persistentLogs.isBlank()) {
                writer.write("[No persistent warnings, errors, or crashes recorded]\n")
            } else {
                writer.write(persistentLogs)
                if (!persistentLogs.endsWith("\n")) writer.write("\n")
            }
            writer.write("\n")

            writer.write("========================================================================\n")
            writer.write("IN-MEMORY TRACKLOG BUFFER (PLAYBACK / RESOLVER / CACHE)\n")
            writer.write("========================================================================\n")
            if (trackBuffer.isBlank()) {
                writer.write("[TrackLog buffer is empty]\n")
            } else {
                writer.write(trackBuffer)
                if (!trackBuffer.endsWith("\n")) writer.write("\n")
            }
            writer.write("\n")

            writer.write("========================================================================\n")
            writer.write("IN-MEMORY DEBUGLOG BUFFER\n")
            writer.write("========================================================================\n")
            if (debugBuffer.isBlank()) {
                writer.write("[DebugLog buffer is empty]\n")
            } else {
                writer.write(debugBuffer)
                if (!debugBuffer.endsWith("\n")) writer.write("\n")
            }
            writer.write("\n")

            writer.write("========================================================================\n")
            writer.write("LIVE LOGCAT (PID=${Process.myPid()})\n")
            writer.write("========================================================================\n")
            writer.write(logcatResult.text)
            if (!logcatResult.text.endsWith("\n")) writer.write("\n")
        }

        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            outFile,
        )
        ExportResult(uri = uri, warnings = warnings)
    }

    private fun buildDiagnosticHeader(context: Context): String = buildString {
        val now = Date()
        val localIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(now)
        val utcIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(now)

        val appName = runCatching { context.getString(R.string.app_name) }.getOrDefault("Vibe Music")
        val packageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()
        val versionName = packageInfo?.versionName ?: BuildConfig.VERSION_NAME
        val versionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it) }
            ?: BuildConfig.VERSION_CODE.toLong()

        appendLine("========================================================================")
        appendLine("VIBE MUSIC DIAGNOSTIC REPORT")
        appendLine("========================================================================")
        appendLine("Exported At (Local): $localIso")
        appendLine("Exported At (UTC):   $utcIso")
        appendLine()

        appendLine("[App]")
        appendLine("App Name:            $appName")
        appendLine("Package Name:        ${context.packageName}")
        appendLine("Version Name:        $versionName")
        appendLine("Version Code:        $versionCode")
        appendLine("Build Type:          ${BuildConfig.BUILD_TYPE}")
        appendLine("PID:                 ${Process.myPid()}")
        appendLine()

        appendLine("[Device & OS]")
        appendLine("Manufacturer:        ${Build.MANUFACTURER}")
        appendLine("Brand:               ${Build.BRAND}")
        appendLine("Model:               ${Build.MODEL}")
        appendLine("Device / Product:    ${Build.DEVICE} / ${Build.PRODUCT}")
        appendLine("Android Version:     ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Build Display:       ${Build.DISPLAY}")
        appendLine("Build Fingerprint:   ${Build.FINGERPRINT}")
        val oemProps = readOemProperties()
        if (oemProps.isEmpty()) {
            appendLine("OEM Skin / ROM:      (no extra OEM properties reported)")
        } else {
            oemProps.forEach { (key, value) ->
                appendLine("OEM Property:        $key = $value")
            }
        }
        appendLine()

        appendLine("[System & Power]")
        val defaultLocale = Locale.getDefault().toLanguageTag()
        val appLocales = runCatching {
            AppCompatDelegate.getApplicationLocales().toLanguageTags().ifBlank { "system default" }
        }.getOrDefault("unknown")
        appendLine("System Locale:       $defaultLocale")
        appendLine("App Locales:         $appLocales")

        val memSummary = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                val availMb = info.availMem / (1024L * 1024L)
                val totalMb = info.totalMem / (1024L * 1024L)
                "$availMb MB available / $totalMb MB total (lowMemory=${info.lowMemory})"
            } else {
                "ActivityManager unavailable"
            }
        }.getOrElse { "unavailable (${it.message})" }
        appendLine("RAM:                 $memSummary")

        val batteryOpt = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null) {
                val ignoring = pm.isIgnoringBatteryOptimizations(context.packageName)
                if (ignoring) "unrestricted (ignoring battery optimizations)" else "optimized (restricted)"
            } else {
                "PowerManager unavailable"
            }
        }.getOrElse { "unavailable (${it.message})" }
        appendLine("Battery Optimization: $batteryOpt")
        appendLine()

        appendLine("[Notifications]")
        val postNotifStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) "GRANTED" else "DENIED"
        } else {
            "IMPLICIT (SDK < 33)"
        }
        val appNotifsEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrNull()
        appendLine("POST_NOTIFICATIONS:  $postNotifStatus")
        appendLine("App Notifications:   ${appNotifsEnabled?.toString() ?: "unknown"}")

        val diag = PlaybackDiagnostics.snapshot
        val channelImportance = readPlaybackChannelImportance(context, diag.playbackChannelId)
        appendLine("Playback Channel:    ${diag.playbackChannelId} -> $channelImportance")
        appendLine()

        appendLine("[Playback State]")
        val foregroundRunning = diag.foregroundRunning || isPlaybackServiceForeground(context)
        appendLine("Service Running:     ${diag.serviceRunning}")
        appendLine("Foreground Service:  $foregroundRunning")
        appendLine("MediaSession Active: ${diag.mediaSessionActive}")
        appendLine("PlaybackState:       ${diag.playbackStateSummary} (isPlaying=${diag.isPlaying}, playWhenReady=${diag.playWhenReady})")
        appendLine("Player State:        ${diag.playerStateName}")
    }

    private fun readPlaybackChannelImportance(context: Context, channelId: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "N/A (SDK < 26)"
        }
        return runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return@runCatching "NotificationManager unavailable"
            val channel = nm.getNotificationChannel(channelId)
                ?: return@runCatching "not yet created"
            val name = when (channel.importance) {
                NotificationManager.IMPORTANCE_NONE -> "IMPORTANCE_NONE"
                NotificationManager.IMPORTANCE_MIN -> "IMPORTANCE_MIN"
                NotificationManager.IMPORTANCE_LOW -> "IMPORTANCE_LOW"
                NotificationManager.IMPORTANCE_DEFAULT -> "IMPORTANCE_DEFAULT"
                NotificationManager.IMPORTANCE_HIGH -> "IMPORTANCE_HIGH"
                NotificationManager.IMPORTANCE_MAX -> "IMPORTANCE_MAX"
                else -> "IMPORTANCE_UNSPECIFIED"
            }
            "$name (${channel.importance})"
        }.getOrElse { "unavailable (${it.message})" }
    }

    @Suppress("DEPRECATION")
    private fun isPlaybackServiceForeground(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        // Returns own app's running services on Android 8+ without requiring extra permissions.
        am.getRunningServices(Int.MAX_VALUE).any { info ->
            info.service.className == PlaybackService::class.java.name && info.foreground
        }
    }.getOrDefault(false)

    private fun readOemProperties(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        for (prop in OEM_PROPERTIES) {
            val value = readSystemProperty(prop)
            if (!value.isNullOrBlank()) {
                result += prop to value
            }
        }
        return result
    }

    @SuppressLint("PrivateApi")
    private fun readSystemProperty(key: String): String? {
        val viaReflection = runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        if (viaReflection != null) return viaReflection

        return runCatching {
            val process = ProcessBuilder("getprop", key)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
            process.waitFor(250, TimeUnit.MILLISECONDS)
            process.destroy()
            output.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun formatDebugLogBuffer(): String {
        val entries = DebugLog.recentEntries()
        if (entries.isEmpty()) return ""
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return buildString {
            for (entry in entries) {
                append(fmt.format(Date(entry.timestampMs)))
                append(' ')
                append(entry.level)
                append('/')
                append(entry.tag)
                append(": ")
                append(entry.message)
                entry.errorSummary?.let {
                    append(" | ")
                    append(it)
                }
                append('\n')
            }
        }
    }

    private data class LogcatCapture(
        val text: String,
        val warning: String? = null,
    )

    private fun collectLogcat(): LogcatCapture {
        val pid = Process.myPid().toString()
        val primary = runLogcatCommand(
            listOf("logcat", "-d", "-v", "threadtime", "--pid=$pid"),
        )
        if (primary != null && primary.isNotBlank()) {
            return LogcatCapture(text = primary)
        }
        // Fallback for older devices/OEM builds that reject `--pid`.
        val fallback = runLogcatCommand(
            listOf("logcat", "-d", "-v", "threadtime", "-t", MAX_LOGCAT_LINES.toString()),
        )
        if (fallback != null && fallback.isNotBlank()) {
            return LogcatCapture(text = fallback)
        }
        return LogcatCapture(
            text = "[Live logcat returned empty or was restricted by the device]\n",
            warning = "Live logcat was empty or unavailable",
        )
    }

    private fun runLogcatCommand(command: List<String>): String? {
        var process: java.lang.Process? = null
        return try {
            process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()

            val ring = ArrayDeque<String>(minOf(MAX_LOGCAT_LINES, 512))
            var totalBytes = 0
            val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOGCAT_TIMEOUT_MS)

            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                        var line = reader.readLine()
                        while (line != null && System.nanoTime() < deadlineNs) {
                            val lineBytes = line.toByteArray(Charsets.UTF_8).size + 1
                            ring.addLast(line)
                            totalBytes += lineBytes
                            while (ring.size > MAX_LOGCAT_LINES || (totalBytes > MAX_LOGCAT_BYTES && ring.size > 1)) {
                                val removed = ring.removeFirst()
                                totalBytes -= removed.toByteArray(Charsets.UTF_8).size + 1
                            }
                            line = reader.readLine()
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val finished = process.waitFor(LOGCAT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            readerThread.join(300L)

            if (ring.isEmpty()) {
                null
            } else {
                ring.joinToString(separator = "\n", postfix = "\n")
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
