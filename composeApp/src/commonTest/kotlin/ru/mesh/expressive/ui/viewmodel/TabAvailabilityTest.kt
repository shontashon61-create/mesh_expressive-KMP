package ru.mesh.expressive.ui.viewmodel

import ru.mesh.expressive.ui.components.buildAllDrawerTabs
import kotlin.test.*

class TabAvailabilityTest {
    @Test fun editorsAndNavigationRespectTheSameRegion() {
        val epgu = TabAvailability(college = false, gosuslugi = true)
        val school = TabAvailability(college = false, gosuslugi = false)
        val college = TabAvailability(college = true, gosuslugi = false)
        val saved = listOf(MainTab.CIRCLES, MainTab.HOMEWORK, MainTab.SCHEDULE, MainTab.WORKBOOK)
        assertEquals(listOf(MainTab.HOMEWORK, MainTab.SCHEDULE), epgu.visibleDock(saved))
        assertEquals(saved, school.visibleDock(saved))
        assertEquals(TabAvailability.DEFAULT_DOCK_TABS, epgu.visibleDock(saved.take(2)))
        assertFalse(MainTab.EVENTS_FEED in epgu.dockItems())
        for (rules in listOf(epgu, school, college)) {
            val drawer = buildAllDrawerTabs(rules.college, rules.gosuslugi)
            assertFalse(MainTab.AUTH in rules.dockItems())
            assertTrue(drawer.all { it in rules.dockItems() })
            assertEquals(!rules.gosuslugi, MainTab.CIRCLES in drawer)
            assertEquals(rules.college, MainTab.STUDENT_CARD in drawer)
            assertEquals(rules.college, MainTab.GRADEBOOK in rules.dockItems())
            assertTrue(MainTab.TOURNAMENTS in drawer)
        }
    }
}
