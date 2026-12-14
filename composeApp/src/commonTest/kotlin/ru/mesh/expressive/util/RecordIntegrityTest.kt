package ru.mesh.expressive.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import ru.mesh.expressive.data.model.GovExamItem
import ru.mesh.expressive.data.remote.EmiasMedicalRecommendationDTO
import ru.mesh.expressive.data.remote.EpguMarketplaceExtLinkRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordIntegrityTest {
    @Test fun noThresholdIsNotAPassOrAFailure() {
        val result = GovExamItem(normalizedMarkValue = "72")
        assertNull(result.passed)
        assertNull(result.copy(normalizedMarkValue = "3").passed)
        assertNull(result.copy(positiveResultThreshold = 50, normalizedMarkValue = "").passed)
        assertEquals(true, result.copy(positiveResultThreshold = 72).passed)
        assertEquals(false, result.copy(positiveResultThreshold = 73).passed)
    }

    @Test fun onlyExplicitCreditResultsAreClassified() {
        val credit = GovExamItem(isCredit = true)
        assertNull(credit.passed)
        assertEquals(true, credit.copy(normalizedMarkValue = "1").passed)
        assertEquals(false, credit.copy(normalizedMarkValue = "0").passed)
    }

    @Test fun missingTypeDoesNotTurnIntoIllness() {
        val event = Json.decodeFromString(EmiasMedicalRecommendationDTO.serializer(), """{"date":"2026-09-01"}""")
        assertTrue(emiasEvents(listOf(event), "2026-09-01", "2026-09-30").isEmpty())
    }

    @Test fun onlyAdjacentConfirmedDaysAreGroupedAndNoDetailsAreInvented() {
        fun day(d: String, kind: String = "SICK") = EmiasMedicalRecommendationDTO(date = d, type = kind)
        val result = emiasEvents(
            listOf(day("2026-08-31"), day("2026-09-03"), day("2026-09-02"), day("2026-09-03"),
                day("2026-09-05"), day("2026-09-06", "EXEMPT"), day("2026-09-19"), day("not a date")),
            "2026-09-01", "2026-09-10"
        )
        assertEquals(listOf("EXEMPT", "SICK", "SICK"), result.map { it.recommendationType })
        assertEquals(listOf("2026-09-06", "2026-09-05", "2026-09-02"), result.map { it.startDate })
        assertEquals("2026-09-03", result.last().endDate)
        assertTrue(result.all { it.clinicName.isEmpty() && it.diagnosis.isEmpty() &&
            it.certificateNumber.isEmpty() && it.status.isEmpty() && it.physicalCultureExemptionUntil.isEmpty() })
    }

    @Test fun externalMaterialDoesNotAssumeConsent() {
        val request = EpguMarketplaceExtLinkRequest(mdmId = "", externalLink = "")
        val json = Json { encodeDefaults = true }
        val body = json.encodeToString(EpguMarketplaceExtLinkRequest.serializer(), request)
        assertTrue("has_agreement" !in body)
    }

    @Test fun switchingProfilesDoesNotAllowAnOldResponseToReplaceTheNewState() = runBlocking {
        val refresh = ProfileRefresh()
        val oldResponse = CompletableDeferred<Unit>()
        val states = mutableListOf<String>()
        val reader = launch {
            refresh.read {
                oldResponse.await()
                states.add("old response")
            }
        }
        yield()
        val switch = launch {
            refresh.change { states.clear(); states.add("new pupil"); true }
        }
        yield()
        oldResponse.complete(Unit)
        reader.join()
        switch.join()
        assertEquals(listOf("new pupil"), states)
    }

    @Test fun logoutCancelsAnActiveRefresh() = runBlocking {
        val refresh = ProfileRefresh()
        val pending = CompletableDeferred<Unit>()
        var published = false
        val reader = launch { refresh.read { pending.await(); published = true } }
        yield()
        refresh.invalidate()
        pending.complete(Unit)
        reader.join()
        assertEquals(false, published)
        assertTrue(refresh.change { true })
    }
    @Test fun missingLessonCountsDoNotBecomeSixOrAnAttendancePercentage() {
        val day = ru.mesh.expressive.data.remote.AttendanceDayItemDTO(date = "2025-10-21", reasonId = 1)
        val lesson = ru.mesh.expressive.data.remote.AttendanceLessonItemDTO()
        val result = confirmedAbsences(listOf(
            day, day, day.copy(date = "2025-10-23", lessons = listOf(lesson)),
            day.copy(date = "2025-10-20", lessons = listOf(lesson, lesson.copy(reasonId = 4)))
        ), kotlinx.datetime.LocalDate.parse("2025-10-22"))
        assertEquals(2, result.totalAbsenceLessons)
        assertEquals(1, result.absenceDaysWithoutLessonCount)
        assertEquals(1, result.excusedAbsences)
        assertEquals(1, result.unexcusedAbsences)
        assertEquals(1, result.illnessAbsences)
        assertNull(result.percentage)
        assertNull(result.attendedLessons)
    }

    @Test fun epguCountsLessonsNotDaysAndDoesNotIncludeFutureClasses() {
        val example = ru.mesh.expressive.data.remote.EpguLessonDto(
            skippingId = "example", startDatetime = "2020-11-11T11:00:00", typeValue = 1
        )
        val stats = ru.mesh.expressive.data.repository.GosuslugiMapper.mapAttendance(
            listOf(example, example.copy(typeValue = 2), example.copy(typeValue = 3),
                example.copy(startDatetime = "2999-11-11T11:00:00"))
        )
        assertEquals(3, stats.totalAbsenceLessons)
        assertEquals(2, stats.excusedAbsences)
        assertEquals(1, stats.unexcusedAbsences)
    }
}
