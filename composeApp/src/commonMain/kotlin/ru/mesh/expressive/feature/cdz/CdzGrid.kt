@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ru.mesh.expressive.feature.cdz

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

private val CdzGridCellWidth = 104.dp
private val CdzGridCellHeight = 60.dp

/** `answer/grid`: таблица V2 с заголовками и выбором варианта или вводом в ячейках. */
@Composable
internal fun CdzGridAnswer(
    task: CdzTask,
    answer: JsonObject,
    onChanged: (JsonObject) -> Unit,
) {
    val grid = remember(task.answer) { parseGrid(task.answer) }
    if (grid == null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Тип «${task.type}» не удалось отобразить. Откройте задание в браузере.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(14.dp),
            )
        }
        return
    }

    var values by remember(task.id) { mutableStateOf(parseGridValues(answer)) }
    LaunchedEffect(answer) {
        val next = parseGridValues(answer)
        // A round trip through the display parser trims a trailing space mid-word.
        // Leave the active edit alone if this is just our own emitted value.
        if (next != values && answer != gridAnswer(task.type, values, grid)) values = next
    }

    fun commit(next: Map<Pair<Int, Int>, CdzGridValue>) {
        values = next
        onChanged(gridAnswer(task.type, next, grid))
    }

    CdzGridContent(
        grid = grid,
        values = values,
        editable = true,
    ) { key, value ->
        val next = values.toMutableMap()
        if (value.optionIds.isEmpty() && value.manual.isBlank()) {
            next.remove(key)
        } else {
            next[key] = value
        }
        commit(next)
    }
}

