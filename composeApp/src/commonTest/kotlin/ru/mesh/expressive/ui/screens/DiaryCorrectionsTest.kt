package ru.mesh.expressive.ui.screens

import kotlin.test.*
import ru.mesh.expressive.data.model.GovExamItem

class DiaryCorrectionsTest {
    @Test fun manualAddressDoesNotUsePreviousPupilsName() {
        val recipient = giftRecipient(RecipientSelectionMode.MANUAL, " abc123 ", "AB12", "Иван")
        assertEquals("ABC123", recipient.id)
        assertEquals(recipient.id, recipient.name)
        assertTrue(giftRecipient(RecipientSelectionMode.MANUAL, " ", "AB12", "Иван").id.isEmpty())
    }

    @Test fun switchingBackUsesChosenPupilNotManualAddress() {
        for (mode in listOf(RecipientSelectionMode.CLASSMATES, RecipientSelectionMode.SCHOOL)) {
            val recipient = giftRecipient(mode, "ABC123", "AB12", "Иван")
            assertEquals("AB12", recipient.id)
            assertEquals("Иван", recipient.name)
            assertEquals("AB12", giftRecipient(mode, "ABC123", "AB12", "").name)
        }
    }

    @Test fun scoreWithoutThresholdDoesNotPassByDefault() {
        for (score in listOf("0", "1", "5", "70", "нет")) {
            assertNull(GovExamItem(normalizedMarkValue = score).passed)
        }
        assertNull(GovExamItem(formaGia = "Другое", normalizedMarkValue = "1").passed)
    }

    @Test fun respectPublishedThresholdAndWaitForResult() {
        val exam = GovExamItem(positiveResultThreshold = 25)
        assertNull(exam.passed)
        assertEquals(false, exam.copy(normalizedMarkValue = "24").passed)
        assertEquals(true, exam.copy(normalizedMarkValue = "25").passed)
    }

    @Test fun creditNeedsExplicitResult() {
        val exam = GovExamItem(isCredit = true)
        assertNull(exam.passed)
        assertNull(exam.copy(normalizedMarkValue = "2").passed)
        assertEquals(true, exam.copy(normalizedMarkValue = "1").passed)
        assertEquals(false, exam.copy(normalizedMarkValue = "0").passed)
    }
}
