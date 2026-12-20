package com.music.vibe

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.music.vibe.auth.EncryptedPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyStoreException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EncryptedPrefsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EncryptedPrefs.resetForTest()
    }

    @After
    fun tearDown() {
        EncryptedPrefs.resetForTest()
    }

    @Test
    fun encryptedStore_cachesInstanceAndPersistsAllTypes() {
        val storeName = "test_encrypted_roundtrip"
        val opener = EncryptedPrefs.StoreOpener { ctx, name ->
            ctx.getSharedPreferences("${name}_enc_backing", Context.MODE_PRIVATE)
        }

        val prefs1 = EncryptedPrefs.openWithOpener(context, storeName, null, opener)
        val prefs2 = EncryptedPrefs.openWithOpener(context, storeName, null, opener)
        assertSame(prefs1, prefs2)

        assertTrue(
            prefs1.edit()
                .putString("cookie", "SAPISID=abc_123")
                .putBoolean("flag", true)
                .putInt("count", 7)
                .putLong("stamp", 1_234_567_890L)
                .putFloat("ratio", 1.5f)
                .putStringSet("scopes", mutableSetOf("a", "b"))
                .commit(),
        )

        EncryptedPrefs.resetForTest()
        val reopened = EncryptedPrefs.openWithOpener(context, storeName, null, opener)
        assertEquals("SAPISID=abc_123", reopened.getString("cookie", null))
        assertTrue(reopened.getBoolean("flag", false))
        assertEquals(7, reopened.getInt("count", 0))
        assertEquals(1_234_567_890L, reopened.getLong("stamp", 0L))
        assertEquals(1.5f, reopened.getFloat("ratio", 0f), 0.0001f)
        assertEquals(setOf("a", "b"), reopened.getStringSet("scopes", null))
    }

    @Test
    fun unavailableEncryptedStore_fallsBackToPlainNameWithoutDroppingCredentials() {
        val storeName = "test_fallback_store"
        val plainName = "test_fallback_store_plain"
        val failingOpener = EncryptedPrefs.StoreOpener { _, _ ->
            throw KeyStoreException("Simulated OEM Keystore unavailable")
        }

        val prefs = EncryptedPrefs.openWithOpener(context, storeName, plainName, failingOpener)
        assertTrue(prefs.edit().putString("cookie", "fallback_cookie").commit())

        EncryptedPrefs.resetForTest()
        val reopened = EncryptedPrefs.openWithOpener(context, storeName, plainName, failingOpener)
        assertEquals("fallback_cookie", reopened.getString("cookie", null))
    }

    @Test
    fun encryptedStoreUnavailableThenAvailable_migratesPlainEntriesAndClearsPlainStore() {
        val storeName = "test_recovery_store"
        val plainName = "test_recovery_store_plain"
        val encBackingName = "${storeName}_enc_backing"

        // 1. Simulate launch where encrypted store is unavailable; credentials save to plainName.
        val failingOpener = EncryptedPrefs.StoreOpener { _, _ ->
            throw KeyStoreException("Temporary Keystore failure")
        }
        val fallbackPrefs = EncryptedPrefs.openWithOpener(context, storeName, plainName, failingOpener)
        assertTrue(
            fallbackPrefs.edit()
                .putString("cookie", "migrated_cookie_xyz")
                .putString("discord_token", "discord_secret")
                .putBoolean("signed_in", true)
                .putInt("active_index", 2)
                .putLong("updated_at", 99_887_766L)
                .putFloat("gain", 0.75f)
                .putStringSet("profiles", mutableSetOf("personal", "brand"))
                .commit(),
        )

        // Ensure encrypted backing is currently empty before recovery.
        val encBefore = context.getSharedPreferences(encBackingName, Context.MODE_PRIVATE)
        assertNull(encBefore.getString("cookie", null))

        // 2. Simulate subsequent launch/update where encrypted store recovers cleanly.
        EncryptedPrefs.resetForTest()
        val workingOpener = EncryptedPrefs.StoreOpener { ctx, name ->
            ctx.getSharedPreferences("${name}_enc_backing", Context.MODE_PRIVATE)
        }
        val encryptedPrefs = EncryptedPrefs.openWithOpener(context, storeName, plainName, workingOpener)

        // All fallback entries are now available in the encrypted store without re-login.
        assertEquals("migrated_cookie_xyz", encryptedPrefs.getString("cookie", null))
        assertEquals("discord_secret", encryptedPrefs.getString("discord_token", null))
        assertTrue(encryptedPrefs.getBoolean("signed_in", false))
        assertEquals(2, encryptedPrefs.getInt("active_index", -1))
        assertEquals(99_887_766L, encryptedPrefs.getLong("updated_at", -1L))
        assertEquals(0.75f, encryptedPrefs.getFloat("gain", 0f), 0.0001f)
        assertEquals(setOf("personal", "brand"), encryptedPrefs.getStringSet("profiles", null))

        // Plaintext fallback store is cleared after successful commit to encrypted store.
        val plainAfter = context.getSharedPreferences(plainName, Context.MODE_PRIVATE).all
        assertTrue("Plain fallback store should be cleared after migration", plainAfter.isEmpty())

        // Subsequent reopens continue reading everything from the encrypted store cleanly.
        EncryptedPrefs.resetForTest()
        val reopenedEncrypted = EncryptedPrefs.openWithOpener(context, storeName, plainName, workingOpener)
        assertEquals("migrated_cookie_xyz", reopenedEncrypted.getString("cookie", null))
        assertEquals("discord_secret", reopenedEncrypted.getString("discord_token", null))
    }
}
