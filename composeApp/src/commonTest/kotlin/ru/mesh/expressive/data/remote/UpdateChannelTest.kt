package ru.mesh.expressive.data.remote

import kotlin.test.*

class UpdateChannelTest {
    @Test fun currentVersionRequiresAReadableRelease() {
        assertNull(parseStableRelease("""{"tag_name":"v3.0.0"}""", "3.0.0"))
        assertNull(parseStableRelease("""{"tag_name":"v2.9.9"}""", "3.0.0"))
        for (invalid in listOf(
            "", "error", "{}", "[]", """{"tag_name":null}""", """{"tag_name":3}""",
            """{"tag_name":"v.bad"}""", """{"tag_name":"3.1.0+"}""",
            """{"tag_name":"v3.1.0","assets":"invalid"}"""
        )) {
            assertFailsWith<UpdateCheckFailure> { parseStableRelease(invalid, "3.0.0") }
        }
        assertFailsWith<UpdateCheckFailure> { parseStableRelease("""{"tag_name":"v3.0.1"}""", "?") }
    }

    @Test fun versionAssetsAndConfiguredChannelStillWork() {
        val update = assertNotNull(parseStableRelease(
            """{"tag_name":"v3.0.1","name":null,"body":null,"assets":[
                {"name":"q.ipa","browser_download_url":"https://example.test/q.ipa"},
                {"name":"q.apk","browser_download_url":"https://example.test/q.apk"},
                {"name":"q.msi","browser_download_url":"https://example.test/q.msi"}]}""", "3.0.0"
        ))
        assertEquals("v3.0.1", update.name)
        assertEquals("", update.body)
        assertEquals("https://example.test/q.ipa", update.iosDownloadUrl)
        assertEquals("https://example.test/q.apk", update.apkDownloadUrl)
        assertEquals("https://example.test/q.msi", update.desktopDownloadUrl)
        assertEquals("https://github.com/$UPDATE_REPOSITORY/releases/latest", update.htmlUrl)
    }
}
