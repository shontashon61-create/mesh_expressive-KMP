package ru.mesh.expressive.ui.viewmodel

import ru.mesh.expressive.data.remote.RegionConfig

/** A change of region filters the current navigation, not the user's saved order. */
internal data class TabAvailability(val college: Boolean, val gosuslugi: Boolean) {
    constructor(region: RegionConfig) : this(region.isCollege, region.isGosuslugiProvider)

    fun supports(tab: MainTab) = when (tab) {
        MainTab.GRADEBOOK, MainTab.STUDENT_CARD -> college
        MainTab.CIRCLES, MainTab.SOFT_SKILLS, MainTab.WORKBOOK, MainTab.EVENTS_FEED -> !gosuslugi
        else -> true
    }

    fun dockItems(tabs: List<MainTab> = MainTab.entries) =
        tabs.filter { it != MainTab.AUTH && supports(it) }

    fun visibleDock(saved: List<MainTab>) = dockItems(saved).takeIf { it.size >= 2 } ?: DEFAULT_DOCK_TABS

    companion object {
        val DEFAULT_DOCK_TABS = listOf(MainTab.DASHBOARD, MainTab.SCHEDULE, MainTab.HOMEWORK, MainTab.MARKS)
        val DRAWER_TABS = listOf(
            MainTab.STUDENT_CARD, MainTab.GRADEBOOK,
            MainTab.MEALS, MainTab.MOSKVENOK, MainTab.ATTENDANCE, MainTab.CLASSMATES,
            MainTab.CIRCLES, MainTab.SOFT_SKILLS, MainTab.WORKBOOK,
            MainTab.PORTFOLIO, MainTab.GIFTS, MainTab.TOURNAMENTS, MainTab.RATING, MainTab.SETTINGS
        )
    }
}
