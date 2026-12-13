package ru.mesh.expressive.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitViewController
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIViewController
import ru.mesh.expressive.ui.theme.LocalIsDarkTheme
import ru.mesh.expressive.ui.theme.LocalVisualStyle
import ru.mesh.expressive.ui.theme.VISUAL_STYLE_MONOCHROME
import ru.mesh.expressive.ui.viewmodel.MainTab

@OptIn(ExperimentalForeignApi::class)
interface IOSDockFactory {
    val supportsLiquidGlass: Boolean
    fun makeDock(): UIViewController
    fun updateDock(controller: UIViewController, state: IOSDockState, actions: IOSDockActions)
}

class IOSDockState(
    private val tabModels: List<IOSDockTab>,
    val selectedId: String,
    val showsSearch: Boolean,
    val liquidGlass: Boolean,
    val darkTheme: Boolean,
    val monochrome: Boolean,
    val opacity: Float,
    /** App background as ARGB: painted INSIDE the dock view (the interop hole shows the window colour). */
    val backgroundArgb: Int
):
    Any() {
    val tabCount: Int get() = tabModels.size

    fun tabId(index: Int): String = tabModels[index].id
    fun tabTitle(index: Int): String = tabModels[index].title
    fun tabSymbol(index: Int): String = tabModels[index].symbol
}

class IOSDockTab(val id: String, val title: String, val symbol: String)

interface IOSDockActions {
    fun selectTab(id: String)
    fun openSearch()
}

internal class IOSNativeDock(private val factory: IOSDockFactory) : NativeDock {
    override val supportsLiquidGlass get() = factory.supportsLiquidGlass

    @OptIn(ExperimentalForeignApi::class, ExperimentalComposeUiApi::class)
    @Composable
    override fun Content(
        tabs: List<MainTab>,
        currentTab: MainTab,
        liquidGlass: Boolean,
        opacity: Float,
        onTabSelected: (MainTab) -> Unit,
        onSearchClick: (() -> Unit)?,
        modifier: Modifier
    ) {
        val tabModels = remember(tabs) {
            tabs.map { tab -> IOSDockTab(tab.name, mainTabMeta(tab).third, tab.systemSymbol()) }
        }
        val latestTabs = rememberUpdatedState(tabs)
        val onSelect = rememberUpdatedState(onTabSelected)
        val onSearch = rememberUpdatedState(onSearchClick)
        val actions = remember {
            object : IOSDockActions {
                override fun selectTab(id: String) {
                    latestTabs.value.firstOrNull { it.name == id }?.let(onSelect.value)
                }

                override fun openSearch() {
                    onSearch.value?.invoke()
                }
            }
        }
        val state = IOSDockState(
            tabModels, currentTab.name, onSearchClick != null, liquidGlass,
            LocalIsDarkTheme.current, LocalVisualStyle.current == VISUAL_STYLE_MONOCHROME, opacity,
            MaterialTheme.colorScheme.background.toArgb()
        )

        UIKitViewController(
            factory = factory::makeDock,
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .height(64.dp),
            update = { factory.updateDock(it, state, actions) },
            properties = UIKitInteropProperties(
                interactionMode = UIKitInteropInteractionMode.NonCooperative,
                isNativeAccessibilityEnabled = true
            )
        )
    }
}

private fun MainTab.systemSymbol(): String = when (this) {
    MainTab.DASHBOARD -> "house"
    MainTab.SCHEDULE -> "calendar"
    MainTab.HOMEWORK -> "doc.text"
    MainTab.MARKS -> "chart.bar"
    MainTab.EXAMS -> "graduationcap"
    MainTab.GIFTS -> "gift"
    MainTab.RATING -> "star"
    MainTab.CLASSMATES -> "person.3"
    MainTab.CIRCLES -> "safari"
    MainTab.SOFT_SKILLS -> "lightbulb"
    MainTab.WORKBOOK -> "book"
    MainTab.ATTENDANCE -> "checkmark.circle"
    MainTab.MEALS -> "fork.knife"
    MainTab.MOSKVENOK, MainTab.STUDENT_CARD -> "person.crop.rectangle"
    MainTab.PORTFOLIO -> "folder"
    MainTab.GRADEBOOK -> "book.closed"
    MainTab.EVENTS_FEED -> "bell"
    MainTab.SETTINGS -> "gearshape"
    MainTab.AUTH -> "person.crop.circle"
}
