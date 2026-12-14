package ru.mesh.expressive.util

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegionDiagnosticsLogTest {
    @BeforeTest fun setUp() = RegionDiagnosticsLog.clear()
    @AfterTest fun tearDown() = RegionDiagnosticsLog.clear()

    @Test fun exportOnlyContainsDeclaredEventsAndValidStatusCodes() {
        RegionDiagnosticsLog.log(DiagnosticEvent.LOGIN_FAILED, 401)
        RegionDiagnosticsLog.log(DiagnosticEvent.EPGU_MARKS_MAPPED)
        RegionDiagnosticsLog.log(DiagnosticEvent.HTTP_FAILED, 9876543)
        RegionDiagnosticsLog.log(DiagnosticEvent.PROFILE, -1)
        assertEquals(
            "=== MESH Expressive Diagnostics ===\nEvents: 4\n" +
                "LOGIN_FAILED HTTP 401\nEPGU_MARKS_MAPPED\nHTTP_FAILED\nPROFILE\n",
            RegionDiagnosticsLog.dump()
        )
    }

    @Test fun onlyValidHttpStatusesSurvive() {
        listOf(0, 99, 100, 599, 600, Int.MAX_VALUE).forEach {
            RegionDiagnosticsLog.log(DiagnosticEvent.REQUEST, it)
        }
        assertEquals(
            listOf("REQUEST HTTP 100", "REQUEST HTTP 599"),
            RegionDiagnosticsLog.dump().lines().filter { it.startsWith("REQUEST HTTP ") }
        )
    }

    @Test fun oldEntriesAreDiscardedAndSessionResetDropsHistory() {
        RegionDiagnosticsLog.log(DiagnosticEvent.LOGIN_OK)
        repeat(120) { RegionDiagnosticsLog.log(DiagnosticEvent.HOMEWORK, 200) }
        val report = RegionDiagnosticsLog.dump()
        assertFalse(report.contains("LOGIN_OK"))
        assertEquals(120, report.lines().count { it == "HOMEWORK HTTP 200" })
        RegionDiagnosticsLog.clear()
        assertTrue(RegionDiagnosticsLog.dump().endsWith("Events: 0\n"))
        assertFalse(RegionDiagnosticsLog.dump().contains("HOMEWORK"))
    }
}