/** Сетка в просмотре результата: заголовки и выбранные учеником значения. */
@Composable
internal fun CdzGridResult(
    grid: CdzGrid?,
    values: Map<Pair<Int, Int>, CdzGridValue>,
    modifier: Modifier = Modifier,
) {
    if (grid == null) {
        Text(
            text = "Ответ недоступен",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    CdzGridContent(
        grid = grid,
        values = values,
        editable = false,
        modifier = modifier,
    )
}

@Composable
private fun CdzGridContent(
    grid: CdzGrid,
    values: Map<Pair<Int, Int>, CdzGridValue>,
    editable: Boolean,
    modifier: Modifier = Modifier,
    onChanged: ((Pair<Int, Int>, CdzGridValue) -> Unit)? = null,
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 2.dp
        val containerPadding = 4.dp
        val columnCount = grid.columns.size.coerceAtLeast(1)
        val available = (maxWidth - containerPadding * 2 - gap * (columnCount - 1).coerceAtLeast(0))
            .coerceAtLeast(0.dp)
        val cellWidth = maxOf(CdzGridCellWidth, available / columnCount.toFloat())
        val tableWidth = cellWidth * columnCount.toFloat() +
            gap * (columnCount - 1).coerceAtLeast(0) + containerPadding * 2

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.width(tableWidth),
            ) {
                Column(
                    modifier = Modifier.padding(containerPadding),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    grid.rows.forEachIndexed { rowIndex, row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            grid.columns.forEachIndexed { colIndex, column ->
                                val cell = grid.cell(row, column)
                                val cellShape = cdzGridCellShape(
                                    rowIndex = rowIndex,
                                    rowCount = grid.rows.size,
                                    colIndex = colIndex,
                                    colCount = grid.columns.size,
                                )
                                CdzGridCellView(
                                    cell = cell,
                                    value = values[row to column],
                                    editable = editable,
                                    width = cellWidth,
                                    shape = cellShape,
                                    onChanged = { value ->
                                        onChanged?.invoke(row to column, value)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CdzGridCellView(
    cell: CdzGridCell?,
    value: CdzGridValue?,
    editable: Boolean,
    width: Dp,
    shape: Shape,
    onChanged: (CdzGridValue) -> Unit,
) {
    val input = editable && cell?.input == true
    val header = cell?.header == true
    val filled = input && value != null && (value.optionIds.isNotEmpty() || value.manual.isNotBlank())
    var focused by remember { mutableStateOf(false) }

    val background by animateColorAsState(
        targetValue = when {
            header -> MaterialTheme.colorScheme.surfaceContainerHighest
            focused -> MaterialTheme.colorScheme.surfaceContainerLowest
            filled -> MaterialTheme.colorScheme.primaryContainer
            input -> MaterialTheme.colorScheme.surfaceContainerLowest
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = CdzMotion.effectsFastColor(),
        label = "gridCellBg",
    )
    val border = if (focused && input) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        null
    }

    Surface(
        color = background,
        shape = shape,
        border = border,
        modifier = Modifier
            .width(width)
            .height(CdzGridCellHeight)
            .clip(shape),
    ) {
        when {
            input && cell != null && cell.options.isNotEmpty() ->
                CdzGridChoiceCell(cell = cell, value = value, onChanged = onChanged)
            input && cell != null ->
                CdzGridManualCell(
                    value = value,
                    onFocusChange = { focused = it },
                    onChanged = onChanged,
                )
            else ->
                CdzGridReadOnlyCell(cell = cell, value = value)
        }
    }
}

@Composable
private fun CdzGridChoiceCell(
    cell: CdzGridCell,
    value: CdzGridValue?,
    onChanged: (CdzGridValue) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedIds = value?.optionIds.orEmpty()
    val selected = cell.options.filter { it.id in selectedIds }
    val label = selected.map { it.label() }
        .filter { it.isNotBlank() }
        .joinToString(", ")
    val filled = label.isNotBlank()
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = CdzMotion.spatialDefaultFloat(),
        label = "gridArrowRotation",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable { expanded = true }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = label.ifBlank { "Выбрать" },
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (filled) FontWeight.Medium else FontWeight.Normal,
                ),
                color = when {
                    !filled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = if (filled) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = arrowRotation },
            )
        }

        MaterialTheme(
            shapes = MaterialTheme.shapes.copy(extraSmall = RoundedCornerShape(16.dp)),
        ) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                cell.options.forEach { option ->
                    val isOptionSelected = option.id in selectedIds
                    Box(modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isOptionSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        ) {
                            DropdownMenuItem(
                                leadingIcon = if (!cell.multiple && isOptionSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (cell.multiple) {
                                            Checkbox(
                                                checked = isOptionSelected,
                                                onCheckedChange = null,
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            CdzOptionMedia(option)
                                            val optionLabel = option.label()
                                            if (optionLabel.isNotBlank()) {
                                                CdzRichText(
                                                    text = optionLabel,
                                                    spans = option.textSpans,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontWeight = if (isOptionSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    if (!cell.multiple) expanded = false
                                    if (cell.multiple) {
                                        val ids = selectedIds.toMutableList()
                                        if (!ids.remove(option.id)) ids += option.id
                                        onChanged(CdzGridValue(optionIds = ids))
                                    } else {
                                        onChanged(CdzGridValue(optionIds = listOf(option.id)))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CdzGridManualCell(
    value: CdzGridValue?,
    onFocusChange: (Boolean) -> Unit,
    onChanged: (CdzGridValue) -> Unit,
) {
    val text = value?.manual.orEmpty()
    val filled = text.isNotBlank()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { next -> onChanged(CdzGridValue(manual = next)) },
            singleLine = false,
            maxLines = 2,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = if (filled) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                fontWeight = if (filled) FontWeight.Medium else FontWeight.Normal,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChange(it.isFocused) },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isBlank()) {
                        Text(
                            text = "Ответ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun CdzGridReadOnlyCell(
    cell: CdzGridCell?,
    value: CdzGridValue?,
) {
    if (cell == null) return
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        if (cell.imageUrl.isNotBlank()) {
            CdzRemoteImage(
                url = cell.imageUrl,
                description = cell.imageDescription,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp),
            )
        }

        if (cell.header) {
            if (cell.text.isNotBlank()) {
                CdzRichText(
                    text = cell.text,
                    spans = cell.textSpans,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (value != null) {
            val selected = cell.options.filter { it.id in value.optionIds }
            if (selected.isNotEmpty()) {
                selected.forEach { option ->
                    val label = option.label()
                    if (label.isNotBlank()) {
                        CdzRichText(
                            text = label,
                            spans = option.textSpans,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else if (value.manual.isNotBlank()) {
                Text(
                    text = value.manual,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (value.optionIds.isNotEmpty()) {
                Text(
                    text = "Ответ недоступен",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
