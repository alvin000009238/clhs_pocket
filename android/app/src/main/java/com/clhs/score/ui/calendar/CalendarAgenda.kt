package com.clhs.score.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.hapticClick
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val agendaDate = DateTimeFormatter.ofPattern("M月d日")
private val agendaTime = DateTimeFormatter.ofPattern("HH:mm")

internal fun calendarAgendaDates(event: SchoolCalendarEvent, month: YearMonth): Sequence<LocalDate> {
    if (!event.endExclusive.isAfter(event.start)) return emptySequence()
    val first = maxOf(event.start.toLocalDate(), month.atDay(1))
    val last = minOf(event.endExclusive.minusNanos(1).toLocalDate(), month.atEndOfMonth())
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
}

@Composable
internal fun CalendarAgendaRow(
    event: SchoolCalendarEvent,
    date: LocalDate,
    personal: Boolean,
    countdown: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (personal) colors.tertiary else colors.primary
    val source = if (countdown) "倒數" else "個人".takeIf { personal }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    if (event.isAllDay) {
        val first = event.start.toLocalDate()
        val last = event.endExclusive.toLocalDate().minusDays(1)
        val duration = if (first == last) "全天" else "${first.format(agendaDate)} – ${last.format(agendaDate)}"
        Surface(
            onClick = hapticClick(onClick),
            modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainerLow,
        ) {
            Row(
                Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedRoundedSymbol("event", modifier = Modifier.padding(top = 2.dp), size = 18.dp,
                    tint = accent, contentDescription = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(event.title, style = MaterialTheme.typography.titleMedium)
                    AgendaSupportingText(listOfNotNull(duration, source, event.location).joinToString(" · "))
                }
            }
        }
        return
    }

    val midnight = date.atStartOfDay()
    val nextMidnight = midnight.plusDays(1)
    val start = maxOf(event.start, midnight).format(agendaTime)
    val end = if (event.endExclusive >= nextMidnight) "24:00" else event.endExclusive.format(agendaTime)
    val timeRange = if (countdown) start else "$start – $end"
    Surface(onClick = hapticClick(onClick), modifier = Modifier.fillMaxWidth(), color = Color.Transparent) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 5.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!largeText) {
                Column(Modifier.width(45.dp).clearAndSetSemantics { contentDescription = timeRange }) {
                    Text(start, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                    if (!countdown) Text(end, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.padding(top = 3.dp).size(width = 3.dp, height = 17.dp)
                .clip(MaterialTheme.shapes.extraSmall).background(accent))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(event.title, style = MaterialTheme.typography.titleMedium)
                if (largeText) AgendaSupportingText(timeRange)
                if (source != null || event.location != null) {
                    AgendaSupportingText(listOfNotNull(source, event.location).joinToString(" · "))
                }
            }
        }
    }
}

@Composable
private fun AgendaSupportingText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
