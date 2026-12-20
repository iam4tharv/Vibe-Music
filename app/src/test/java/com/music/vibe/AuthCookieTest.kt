package com.music.vibe

import com.music.vibe.auth.AuthStore
import com.music.vibe.auth.isMusicOriginUrl
import com.music.vibe.auth.parseCapturedSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether a captured cookie header actually carries a secret Innertube requests
 * can be signed with, plus URL and `ytcfg` auto-detection rules.
 */
class AuthCookieTest {

    @Test
    fun `plain SAPISID is accepted`() {
        assertTrue(AuthStore.hasApiSid("SID=abc; SAPISID=secret; HSID=def"))
    }

    @Test
    fun `a jar with only the secure forms is accepted`() {
        assertTrue(AuthStore.hasApiSid("SID=abc; __Secure-3PAPISID=secret"))
        assertTrue(AuthStore.hasApiSid("SID=abc; __Secure-1PAPISID=secret"))
    }

    @Test
    fun `leading and trailing whitespace does not hide a cookie`() {
        assertTrue(AuthStore.hasApiSid("SID=abc;SAPISID=secret;HSID=def"))
        assertTrue(AuthStore.hasApiSid("  SAPISID = secret  "))
    }

    @Test
    fun `a jar with no signing secret is rejected`() {
        assertFalse(AuthStore.hasApiSid("SID=abc; HSID=def; SSID=ghi; APISID=jkl"))
        assertFalse(AuthStore.hasApiSid(""))
    }

    @Test
    fun `a present but empty value is rejected`() {
        assertFalse(AuthStore.hasApiSid("SID=abc; SAPISID=; HSID=def"))
    }

    @Test
    fun `the name has to be the whole name`() {
        assertFalse(AuthStore.hasApiSid("APISID=secret"))
        assertFalse(AuthStore.hasApiSid("NOT-SAPISID=secret"))
        assertFalse(AuthStore.hasApiSid("PREF=tz=SAPISID"))
    }

    @Test
    fun `music origin url detection matches only https music youtube com`() {
        assertTrue(isMusicOriginUrl("https://music.youtube.com/"))
        assertTrue(isMusicOriginUrl("https://music.youtube.com/explore?hl=en"))
        assertFalse(isMusicOriginUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F"))
        assertFalse(isMusicOriginUrl("https://music.youtube.com.evil.com/"))
        assertFalse(isMusicOriginUrl("http://music.youtube.com/"))
        assertFalse(isMusicOriginUrl(null))
        assertFalse(isMusicOriginUrl(""))
    }

    @Test
    fun `auto capture parses signed-in ytcfg and cookies`() {
        val rawCfg = """
            {"loggedIn":"true","pageId":"10987654321","dataSyncId":"sync123","authUser":"1","visitorData":"vis1","clientVersion":"1.20260101.01.00"}
        """.trimIndent()
        val session = parseCapturedSession(
            cookies = "SID=abc; __Secure-3PAPISID=secret_sapisid",
            rawConfig = rawCfg,
        )
        assertNotNull(session)
        assertEquals("SID=abc; __Secure-3PAPISID=secret_sapisid", session!!.cookie)
        assertEquals("10987654321", session.pageId)
        assertEquals("10987654321", session.dataSyncId)
        assertEquals("1", session.authUser)
        assertEquals("vis1", session.visitorData)
        assertEquals("1.20260101.01.00", session.clientVersion)
        assertTrue(session.loggedIn)
    }

    @Test
    fun `auto capture waits for loggedIn ytcfg unless fallback is enabled`() {
        val cookies = "SID=abc; SAPISID=secret"
        assertNull(parseCapturedSession(cookies = cookies, rawConfig = "null", allowCookieOnlyFallback = false))
        assertNull(parseCapturedSession(cookies = cookies, rawConfig = """{"loggedIn":"false"}""", allowCookieOnlyFallback = false))

        val fallback = parseCapturedSession(cookies = cookies, rawConfig = "null", allowCookieOnlyFallback = true)
        assertNotNull(fallback)
        assertEquals(cookies, fallback!!.cookie)
        assertTrue(fallback.loggedIn)

        // Missing signing secret never falls back even when allowCookieOnlyFallback is true.
        assertNull(parseCapturedSession(cookies = "SID=abc; HSID=def", rawConfig = "null", allowCookieOnlyFallback = true))
    }
}
