package ru.mesh.expressive.ui.platform

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.delay
import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.ui.theme.LocalVisualStyle
import ru.mesh.expressive.ui.theme.VISUAL_STYLE_NEW_YEAR
import ru.mesh.expressive.ui.viewmodel.MainTab
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

/** Never serialize an API model to the shared container. Times are Unix seconds. */
@Serializable
internal data class WidgetLesson(
    val number: Int,
    val subject: String,
    val room: String,
    val start: Long,
    val end: Long
)

@Serializable
internal data class WidgetDay(
    val expires: Long,
    val festive: Boolean,
    val background: Int,
    val foreground: Int,
    val accent: Int,
    val lessons: List<WidgetLesson>
)

private fun String.lessonTime(day: LocalDate, zone: TimeZone): Long? {
    val parts = trim().split(':')
    if (parts.size !in 2..3) return null
    val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    if (parts.size == 3 && parts[2].toIntOrNull() !in 0..59) return null
    return LocalDateTime(day, LocalTime(h, m)).toInstant(zone).epochSeconds
}

internal fun widgetLessons(
    day: LocalDate,
    zone: TimeZone,
    lessons: List<LessonScheduleItem>,
    showRoom: Boolean,
    hideExtra: Boolean
): List<WidgetLesson> = lessons.mapNotNull { lesson ->
    if (lesson.isCanceled || (hideExtra && lesson.isExtraActivity) ||
        lesson.subject.isBlank() || (lesson.date.isNotBlank() && lesson.date != day.toString())
    ) return@mapNotNull null
    val start = lesson.startTime.lessonTime(day, zone) ?: return@mapNotNull null
    val end = lesson.endTime.lessonTime(day, zone) ?: return@mapNotNull null
    if (end <= start) return@mapNotNull null
    WidgetLesson(
        number = lesson.lessonNumber,
        subject = lesson.subject.trim(),
        room = if (showRoom) lesson.room.trim() else "",
        start = start,
        end = end
    )
}.distinct().sortedBy { it.start }

@Composable
internal fun WidgetSync(viewModel: MeshMainViewModel) {
    val store = widgetStore ?: return
    val tab by viewModel.currentTab.collectAsState()
    val enabled by viewModel.widgetEnabled.collectAsState()
    val active = enabled && tab != MainTab.AUTH && viewModel.isLoggedIn
    val week by viewModel.weekSchedule.collectAsState()
    val showRoom by viewModel.widgetShowRoom.collectAsState()
    val hideExtra by viewModel.hideExtraActivities.collectAsState()
    val festive = LocalVisualStyle.current == VISUAL_STYLE_NEW_YEAR
    val colors = MaterialTheme.colorScheme
    val background = colors.surfaceContainerLow.toArgb()
    val foreground = colors.onSurface.toArgb()
    val accent = colors.primary.toArgb()

    LaunchedEffect(active, week, showRoom, hideExtra, festive, background, foreground, accent) {
        if (!active) {
            store.publish(payload = null)
            return@LaunchedEffect
        }
        while (true) {
            val zone = TimeZone.currentSystemDefault()
            val today = Clock.System.todayIn(zone)
            val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
            // Use the date-keyed cache, not whichever week the schedule screen has selected.
            val payload = week[today.toString()]?.let {
                WidgetDay(
                    midnight.epochSeconds, festive, background, foreground, accent,
                    widgetLessons(today, zone, it, showRoom, hideExtra)
                )
            }
            store.publish(payload?.let { Json.encodeToString(it) })
            delay((midnight.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1000L))
        }
    }
}
