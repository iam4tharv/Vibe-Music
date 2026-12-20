package com.music.vibe.data.logging

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight persistent rolling file logger for warnings, errors, and uncaught exceptions.
 *
 * Writes to `filesDir/logs/app.log`, rotating at [MAX_FILE_BYTES] (~1 MB) while keeping at most
 * two files (`app.log` and `app.log.1`). Routine WARN/ERROR appends run on a dedicated single
 * background thread so logging never blocks the main thread; uncaught exceptions flush
 * synchronously before chaining to the previous handler so crash traces survive process death.
 */
object PersistentLogStore {

    private const val LOG_DIR_NAME = "logs"
    private const val CURRENT_LOG_NAME = "app.log"
    private const val BACKUP_LOG_NAME = "app.log.1"
    private const val MAX_FILE_BYTES = 1L * 1024L * 1024L
    private const val MAX_ENTRY_CHARS = 16_384

    private val installed = AtomicBoolean(false)
    private val fileLock = Any()

    @Volatile
    private var logDir: File? = null

    private val writerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "vibe-persistent-log").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val timestampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun install(context: Context) {
        val dir = File(context.applicationContext.filesDir, LOG_DIR_NAME)
        logDir = dir
        if (!installed.compareAndSet(false, true)) return

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                writeEntrySync(
                    level = 'F',
                    tag = "UncaughtException",
                    message = "Fatal exception on thread '${thread.name}' (id=${thread.id})",
                    error = throwable,
                )
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    /**
     * Persists WARN (`W`), ERROR (`E`), and FATAL (`F`) entries asynchronously.
     * Debug and info entries are intentionally skipped to keep the rolling file focused.
     */
    fun record(level: Char, tag: String, message: String, error: Throwable? = null) {
        val normalized = level.uppercaseChar()
        if (normalized != 'W' && normalized != 'E' && normalized != 'F') return
        if (logDir == null) return

        val formatted = formatEntry(System.currentTimeMillis(), normalized, tag, message, error)
        runCatching {
            writerExecutor.execute {
                appendFormattedSync(formatted)
            }
        }
    }

    /**
     * Flushes any queued writes and returns the combined contents of the rotated backup
     * (`app.log.1`) and current log (`app.log`). Safe to call from `Dispatchers.IO`.
     */
    fun readLogs(): String {
        val dir = logDir ?: return ""
        // Drain pending async writes with a short bound so export never stalls.
        runCatching {
            writerExecutor.submit {}.get(500, TimeUnit.MILLISECONDS)
        }
        synchronized(fileLock) {
            val backup = File(dir, BACKUP_LOG_NAME)
            val current = File(dir, CURRENT_LOG_NAME)
            return buildString {
                if (backup.isFile && backup.length() > 0L) {
                    runCatching {
                        appendLine("--- $BACKUP_LOG_NAME ---")
                        append(backup.readText(Charsets.UTF_8))
                        if (!endsWith("\n")) appendLine()
                    }
                }
                if (current.isFile && current.length() > 0L) {
                    runCatching {
                        appendLine("--- $CURRENT_LOG_NAME ---")
                        append(current.readText(Charsets.UTF_8))
                        if (!endsWith("\n")) appendLine()
                    }
                }
            }
        }
    }

    private fun writeEntrySync(level: Char, tag: String, message: String, error: Throwable?) {
        val formatted = formatEntry(System.currentTimeMillis(), level, tag, message, error)
        appendFormattedSync(formatted)
    }

    private fun formatEntry(
        timestampMs: Long,
        level: Char,
        tag: String,
        message: String,
        error: Throwable?,
    ): String {
        val ts = timestampFormat.get()?.format(Date(timestampMs)) ?: timestampMs.toString()
        val body = buildString {
            append(ts)
            append(' ')
            append(level)
            append('/')
            append(tag.ifBlank { "VibeMusic" })
            append(": ")
            append(message)
            if (error != null) {
                append('\n')
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                append(sw.toString().trimEnd())
            }
        }
        val clipped = if (body.length > MAX_ENTRY_CHARS) {
            body.take(MAX_ENTRY_CHARS) + "...(truncated)"
        } else {
            body
        }
        return "$clipped\n"
    }

    private fun appendFormattedSync(entry: String) {
        val dir = logDir ?: return
        synchronized(fileLock) {
            runCatching {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val current = File(dir, CURRENT_LOG_NAME)
                val entryBytes = entry.toByteArray(Charsets.UTF_8)
                if (current.exists() && current.length() + entryBytes.size > MAX_FILE_BYTES) {
                    val backup = File(dir, BACKUP_LOG_NAME)
                    if (backup.exists()) {
                        backup.delete()
                    }
                    if (!current.renameTo(backup)) {
                        // Fallback if rename fails on a quirky filesystem: copy then truncate.
                        runCatching { current.copyTo(backup, overwrite = true) }
                        current.delete()
                    }
                }
                FileOutputStream(current, true).use { stream ->
                    stream.write(entryBytes)
                    stream.flush()
                }
            }
        }
    }
}
