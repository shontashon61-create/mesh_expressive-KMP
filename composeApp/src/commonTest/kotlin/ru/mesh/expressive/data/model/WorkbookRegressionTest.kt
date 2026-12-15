package ru.mesh.expressive.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkbookRegressionTest {
    @Test fun activeLessonsExcludeSchedulePositionsWithNoServerId() {
        val noId = LessonScheduleItem(id = "ev_4_2026-12-10", beginUtcMs = 100L, endUtcMs = 200L)
        val items = listOf(noId, noId.copy(id = "0"), noId.copy(id = "ev_75"), noId.copy(id = "83"))
        assertEquals(listOf(75L, 83L), WorkbookTimeUtils.selectActiveLessons(items, 150L).map { it.lessonScheduleItemId })
    }

    @Test fun singleArchivedPhotoDoesNotHideTheRestOfTheWork() {
        val archived = WorkbookFileDto(fileUuid = "old", isArchived = true)
        val current = WorkbookFileDto(fileUuid = "new")
        val dto = WorkbookWorkDetailDto(workFiles = listOf(archived, current), taskFiles = listOf(current))
        val detail = WorkbookDataMapper.mapWorkDetail(dto)
        assertFalse(detail.isArchived)
        assertEquals("new", detail.taskFiles.single().fileUuid)
        assertEquals("new", detail.workFiles.single().fileUuid)
        assertTrue(WorkbookDataMapper.mapWorkDetail(WorkbookWorkDetailDto(workFiles = listOf(archived))).isArchived)
        assertFalse(WorkbookDataMapper.mapWorkDetail(WorkbookWorkDetailDto()).isArchived)
    }

    @Test fun malformedPointDateDoesNotCreateAnUnconfirmedTwo() {
        val mark = MarkItem(value = 0, rawValue = ".", isPoint = true, pointDate = "0000-00-00", scale = GradeScale.FIVE)
        assertFalse(mark.isPointExpired)
        assertEquals(MarkCount.PendingPoint, MarkScale.classify(mark))
        assertEquals(MarkCount.Counted(2), MarkScale.classify(mark.copy(pointDate = "2020-03-01T10:00:00")))
    }
}
