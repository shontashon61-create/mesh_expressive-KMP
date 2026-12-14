package ru.mesh.expressive.util

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLogTest {
    @BeforeTest
    fun setUp() = AppLog.clear()

    @AfterTest
    fun tearDown() = AppLog.clear()

    @Test
    fun recordsOnlyCallSiteAndExceptionType() {
        val cause = IllegalArgumentException("private request data")
        AppLog.w("Repo.fetch", IllegalStateException("raw credential xyz", cause))
        val line = AppLog.entries.single()
        assertTrue(line.endsWith("[Repo.fetch] IllegalStateException"), line)
        assertFalse(line.contains("raw credential") || line.contains("private request"), line)
    }

    @Test
    fun cancellationIsRethrownAndNotRecorded() {
        assertFailsWith<CancellationException> {
            AppLog.w("Repo.fetch", CancellationException("stop"))
        }
        assertTrue(AppLog.entries.isEmpty())
    }

    @Test
    fun keepsOnlyLastEntries() {
        repeat(AppLog.MAX_ENTRIES + 15) { AppLog.record("T", "line $it", time = "00:00:00") }
        assertEquals(AppLog.MAX_ENTRIES, AppLog.entries.size)
        assertTrue(AppLog.entries.first().endsWith("line 15"))
        assertTrue(AppLog.entries.last().endsWith("line ${AppLog.MAX_ENTRIES + 14}"))
    }

    @Test
    fun redactsBearerJwtAndKeyValueSecrets() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.c2lnbmF0dXJl"
        val text = "Authorization: Bearer abc.def auth_token=secret123 aupd_token: \"xyz\" cookie=sid=1 jwt $jwt"
        val redacted = AppLog.redact(text)
        assertFalse(redacted.contains("abc.def"), redacted)
        assertFalse(redacted.contains("secret123"), redacted)
        assertFalse(redacted.contains("xyz"), redacted)
        assertFalse(redacted.contains("sid=1"), redacted)
        assertFalse(redacted.contains("eyJ"), redacted)
    }

    @Test
    fun redactsOauthCodeAndLongOpaqueValuesButKeepsReadableText() {
        val text = "GET /oauth/callback?code=AbC123&state=qwe -> 401 Unauthorized id 0123456789abcdef0123456789abcdef"
        val redacted = AppLog.redact(text)
        assertFalse(redacted.contains("AbC123"), redacted)
        assertFalse(redacted.contains("qwe"), redacted)
        assertFalse(redacted.contains("0123456789abcdef0123456789abcdef"), redacted)
        assertTrue(redacted.contains("/oauth/callback"), redacted)
        assertTrue(redacted.contains("401 Unauthorized"), redacted)
    }

    @Test
    fun storedLineIsSingleLineAndRedacted() {
        AppLog.w("Auth", RuntimeException("bad\nresponse token=topsecret"))
        val line = AppLog.entries.single()
        assertFalse(line.contains("\n"))
        assertFalse(line.contains("topsecret"), line)
    }
}
