package ru.mesh.expressive.ui.screens

import kotlinx.datetime.Instant
import ru.mesh.expressive.data.model.MealMenuItem
import ru.mesh.expressive.data.model.PersonSearchItem
import ru.mesh.expressive.data.model.ProfileRewardItem
import ru.mesh.expressive.data.remote.AttestationMarkDTO
import ru.mesh.expressive.data.remote.AttestationSemesterDTO
import ru.mesh.expressive.data.remote.StudentCardQrDTO
import ru.mesh.expressive.data.repository.MoskvenokSnapshot
import ru.mesh.expressive.data.repository.remainingMillis
import ru.mesh.expressive.data.repository.remainingSeconds
import ru.mesh.expressive.data.repository.withExpiryAtReceipt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecondaryScreensRegressionTest {
    @Test
    fun gradebookSeparatesYearsAndDoesNotUseAnUnrelatedSemester() {
        val category = GradebookCategory.PRACTICE
        assertNotEquals(category.keyForYear(null), category.keyForYear(12))
        assertNotEquals(category.keyForYear(12), category.keyForYear(13))
        assertNotEquals(category.keyForYear(12), GradebookCategory.COURSE_WORK.keyForYear(12))
        val semesters = listOf(AttestationSemesterDTO(academicYearId = 12))
        assertEquals(semesters, semesters.forGradebookYear(12))
        assertTrue(semesters.forGradebookYear(13).isEmpty())
    }

    @Test
    fun missingPassFailResultIsNotInterpretedAsFailure() {
        val pending = AttestationMarkDTO(gradeSystemType = "approve")
        assertEquals("Не выставлена", formatAttestationMark(pending).fullText)
        assertTrue(formatAttestationMark(pending.copy(value = 0)).isDebt)
        assertTrue(formatAttestationMark(pending.copy(value = 1)).isPositive)
    }

    @Test
    fun ttlOnlyExpiresOnceEvenOnReopening() {
        val now = Instant.fromEpochSeconds(1_000)
        val raw = StudentCardQrDTO(ttlSeconds = 60)
        val stamped = raw.withExpiryAtReceipt(now)
        assertEquals(0, raw.remainingSeconds(now))
        assertEquals(60, stamped.remainingSeconds(now))
        assertEquals(10, stamped.remainingSeconds(Instant.fromEpochSeconds(1_050)))
        assertEquals(0, stamped.remainingSeconds(Instant.fromEpochSeconds(1_060)))
        assertEquals(stamped, stamped.withExpiryAtReceipt(Instant.fromEpochSeconds(1_080)))
    }

    @Test
    fun absoluteExpiryOverridesRelativeLifetimeAndDoesNotOverflow() {
        val now = Instant.fromEpochSeconds(100)
        val raw = StudentCardQrDTO(ttlSeconds = 50, expiresAt = Instant.fromEpochSeconds(95).toString())
        assertEquals(0, raw.withExpiryAtReceipt(now).remainingSeconds(now))
        assertEquals(Int.MAX_VALUE, raw.copy(expiresAt = "2100-01-01T00:00:00Z").remainingSeconds(now))
    }

    @Test
    fun moskvenokTimerIsAnchoredToReceiptNotScreenEntry() {
        val snapshot = MoskvenokSnapshot(validTimeMs = 30_000, receivedAtMs = 100_000)
        assertEquals(30_000, snapshot.remainingMillis(100_000))
        assertEquals(1_000, snapshot.remainingMillis(129_000))
        assertEquals(0, snapshot.remainingMillis(131_000))
    }

    @Test
    fun neverLabelYesterdaysDishesAsToday() {
        val previous = MealMenuItem(date = "2026-03-10", title = "Завтрак")
        val today = MealMenuItem(date = "2026-03-11", title = "Обед")
        assertTrue(listOf(previous).menuForDay(today.date).isEmpty())
        assertEquals(listOf(today), listOf(previous, today).menuForDay(today.date))
    }

    @Test
    fun privateFeedHidesSenderEvenWhenPresentInLocalData() {
        val sender = PersonSearchItem(id = 1, firstName = "А")
        val recipient = PersonSearchItem(id = 2, firstName = "Б")
        val gift = ProfileRewardItem(sendingMode = "PRIVATE", from = sender, to = recipient)
        assertNull(gift.forGiftDisplay().from)
        assertEquals(recipient, gift.forGiftDisplay().to)
        assertEquals(sender, gift.copy(sendingMode = "PUBLIC").forGiftDisplay().from)
    }

    @Test
    fun unrelatedNamesDoNotOverrideConflictingProfileIds() {
        val person = PersonSearchItem(id = 1, gamificationId = "ABC")
        assertFalse(person.matchesGiftOwner(2, "ABC"))
        assertTrue(person.matchesGiftOwner(1, null))
        assertTrue(person.copy(id = 0).matchesGiftOwner(2, "abc"))
        assertFalse(null.matchesGiftOwner(2, null))
    }

    @Test
    fun priceCategoriesCoverEachPriceExactlyOnce() {
        val filters = GiftFilterCategory.entries.filterNot { it == GiftFilterCategory.ALL }
        for (price in listOf(1, 50, 51, 99, 100, 200, 201, 249, 250)) {
            assertEquals(1, filters.count { it.includes(price) })
        }
    }

    @Test
    fun missingXpLevelCannotFeedNanToTheRenderer() {
        assertEquals(0f, levelProgress(0, 0))
        assertEquals(0.5f, levelProgress(500, 1000))
        assertEquals(1f, levelProgress(1200, 1000))
    }
}
