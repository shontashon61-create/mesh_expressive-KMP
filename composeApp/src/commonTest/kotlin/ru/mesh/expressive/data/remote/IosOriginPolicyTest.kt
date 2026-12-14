package ru.mesh.expressive.data.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosOriginPolicyTest {
    @Test
    fun acceptsOnlyExplicitUnambiguousHttps() {
        assertEquals("service.example", IosOriginPolicy.host("https://SERVICE.example:443/a?b=c"))
        for (invalid in listOf(
            "service.example", "http://service.example", "https://service.example:8443",
            "https://service.example:", "https://service.example.", "https://service..example",
            "https://name@service.example", "https://service.example/a b", "https://service.example\\path"
        )) assertNull(IosOriginPolicy.host(invalid))
    }

    @Test
    fun pinsDestinationAcrossHops() {
        val expected = "service.example"
        assertEquals(expected, IosOriginPolicy.checkTarget("https://service.example/next", expected))
        assertFailsWith<IllegalArgumentException> { IosOriginPolicy.checkTarget("https://other.example/", expected) }
        assertFailsWith<IllegalArgumentException> { IosOriginPolicy.checkTarget("https://service.example/", null) }
        assertFailsWith<IllegalArgumentException> { IosOriginPolicy.checkTarget("http://service.example/", expected) }
    }

    @Test
    fun aiBaseAcceptsAnApiPathButNotAnEmbeddedUrlOrQuery() {
        assertTrue(IosOriginPolicy.isAiBase("https://model.example/v1"))
        assertFalse(IosOriginPolicy.isAiBase("http://model.example/v1"))
        assertFalse(IosOriginPolicy.isAiBase("url = https://model.example"))
        assertFalse(IosOriginPolicy.isAiBase("https://model.example/v1?query=value"))
        assertFalse(IosOriginPolicy.isAiBase("https://model.example/v1#part"))
    }

    @Test
    fun arbitraryConfigurationCannotGrantSchoolTrust() {
        val supplied = RegionRegistry.MOSCOW.copy(apiSchoolUrl = "https://service.example")
        assertNull(IosOriginPolicy.loginHost(supplied))
        assertTrue(IosOriginPolicy.webHosts(supplied).isEmpty())
        assertFalse(IosOriginPolicy.permitsService(supplied, "service.example"))
    }

    @Test
    fun acceptsBuiltInRegistryWithoutExpandingIt() {
        for (preset in RegionRegistry.PRESET_REGIONS) {
            assertTrue(IosOriginPolicy.permitsService(preset, preset.apiHost))
            assertTrue(IosOriginPolicy.permitsService(preset, preset.portalHost))
            assertTrue(IosOriginPolicy.permitsService(preset, requireNotNull(IosOriginPolicy.loginHost(preset))))
            assertFalse(IosOriginPolicy.permitsService(preset, "other.example"))
        }
    }
}
