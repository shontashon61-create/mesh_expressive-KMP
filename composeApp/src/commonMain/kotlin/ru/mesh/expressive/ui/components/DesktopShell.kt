package ru.mesh.expressive.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage
import org.jetbrains.compose.ui.tooling.preview.Preview
import ru.mesh.expressive.data.model.StudentProfile
import ru.mesh.expressive.ui.platform.formatDecimal
import ru.mesh.expressive.ui.theme.MeshExpressiveTheme
import ru.mesh.expressive.ui.theme.PillShape
import ru.mesh.expressive.ui.viewmodel.MainTab

data class DesktopNavEntry(
    val tab: MainTab,
    val label: String,
    val shortLabel: String,
    val icon: ImageVector
)

@Composable
fun DesktopNavigationRail(
    currentTab: MainTab,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    profile: StudentProfile,
    activeGpa: Double,
    primaryEntries: List<DesktopNavEntry>,
    collegeEntries: List<DesktopNavEntry>,
    schoolEntries: List<DesktopNavEntry>,
    achievementEntries: List<DesktopNavEntry>,
    systemEntries: List<DesktopNavEntry>,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val railWidth = if (expanded) 244.dp else 76.dp
    val railScrollState = rememberScrollState()

    Surface(
        modifier = modifier
            .width(railWidth)
            .fillMaxHeight(),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp)
        ) {
            // Top toggle + compact branding / profile header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (expanded) 14.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (expanded) Arrangement.SpaceBetween else Arrangement.Center
            ) {
                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.AutoMirrored.Rounded.MenuOpen else Icons.Rounded.Menu,
                        contentDescription = if (expanded) "Свернуть панель" else "Развернуть панель",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (expanded) {
                    Text(
                        text = "Дневник МЭШ",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Compact Profile Pill (replaces huge mobile profile card)
            DesktopRailProfileItem(
                profile = profile,
                activeGpa = activeGpa,
                expanded = expanded,
                selected = currentTab == MainTab.SETTINGS,
                onClick = { onSelectTab(MainTab.SETTINGS) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Scrollable navigation sections
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(railScrollState)
                    .padding(horizontal = if (expanded) 12.dp else 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
            ) {
                if (expanded) {
                    RailSectionLabel("ОСНОВНОЕ")
                }
                primaryEntries.forEach { entry ->
                    DesktopRailItem(
                        entry = entry,
                        selected = currentTab == entry.tab,
                        expanded = expanded,
                        isPrimary = true,
                        onClick = { onSelectTab(entry.tab) }
                    )
                }

                if (collegeEntries.isNotEmpty()) {
                    RailSectionDivider(expanded = expanded, title = "КОЛЛЕДЖ")
                    collegeEntries.forEach { entry ->
                        DesktopRailItem(
                            entry = entry,
                            selected = currentTab == entry.tab,
                            expanded = expanded,
                            isPrimary = false,
                            onClick = { onSelectTab(entry.tab) }
                        )
                    }
                }

                if (schoolEntries.isNotEmpty()) {
                    RailSectionDivider(expanded = expanded, title = "СЕРВИСЫ")
                    schoolEntries.forEach { entry ->
                        DesktopRailItem(
                            entry = entry,
                            selected = currentTab == entry.tab,
                            expanded = expanded,
                            isPrimary = false,
                            onClick = { onSelectTab(entry.tab) }
                        )
                    }
                }

                if (achievementEntries.isNotEmpty()) {
                    RailSectionDivider(expanded = expanded, title = "ДОСТИЖЕНИЯ")
                    achievementEntries.forEach { entry ->
                        DesktopRailItem(
                            entry = entry,
                            selected = currentTab == entry.tab,
                            expanded = expanded,
                            isPrimary = false,
                            onClick = { onSelectTab(entry.tab) }
                        )
                    }
                }
            }

            // Pinned System Footer
            if (systemEntries.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(
                        horizontal = if (expanded) 16.dp else 14.dp,
                        vertical = 8.dp
                    ),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (expanded) 12.dp else 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
                ) {
                    systemEntries.forEach { entry ->
                        DesktopRailItem(
                            entry = entry,
                            selected = currentTab == entry.tab,
                            expanded = expanded,
                            isPrimary = false,
                            onClick = { onSelectTab(entry.tab) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopRailProfileItem(
    profile: StudentProfile,
    activeGpa: Double,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    val fullName = "${profile.firstName} ${profile.lastName}".trim().ifBlank { "Профиль МЭШ" }
    val subtitle = if (profile.className.isNotBlank()) profile.className else "Учащийся"
    val initials = "${profile.firstName.firstOrNull() ?: 'М'}${profile.lastName.firstOrNull() ?: 'Э'}"

    if (expanded) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            shape = RoundedCornerShape(16.dp),
            color = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    if (!profile.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = profile.avatarUrl,
                            contentDescription = "Аватар",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fullName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (activeGpa > 0.0) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = PillShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = formatDecimal(activeGpa, 2),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    } else {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                onClick = onClick,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                border = if (selected) {
                    BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                },
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (!profile.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = profile.avatarUrl,
                            contentDescription = fullName,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RailSectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        maxLines = 1,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
    )
}

@Composable
private fun RailSectionDivider(expanded: Boolean, title: String) {
    if (expanded) {
        Spacer(modifier = Modifier.height(8.dp))
        RailSectionLabel(title)
    } else {
        HorizontalDivider(
            modifier = Modifier
                .padding(vertical = 6.dp)
                .width(32.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        )
    }
}

@Composable
private fun DesktopRailItem(
    entry: DesktopNavEntry,
    selected: Boolean,
    expanded: Boolean,
    isPrimary: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val containerColor = when {
        selected && isPrimary -> MaterialTheme.colorScheme.primaryContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        isHovered -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }

    val contentColor = when {
        selected && isPrimary -> MaterialTheme.colorScheme.onPrimaryContainer
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    if (expanded) {
        Surface(
            onClick = onClick,
            interactionSource = interactionSource,
            shape = PillShape,
            color = containerColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = entry.icon,
                    contentDescription = null,
                    tint = if (selected) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) contentColor else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Surface(
                shape = PillShape,
                color = containerColor,
                modifier = Modifier
                    .width(56.dp)
                    .height(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = entry.label,
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (isPrimary || selected) {
                Text(
                    text = entry.shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun DesktopTopBar(
    title: String,
    canNavigateBack: Boolean,
    onBack: () -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    isOffline: Boolean = false,
    showSearch: Boolean = true,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    searchResults: List<DockSearchResultMinimal> = emptyList(),
    onSearchResultClick: (DockSearchResultMinimal) -> Unit = {},
    searchFocusRequestCounter: Int = 0,
    showDashboardEditAction: Boolean = false,
    isDashboardEditMode: Boolean = false,
    onToggleDashboardEditMode: () -> Unit = {},
    showEventsButton: Boolean = true,
    isEventsSelected: Boolean = false,
    onOpenEvents: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    var isSearchFocused by remember { mutableStateOf(false) }
    var narrowSearchOpen by remember { mutableStateOf(false) }

    var pendingSearchFocus by remember { mutableStateOf(false) }

    LaunchedEffect(searchFocusRequestCounter) {
        if (searchFocusRequestCounter > 0 && showSearch) {
            narrowSearchOpen = true
            pendingSearchFocus = true
        }
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery.isNotEmpty()) {
            narrowSearchOpen = true
        }
    }

    val refreshAngle = remember { Animatable(0f) }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            while (true) {
                refreshAngle.snapTo(0f)
                refreshAngle.animateTo(
                    targetValue = 360f,
                    animationSpec = tween(durationMillis = 850, easing = LinearEasing)
                )
            }
        } else {
            refreshAngle.snapTo(0f)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        val barWidth = maxWidth
        val isNarrowBar = barWidth < 540.dp
        val showSearchPill = !isNarrowBar || narrowSearchOpen
        val hideTitleForSearch = showSearch && isNarrowBar && narrowSearchOpen

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = if (isNarrowBar) 10.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isNarrowBar) 6.dp else 10.dp)
        ) {
            // 1. Back button (replaces system back gesture / Predictive Back)
            Surface(
                onClick = onBack,
                enabled = canNavigateBack,
                shape = CircleShape,
                color = if (canNavigateBack) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    Color.Transparent
                },
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Назад",
                        tint = if (canNavigateBack) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 2. Left-aligned page title + offline badge (takes remaining free space without competing with a second Spacer)
            if (!hideTitleForSearch) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (isOffline) {
                        Surface(
                            shape = PillShape,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Офлайн",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            // 3. Integrated M3 Search Pill (collapses cleanly on narrow windows so title stays legible)
            if (showSearch) {
                if (!showSearchPill) {
                    Surface(
                        onClick = {
                            narrowSearchOpen = true
                            pendingSearchFocus = true
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Поиск",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = if (hideTitleForSearch) Modifier.weight(1f) else Modifier
                    ) {
                        val searchBorderColor by animateColorAsState(
                            targetValue = if (isSearchFocused) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            },
                            animationSpec = spring(dampingRatio = 1.0f, stiffness = 1600f),
                            label = "desktop_search_border"
                        )
                        val searchWidthModifier = if (hideTitleForSearch) {
                            Modifier.fillMaxWidth()
                        } else {
                            val w = when {
                                barWidth >= 900.dp -> 300.dp
                                barWidth >= 700.dp -> 230.dp
                                else -> 175.dp
                            }
                            Modifier.width(w)
                        }

                        Surface(
                            modifier = searchWidthModifier.height(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(if (isSearchFocused) 1.5.dp else 1.dp, searchBorderColor)
                        ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = if (isSearchFocused) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Поиск... (Ctrl+K)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                // In compact mode the field only exists after the next composition.
                                LaunchedEffect(pendingSearchFocus) {
                                    if (pendingSearchFocus) {
                                        focusRequester.requestFocus()
                                        pendingSearchFocus = false
                                    }
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                        .onFocusChanged { isSearchFocused = it.isFocused },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            searchResults.firstOrNull()?.let(onSearchResultClick)
                                        }
                                    )
                                )
                            }
                            if (searchQuery.isNotEmpty() || (isNarrowBar && narrowSearchOpen)) {
                                IconButton(
                                    onClick = {
                                        if (searchQuery.isNotEmpty()) {
                                            onSearchQueryChange("")
                                        } else {
                                            narrowSearchOpen = false
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Очистить поиск",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (searchQuery.isNotBlank() && searchResults.isNotEmpty()) {
                        Popup(
                            alignment = Alignment.TopEnd,
                            offset = IntOffset(0, 48),
                            onDismissRequest = { onSearchQueryChange("") },
                            properties = PopupProperties(focusable = false)
                        ) {
                            Surface(
                                modifier = Modifier
                                    .width(360.dp)
                                    .heightIn(max = 320.dp),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shadowElevation = 8.dp,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            ) {
                                LazyColumn(
                                    contentPadding = PaddingValues(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    items(
                                        items = searchResults,
                                        key = { it.id.ifBlank { "${it.targetTab}_${it.title}_${it.subtitle}" } }
                                    ) { item ->
                                        val fallbackIcon = remember(item.targetTab) {
                                            mainTabMeta(item.targetTab).first
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 46.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { onSearchResultClick(item) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                modifier = Modifier.size(32.dp),
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = item.icon ?: fallbackIcon,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (item.subtitle.isNotBlank()) {
                                                    Text(
                                                        text = item.subtitle,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Dashboard Edit trigger (compact 40dp icon button, expands to "Готово" only while editing)
        if (showDashboardEditAction) {
            if (!isDashboardEditMode) {
                Surface(
                    onClick = onToggleDashboardEditMode,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.DashboardCustomize,
                            contentDescription = "Настроить главную",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                FilledTonalButton(
                    onClick = onToggleDashboardEditMode,
                    shape = PillShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Готово",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

            // 5. Refresh Button (replaces pull-to-refresh swipe gesture)
            Surface(
                onClick = onRefresh,
                shape = CircleShape,
                color = if (isRefreshing) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Обновить",
                        tint = if (isRefreshing) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer {
                                rotationZ = refreshAngle.value
                            }
                    )
                }
            }

            // 6. Events Feed Button
            if (showEventsButton) {
                Surface(
                    onClick = onOpenEvents,
                    shape = CircleShape,
                    color = if (isEventsSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = "Лента событий",
                            tint = if (isEventsSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DesktopWorkspaceSurface(
    isRefreshing: Boolean,
    hasWallpaper: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val workspaceShape = RoundedCornerShape(topStart = 24.dp)
    Surface(
        modifier = modifier
            .fillMaxSize()
            .clip(workspaceShape),
        shape = workspaceShape,
        color = if (hasWallpaper) Color.Transparent else MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            AnimatedVisibility(
                visible = isRefreshing,
                enter = fadeIn(spring(stiffness = 1600f)),
                exit = fadeOut(spring(stiffness = 1600f)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                )
            }
        }
    }
}

@Composable
internal fun DesktopShellPreviewHost(
    darkTheme: Boolean,
    expandedRail: Boolean,
    canNavigateBack: Boolean,
    isRefreshing: Boolean,
    previewWidthDp: Int = 1100,
    previewHeightDp: Int = 700
) {
    val sampleProfile = StudentProfile(
        firstName = "Артём",
        lastName = "Соколов",
        className = "10А"
    )
    val primary = listOf(
        DesktopNavEntry(MainTab.DASHBOARD, "Главная", "Главная", mainTabMeta(MainTab.DASHBOARD).first),
        DesktopNavEntry(MainTab.SCHEDULE, "Расписание", "Уроки", mainTabMeta(MainTab.SCHEDULE).first),
        DesktopNavEntry(MainTab.HOMEWORK, "Задания", "ДЗ", mainTabMeta(MainTab.HOMEWORK).first),
        DesktopNavEntry(MainTab.MARKS, "Оценки", "Оценки", mainTabMeta(MainTab.MARKS).first)
    )
    val school = listOf(
        DesktopNavEntry(MainTab.MEALS, "Питание «Москвёнок»", "Питание", mainTabMeta(MainTab.MEALS).first),
        DesktopNavEntry(MainTab.ATTENDANCE, "Посещаемость", "Визиты", mainTabMeta(MainTab.ATTENDANCE).first),
        DesktopNavEntry(MainTab.CLASSMATES, "Мой класс", "Класс", mainTabMeta(MainTab.CLASSMATES).first),
        DesktopNavEntry(MainTab.WORKBOOK, "Электронная тетрадь", "Тетрадь", mainTabMeta(MainTab.WORKBOOK).first)
    )
    val achievements = listOf(
        DesktopNavEntry(MainTab.PORTFOLIO, "Портфолио и Экзамены", "Портф.", mainTabMeta(MainTab.PORTFOLIO).first),
        DesktopNavEntry(MainTab.RATING, "Рейтинг", "Рейтинг", mainTabMeta(MainTab.RATING).first)
    )
    val system = listOf(
        DesktopNavEntry(MainTab.SETTINGS, "Настройки", "Настр.", mainTabMeta(MainTab.SETTINGS).first),
        DesktopNavEntry(MainTab.AUTH, "Сменить аккаунт", "Аккаунт", Icons.Rounded.AccountCircle)
    )

    MeshExpressiveTheme(darkTheme = darkTheme, accentId = "MONOCHROME") {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            DesktopNavigationRail(
                currentTab = MainTab.MARKS,
                expanded = expandedRail,
                onToggleExpanded = {},
                profile = sampleProfile,
                activeGpa = 4.78,
                primaryEntries = primary,
                collegeEntries = emptyList(),
                schoolEntries = school,
                achievementEntries = achievements,
                systemEntries = system,
                onSelectTab = {}
            )
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                DesktopTopBar(
                    title = "Оценки",
                    canNavigateBack = canNavigateBack,
                    onBack = {},
                    isRefreshing = isRefreshing,
                    onRefresh = {},
                    isOffline = false,
                    showSearch = true,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    showDashboardEditAction = true,
                    isDashboardEditMode = false,
                    onToggleDashboardEditMode = {},
                    showEventsButton = true,
                    isEventsSelected = false,
                    onOpenEvents = {}
                )
                DesktopWorkspaceSurface(
                    isRefreshing = isRefreshing,
                    hasWallpaper = false
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(110.dp),
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(
                                modifier = Modifier.padding(20.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = "Средний балл: 4.78",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            repeat(2) { idx ->
                                Surface(
                                    modifier = Modifier.weight(1f).height(140.dp),
                                    shape = RoundedCornerShape(24.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow
                                ) {
                                    Box(modifier = Modifier.padding(16.dp)) {
                                        Text(
                                            text = if (idx == 0) "Алгебра • 4.90" else "Физика • 4.65",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
