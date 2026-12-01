package com.clhs.score.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.lastOccupiedDate
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.hapticClick
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val agendaDate = DateTimeFormatter.ofPattern("M月d日")
private val agendaYearDate = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val agendaTime = DateTimeFormatter.ofPattern("HH:mm")

internal fun calendarAgendaDates(event: SchoolCalendarEvent, month: YearMonth? = null): Sequence<LocalDate> {
    if (event.endExclusive.isBefore(event.start)) return emptySequence()
    val eventFirst = event.start.toLocalDate()
    val eventLast = event.lastOccupiedDate()
    val first = month?.let { maxOf(eventFirst, it.atDay(1)) } ?: eventFirst
    val last = month?.let { minOf(eventLast, it.atEndOfMonth()) } ?: eventLast
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
}

@Composable
internal fun CalendarAgendaRow(
    event: SchoolCalendarEvent,
    date: LocalDate,
    personal: Boolean,
    countdown: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (personal) colors.tertiary else colors.primary
    val source = if (countdown) "倒數" else "個人".takeIf { personal }
    if (showDivider && !event.isAllDay) {
        HorizontalDivider(Modifier.padding(start = 42.dp, end = 14.dp),
            color = colors.outlineVariant.copy(alpha = 0.55f))
    }
    val schedule = if (event.isAllDay) {
        val first = event.start.toLocalDate()
        val last = event.lastOccupiedDate()
        val format = if (first.year != last.year) agendaYearDate else agendaDate
        if (first == last) "全天" else "${first.format(format)} – ${last.format(format)}"
    } else {
        val midnight = date.atStartOfDay()
        val nextMidnight = midnight.plusDays(1)
        val start = maxOf(event.start, midnight).format(agendaTime)
        val end = if (event.endExclusive >= nextMidnight) "24:00" else event.endExclusive.format(agendaTime)
        if (countdown || event.endExclusive == event.start) start else "$start – $end"
    }
    val titleStyle = MaterialTheme.typography.titleMedium
    val firstLineHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() }
    Surface(
        onClick = hapticClick(onClick),
        modifier = Modifier.fillMaxWidth().padding(bottom = if (event.isAllDay) 5.dp else 0.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (event.isAllDay) colors.surfaceContainerLow else Color.Transparent,
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.width(18.dp).height(firstLineHeight), contentAlignment = Alignment.Center) {
                if (event.isAllDay) {
                    OutlinedRoundedSymbol("event", size = 18.dp, tint = accent, contentDescription = null)
                } else {
                    Spacer(Modifier.size(width = 3.dp, height = 17.dp)
                        .clip(MaterialTheme.shapes.extraSmall).background(accent))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(event.title, style = titleStyle)
                AgendaSupportingText(listOfNotNull(schedule, source, event.location).joinToString(" · "))
            }
        }
    }
}

@Composable
private fun AgendaSupportingText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
