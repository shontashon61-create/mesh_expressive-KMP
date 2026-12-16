package ru.mesh.expressive.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserUriTest {
    @Test fun onlyOrdinaryWebAddressesArePassedToTheDesktopBrowser() {
        assertEquals("https://example.invalid/path?tab=7",
            desktopBrowserUri("https://example.invalid/path?tab=7")?.toASCIIString())
        assertNull(desktopBrowserUri("file:///example/inaccessible"))
        assertNull(desktopBrowserUri("mailto:test@example.invalid"))
        assertNull(desktopBrowserUri("https://"))
        assertNull(desktopBrowserUri("https://user@example.invalid/path"))
        assertNull(desktopBrowserUri("https://example.invalid/has spaces"))
    }
}
