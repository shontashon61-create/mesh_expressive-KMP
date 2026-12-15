package ru.mesh.expressive.feature.cdz

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

private val CdzTableCellWidth = 104.dp
private val CdzTableCellHeight = 60.dp

internal fun cdzGridCellShape(
    rowIndex: Int,
    rowCount: Int,
    colIndex: Int,
    colCount: Int,
): Shape {
    val outer = 16.dp
    val inner = 6.dp
    val isTop = rowIndex == 0
    val isBottom = rowIndex == rowCount - 1
    val isStart = colIndex == 0
    val isEnd = colIndex == colCount - 1
    return RoundedCornerShape(
        topStart = if (isTop && isStart) outer else inner,
        topEnd = if (isTop && isEnd) outer else inner,
        bottomStart = if (isBottom && isStart) outer else inner,
        bottomEnd = if (isBottom && isEnd) outer else inner,
    )
}

/** `answer/table`: заголовки и ручной ввод в ячейки. */
@Composable
internal fun CdzTableAnswer(
    task: CdzTask,
    answer: JsonObject,
    onChanged: (JsonObject) -> Unit,
) {
    val table = remember(task.answer) { parseTable(task.answer) }
    if (table == null) {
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

    var values by remember(task.id) { mutableStateOf(parseTableValues(answer)) }
    LaunchedEffect(answer) {
        val next = parseTableValues(answer)
        // A round trip through the display parser trims a trailing space mid-word.
        // Leave the active edit alone if this is just our own emitted value.
        if (next != values && answer != tableAnswer(task.type, values)) values = next
    }

    fun commit(next: Map<Pair<Int, Int>, String>) {
        values = next
        onChanged(tableAnswer(task.type, next))
    }

    CdzTableContent(
        table = table,
        values = values,
        editable = true,
        onValueChange = { row, column, value ->
            val next = values.toMutableMap()
            if (value.isBlank()) next.remove(row to column) else next[row to column] = value
            commit(next)
        },
    )
}

/** Таблица в просмотре результата: без полей ввода и с ответом ученика. */
@Composable
internal fun CdzTableResult(
    table: CdzTable?,
    values: Map<Pair<Int, Int>, String>,
    modifier: Modifier = Modifier,
) {
    if (table == null) {
        Text(
            text = "Ответ недоступен",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    CdzTableContent(
        table = table,
        values = values,
        editable = false,
        modifier = modifier,
    )
}

@Composable
private fun CdzTableContent(
    table: CdzTable,
    values: Map<Pair<Int, Int>, String>,
    editable: Boolean,
    onValueChange: ((Int, Int, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 2.dp
        val containerPadding = 4.dp
        val available = (maxWidth - containerPadding * 2 - gap * (table.columns - 1).coerceAtLeast(0))
            .coerceAtLeast(0.dp)
        val cellWidth = maxOf(CdzTableCellWidth, available / table.columns.coerceAtLeast(1).toFloat())
        val tableWidth = cellWidth * table.columns.toFloat() +
            gap * (table.columns - 1).coerceAtLeast(0) + containerPadding * 2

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
                    for (row in 0 until table.rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            for (column in 0 until table.columns) {
                                val header = row < table.headerRows || column < table.headerColumns
                                val text = table.value(row, column)
                                val input = editable && !header && table.isInput(row, column)
                                val cellShape = cdzGridCellShape(
                                    rowIndex = row,
                                    rowCount = table.rows,
                                    colIndex = column,
                                    colCount = table.columns,
                                )
                                CdzTableCell(
                                    text = values[row to column] ?: text,
                                    header = header,
                                    input = input,
                                    width = cellWidth,
                                    shape = cellShape,
                                    onValueChange = { value ->
                                        onValueChange?.invoke(row, column, value)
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
private fun CdzTableCell(
    text: String,
    header: Boolean,
    input: Boolean,
    width: Dp,
    shape: Shape,
    onValueChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val filled = input && text.isNotBlank()
    val background by animateColorAsState(
        targetValue = when {
            header -> MaterialTheme.colorScheme.surfaceContainerHighest
            focused -> MaterialTheme.colorScheme.surfaceContainerLowest
            filled -> MaterialTheme.colorScheme.primaryContainer
            input -> MaterialTheme.colorScheme.surfaceContainerLowest
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = CdzMotion.effectsFastColor(),
        label = "tableCellBg",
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
            .height(CdzTableCellHeight),
    ) {
        if (input) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = onValueChange,
                    singleLine = true,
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
                        .onFocusChanged { focused = it.isFocused },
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
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = text.ifBlank { if (header) "" else "—" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
