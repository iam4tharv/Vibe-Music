package com.music.vibe.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.music.vibe.data.DebugLog as Log
import java.util.HashMap

/**
 * Jetpack `security-crypto` ([EncryptedSharedPreferences] + [MasterKey]) storage
 * with a non-destructive plaintext [SharedPreferences] fallback when Android
 * Keystore / Tink cannot open on an OEM device, plus automatic forward migration
 * back into the encrypted store if Keystore later becomes available.
 */
internal object EncryptedPrefs {

    private const val TAG = "VibeMusic"
    private val opened = HashMap<String, SharedPreferences>()

    @VisibleForTesting
    internal fun interface StoreOpener {
        fun openEncrypted(appContext: Context, name: String): SharedPreferences
    }

    private val defaultOpener = StoreOpener { appContext, name ->
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            name,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @Synchronized
    fun open(context: Context, name: String, plainName: String? = null): SharedPreferences =
        openWithOpener(context, name, plainName, defaultOpener)

    @VisibleForTesting
    @Synchronized
    internal fun openWithOpener(
        context: Context,
        name: String,
        plainName: String? = null,
        opener: StoreOpener,
    ): SharedPreferences =
        opened.getOrPut(name) {
            val appContext = context.applicationContext
            resolve(appContext, name, plainName, opener)
        }

    @VisibleForTesting
    @Synchronized
    internal fun resetForTest() {
        opened.clear()
    }

    private fun resolve(
        appContext: Context,
        name: String,
        plainName: String?,
        opener: StoreOpener,
    ): SharedPreferences {
        return try {
            val encrypted = opener.openEncrypted(appContext, name)
            if (!plainName.isNullOrBlank()) {
                migratePlainToEncrypted(appContext, plainName, encrypted)
            }
            encrypted
        } catch (t: Throwable) {
            Log.w(TAG, "EncryptedSharedPreferences unavailable for $name; falling back to plain prefs", t)
            val fallbackName = plainName?.takeIf { it.isNotBlank() } ?: "${name}_plain"
            appContext.getSharedPreferences(fallbackName, Context.MODE_PRIVATE)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun migratePlainToEncrypted(
        appContext: Context,
        plainName: String,
        encrypted: SharedPreferences,
    ) {
        val plain = runCatching {
            appContext.getSharedPreferences(plainName, Context.MODE_PRIVATE)
        }.getOrNull() ?: return

        val entries = runCatching { plain.all }.getOrNull().orEmpty()
        if (entries.isEmpty()) return

        val editor = encrypted.edit()
        var copiedAny = false
        for ((key, value) in entries) {
            when (value) {
                is String -> {
                    editor.putString(key, value)
                    copiedAny = true
                }
                is Boolean -> {
                    editor.putBoolean(key, value)
                    copiedAny = true
                }
                is Int -> {
                    editor.putInt(key, value)
                    copiedAny = true
                }
                is Long -> {
                    editor.putLong(key, value)
                    copiedAny = true
                }
                is Float -> {
                    editor.putFloat(key, value)
                    copiedAny = true
                }
                is Set<*> -> {
                    editor.putStringSet(key, HashSet(value.filterIsInstance<String>()))
                    copiedAny = true
                }
            }
        }
        if (copiedAny && editor.commit()) {
            plain.edit().clear().commit()
            runCatching { appContext.deleteSharedPreferences(plainName) }
        }
    }
}
