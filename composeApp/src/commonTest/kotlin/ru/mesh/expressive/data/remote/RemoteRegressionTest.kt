package ru.mesh.expressive.data.remote

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteRegressionTest {
    @Test
    fun datamartRequestRoundTripsWithAndWithoutOptionalFields() {
        val serializer = EpguDatamartRequest.serializer()
        val req = EpguDatamartRequest("marks", "123")
        for (request in listOf(req, req.copy(intervalId = "456", hash = "abc"))) {
            assertEquals(request, Json.decodeFromString(serializer, Json.encodeToString(serializer, request)))
        }
        assertEquals(req, Json.decodeFromString(serializer,
            """{"obj_type":"marks","student_id":"123","interval_id":null,"hash":null}"""))
        assertFailsWith<SerializationException> { Json.decodeFromString(serializer, "[]") }
    }

    @Test
    fun onlyWindowsInstallersQualifyForDesktopInstallation() {
        val packages = listOf("darwin.zip", "mesh-windows.zip", "mesh.deb", "mesh.AppImage").map {
            it to "https://example.test/$it"
        }
        assertNull(desktopInstallerUrl(packages))
        val exe = "app.exe" to "https://example.test/app.exe"
        val msi = "app.MSI" to "https://example.test/app.MSI?x=1"
        assertEquals(exe.second, desktopInstallerUrl(packages + exe))
        assertEquals(msi.second, desktopInstallerUrl(packages + exe + msi))
    }

    @Test
    fun comparesVersionComponentsWithoutShiftingSuffixes() {
        assertTrue(isNewerRelease("v3.0.1+build.2", "3.0.0"))
        assertTrue(isNewerRelease("3.0.1", "3.0.1-rc.2"))
        assertTrue(isNewerRelease("3.0.1-rc.10", "3.0.1-rc.2"))
        assertFalse(isNewerRelease("3.0.1-rc.10", "3.0.1"))
        assertFalse(isNewerRelease("3.0.0+build.99", "3.0"))
        assertFalse(isNewerRelease("v3.bad.10", "3.0.0"))
    }
}
