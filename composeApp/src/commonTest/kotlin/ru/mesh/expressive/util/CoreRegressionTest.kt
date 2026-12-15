package ru.mesh.expressive.util

import kotlinx.datetime.LocalDate
import ru.mesh.expressive.core.SoftSkillsPeriods
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.data.model.SoftSkillsAcademicYear
import kotlin.test.Test
import kotlin.test.assertEquals

class CoreRegressionTest {
    @Test fun markHistoryUsesInstantsAndFallsBackOnMalformedCreationTime() {
        val early = MarkItem(id = "3", createdAt = "2026-10-10T12:05:00+03:00")
        val later = MarkItem(id = "2", createdAt = "2026-10-10T09:10:00Z")
        val latest = MarkItem(id = "1", createdAt = "2026-10-10T09:10:00.500Z")
        val old = MarkItem(id = "4", createdAt = "unknown", date = "2026-10-08")
        assertEquals(listOf(latest, later, early, old), MarkHistoryOrdering.newestFirst(listOf(early, later, old, latest)))
    }

    @Test fun expiredFlagDoesNotOverrideDatesWhenStartMissing() {
        val years = listOf(
            SoftSkillsAcademicYear(1, "2024/25", endDate = "2025-08-31", isCurrent = true),
            SoftSkillsAcademicYear(2, "2025/26", beginDate = "2025-09-01", endDate = "2026-08-31")
        )
        val date = LocalDate(2025, 12, 1)
        assertEquals(2L, SoftSkillsPeriods.selectAcademicYearId(years, today = date))
        assertEquals(1L, SoftSkillsPeriods.selectAcademicYearId(years, requestedId = 1L, today = date))
    }

    @Test fun mixedCaseSchemesAndEmbeddedUrlsStayClickable() {
        val input = "См. HTTPS://Example.com/ABC, hTtP://example.org и www.example.org/a/https://other.ru"
        val links = LinkUtils.extractLinks(input)
        assertEquals(listOf("HTTPS://Example.com/ABC", "hTtP://example.org", "www.example.org/a/https://other.ru"),
            links.map { input.substring(it.start, it.end) })
    }
}
