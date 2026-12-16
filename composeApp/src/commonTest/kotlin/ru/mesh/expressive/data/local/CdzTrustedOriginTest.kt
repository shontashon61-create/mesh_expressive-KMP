package ru.mesh.expressive.data.local

import ru.mesh.expressive.data.repository.CdzFizikonClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CdzTrustedOriginTest {
    @Test
    fun onlyExistingHttpsServicesCanBeClassifiedForPrivateRequests() {
        assertEquals(CdzTrustedOrigin.SCHOOL, fizikonLaunchOrigin("https://SCHOOL.MOS.RU:443/api/launcher/v1/launch"))
        assertEquals(CdzTrustedOrigin.TEXTBOOK, fizikonLaunchOrigin("https://uchebnik.mos.ru/cms/materials/fixture"))
        assertEquals(CdzTrustedOrigin.PHYSICON_PLAYER, fizikonPlayerOrigin("https://mes-physicon.mos.ru/course"))
        assertEquals(CdzTrustedOrigin.LOGIN, cdzBootstrapOrigin("https://login.mos.ru/sign-in"))
        assertEquals(CdzTrustedOrigin.MOS_ID, cdzBootstrapOrigin("https://id.mos.ru/sign-in"))
        for (invalid in listOf(
            "http://school.mos.ru/", "https://school.mos.ru:444/", "https://school.mos.ru.example.invalid/",
            "https://example.invalid/path?name=school.mos.ru", "https://other.invalid@school.mos.ru/",
            "//school.mos.ru/", "https://school.mos.ru./",
        )) {
            assertNull(CdzTrustedOrigin.of(invalid))
            assertNull(cdzBootstrapOrigin(invalid))
            assertNull(fizikonLaunchOrigin(invalid))
            assertNull(fizikonPlayerOrigin(invalid))
        }
        assertNull(cdzBootstrapOrigin("https://mes-physicon.mos.ru/"))
        assertNull(fizikonLaunchOrigin("https://login.mos.ru/"))
        assertNull(fizikonPlayerOrigin("https://appmes.oblakoz.ru/api/"))
        assertEquals("https://appmes.oblakoz.ru/api/", fizikonResultsUrl("https://appmes.oblakoz.ru/api/"))
        assertNull(fizikonResultsUrl("https://example.invalid/api/"))
    }

    @Test
    fun legacySecretsAreNotCopiedIntoAnotherOriginsRequest() {
        val fixtures = mapOf(
            "aet" to "school-fixture", "auth_token" to "school-fallback",
            "LTpaToken2" to "identity-fixture", "Session-Eom-Profile" to "eom-fixture",
            "aupd_token" to "textbook-fixture", "legacy-unknown" to "unknown-fixture",
        )
        assertEquals(setOf("aet", "auth_token"), CdzTrustedOrigin.SCHOOL.legacyCookies(fixtures).keys)
        assertEquals(setOf("LTpaToken2"), CdzTrustedOrigin.LOGIN.legacyCookies(fixtures).keys)
        assertEquals(setOf("Session-Eom-Profile", "aupd_token"), CdzTrustedOrigin.TEXTBOOK.legacyCookies(fixtures).keys)
        assertTrue(CdzTrustedOrigin.MOS_ID.legacyCookies(fixtures).isEmpty())
        assertTrue(CdzTrustedOrigin.PHYSICON_PLAYER.legacyCookies(fixtures).isEmpty())
        assertTrue(CdzTrustedOrigin.PHYSICON_RESULTS.legacyCookies(fixtures).isEmpty())
    }

    @Test
    fun foreignUrlsFallBackToExistingBrowserPath() {
        assertTrue(CdzFizikonClient.isFizikonUrl("https://mes-physicon.mos.ru/course"))
        assertFalse(CdzFizikonClient.isFizikonUrl("https://example.invalid/fizikon"))
        assertFalse(CdzFizikonClient.isFizikonUrl("https://example.invalid/?ref=https://mes-physicon.mos.ru/course"))
        assertTrue(CdzSessionBootstrap.isUchebnikAuth("https://uchebnik.mos.ru/authenticate?code=example"))
        assertFalse(CdzSessionBootstrap.isUchebnikAuth("http://uchebnik.mos.ru/authenticate?code=example"))
    }
}
