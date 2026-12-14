package ru.mesh.expressive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToLong
import ru.mesh.expressive.data.model.MarkDynamicsBuilder
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.data.model.MarkScale

private fun twoDecimals(value: Double): String {
    val sign = if (value < 0) "-" else ""
    val cents = (abs(value) * 100).roundToLong()
    return sign + (cents / 100).toString() + "." + (cents % 100).toString().padStart(2, '0')
}

/** Marks as dots, running average as a line. Hidden with fewer than two counted marks. */
@Composable
fun MarkDynamicsChart(
    marks: List<MarkItem>,
    showWeighted: Boolean,
    modifier: Modifier = Modifier
) {
    val userScale = MarkScale.userScale
    val dynamics = remember(marks, showWeighted, userScale) {
        MarkDynamicsBuilder.build(marks, showWeighted)
    }
    if (dynamics.points.size < 2) return

    val dotColor = MaterialTheme.colorScheme.primary
    val lineColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "\u0414\u0438\u043d\u0430\u043c\u0438\u043a\u0430 \u043e\u0446\u0435\u043d\u043e\u043a",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            val trend = dynamics.averageTrend
            if (trend != null) {
                val arrow = when {
                    trend > 0.005 -> "\u25B2 +"
                    trend < -0.005 -> "\u25BC "
                    else -> "\u25B6 "
                }
                Text(
                    text = arrow + twoDecimals(trend),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
            val padX = 10.dp.toPx()
            val padY = 8.dp.toPx()
            val width = size.width - padX * 2
            val height = size.height - padY * 2
            val span = (dynamics.maxLevel - dynamics.minLevel).coerceAtLeast(1)
            val count = dynamics.points.size

            fun xOf(index: Int): Float = padX + width * index / (count - 1)
            fun yOf(level: Double): Float =
                padY + height - ((level - dynamics.minLevel) / span).toFloat().coerceIn(0f, 1f) * height

            for (level in dynamics.minLevel..dynamics.maxLevel) {
                val y = yOf(level.toDouble())
                drawLine(gridColor, Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1.dp.toPx())
            }

            val path = Path()
            var started = false
            dynamics.points.forEachIndexed { index, point ->
                val average = point.runningAverage ?: return@forEachIndexed
                val x = xOf(index)
                val y = yOf(average)
                if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
            }
            if (started) {
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            dynamics.points.forEachIndexed { index, point ->
                drawCircle(dotColor, radius = 4.dp.toPx(), center = Offset(xOf(index), yOf(point.value.toDouble())))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "\u0422\u043e\u0447\u043a\u0438: \u043e\u0446\u0435\u043d\u043a\u0438. \u041b\u0438\u043d\u0438\u044f: \u0441\u0440\u0435\u0434\u043d\u0438\u0439 \u0431\u0430\u043b\u043b \u043f\u043e \u0445\u043e\u0434\u0443 \u043f\u0435\u0440\u0438\u043e\u0434\u0430",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
