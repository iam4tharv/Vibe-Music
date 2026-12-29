package com.music.vibe.data.firebase

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.music.vibe.BuildConfig

/**
 * Configures Firebase Crashlytics crash reporting and attaches warning/error
 * breadcrumbs so real uncaught crashes arrive with app metadata and context.
 */
object FirebaseCrashlyticsManager {

    @Volatile
    private var crashlytics: FirebaseCrashlytics? = null

    fun init(context: Context) {
        if (crashlytics != null) return
        runCatching {
            val appContext = context.applicationContext
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            if (FirebaseApp.getApps(appContext).isEmpty()) return
            FirebaseCrashlytics.getInstance().apply {
                isCrashlyticsCollectionEnabled = true
                setCustomKey("version_name", BuildConfig.VERSION_NAME)
                setCustomKey("version_code", BuildConfig.VERSION_CODE)
                setCustomKey("build_type", BuildConfig.BUILD_TYPE)
                crashlytics = this
            }
        }
    }

    fun logBreadcrumb(level: Char, tag: String, message: String, error: Throwable? = null) {
        val instance = crashlytics ?: return
        val normalized = level.uppercaseChar()
        if (normalized != 'W' && normalized != 'E' && normalized != 'F') return
        runCatching {
            val summary = buildString {
                append(normalized)
                append('/')
                append(tag.ifBlank { "VibeMusic" })
                append(": ")
                append(message.take(512))
                error?.let {
                    append(" [")
                    append(it::class.java.simpleName)
                    it.message?.takeIf(String::isNotBlank)?.let { msg ->
                        append(": ").append(msg.take(200))
                    }
                    append(']')
                }
            }
            instance.log(summary)
        }
    }
}
