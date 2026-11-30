package com.clhs.score.ui.calendar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.PersonalCalendarTime
import com.clhs.score.data.SCHOOL_COURSE_ZONE
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.theme.ScoreTheme
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.launch

private enum class EditorPicker { StartDate, EndDate, StartTime, EndTime }
private val editorDateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd")
private val editorTimeFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun CalendarEventEditor(
    original: PersonalCalendarEvent?,
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onSave: suspend (PersonalCalendarEvent, Boolean) -> Unit,
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            EditorContent(original, initialDate, onDismiss, onSave, handleBack = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorContent(
    original: PersonalCalendarEvent?,
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onSave: suspend (PersonalCalendarEvent, Boolean) -> Unit,
    handleBack: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val originalEvent = remember(original) { original?.asCalendarEvent() }
    val initialStart = originalEvent?.start?.toLocalDate() ?: initialDate
    val initialEnd = originalEvent?.let {
        if (it.isAllDay) it.endExclusive.toLocalDate().minusDays(1) else it.endExclusive.toLocalDate()
    } ?: initialDate
    val initialAllDay = originalEvent?.isAllDay ?: true
    val initialStartTime = originalEvent?.takeUnless { it.isAllDay }?.start?.toLocalTime() ?: LocalTime.of(8, 0)
    val initialEndTime = originalEvent?.takeUnless { it.isAllDay }?.endExclusive?.toLocalTime() ?: LocalTime.of(9, 0)
    val eventId = rememberSaveable { original?.id ?: UUID.randomUUID().toString() }
    var title by rememberSaveable { mutableStateOf(original?.title.orEmpty()) }
    var location by rememberSaveable { mutableStateOf(original?.location.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var allDay by rememberSaveable { mutableStateOf(initialAllDay) }
    var startDay by rememberSaveable { mutableLongStateOf(initialStart.toEpochDay()) }
    var endDay by rememberSaveable { mutableLongStateOf(initialEnd.toEpochDay()) }
    var startMinute by rememberSaveable { mutableIntStateOf(initialStartTime.toSecondOfDay() / 60) }
    var endMinute by rememberSaveable { mutableIntStateOf(initialEndTime.toSecondOfDay() / 60) }
    var picker by rememberSaveable { mutableStateOf<EditorPicker?>(null) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    val startDate = LocalDate.ofEpochDay(startDay)
    val endDate = LocalDate.ofEpochDay(endDay)
    val startTime = LocalTime.ofSecondOfDay(startMinute * 60L)
    val endTime = LocalTime.ofSecondOfDay(endMinute * 60L)
    val invalidEnd = if (allDay) endDate < startDate else !endDate.atTime(endTime).isAfter(startDate.atTime(startTime))
    val changed = title != original?.title.orEmpty() || location != original?.location.orEmpty() ||
        note != original?.note.orEmpty() || allDay != initialAllDay || startDate != initialStart || endDate != initialEnd ||
        (!allDay && (startTime != initialStartTime || endTime != initialEndTime))
    val close = {
        if (!saving) {
            if (changed) discard = true else onDismiss()
        }
    }
    if (handleBack) androidx.activity.compose.BackHandler(onBack = close)

    val colors = MaterialTheme.colorScheme
    val fieldColors = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        focusedIndicatorColor = colors.primary,
        unfocusedIndicatorColor = colors.outlineVariant,
        disabledIndicatorColor = Color.Transparent,
    )
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = close, enabled = !saving) {
                OutlinedRoundedSymbol("close", contentDescription = "關閉行程編輯")
            }
            Text(if (original == null) "新增行程" else "編輯行程",
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            TextButton(
                enabled = !saving && title.isNotBlank() && !invalidEnd,
                onClick = {
                    val time = if (allDay) {
                        PersonalCalendarTime.AllDay(startDate.toString(), endDate.plusDays(1).toString())
                    } else {
                        PersonalCalendarTime.Timed(
                            startDate.atTime(startTime).atZone(SCHOOL_COURSE_ZONE).toInstant().toEpochMilli(),
                            endDate.atTime(endTime).atZone(SCHOOL_COURSE_ZONE).toInstant().toEpochMilli(),
                        )
                    }
                    val event = PersonalCalendarEvent(eventId, title.trim(), time, location.trim(), note.trim())
                    saving = true
                    saveFailed = false
                    scope.launch {
                        try {
                            onSave(event, original == null)
                        } catch (_: IOException) {
                            saveFailed = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(if (saving) "儲存中" else "儲存") }
        }
        Column(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextField(
                title, { title = it.take(PersonalCalendarEvent.TITLE_LIMIT) }, Modifier.fillMaxWidth(),
                label = { Text("行程名稱") }, singleLine = true, enabled = !saving,
                textStyle = MaterialTheme.typography.titleLarge,
                shape = MaterialTheme.shapes.large, colors = fieldColors,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("全天", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(
                    checked = allDay,
                    onCheckedChange = { allDay = it },
                    enabled = !saving,
                    modifier = Modifier.semantics { contentDescription = "全天行程" },
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
            EditorDateRow("開始", startDate, if (allDay) null else startTime, !saving,
                onDate = { picker = EditorPicker.StartDate }, onTime = { picker = EditorPicker.StartTime })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EditorDateRow("結束", endDate, if (allDay) null else endTime, !saving,
                onDate = { picker = EditorPicker.EndDate }, onTime = { picker = EditorPicker.EndTime })
            if (invalidEnd) Text(
                if (allDay) "結束日期不得早於開始日期" else "結束時間必須晚於開始時間",
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextField(
                location, { location = it.take(PersonalCalendarEvent.LOCATION_LIMIT) }, Modifier.fillMaxWidth(),
                label = { Text("地點（選填）") }, singleLine = true, enabled = !saving,
                shape = MaterialTheme.shapes.medium, colors = fieldColors,
            )
            TextField(
                note, { note = it.take(PersonalCalendarEvent.NOTE_LIMIT) }, Modifier.fillMaxWidth(),
                label = { Text("備註（選填）") }, minLines = 2, maxLines = 6, enabled = !saving,
                shape = MaterialTheme.shapes.medium, colors = fieldColors,
            )
            Text("行程儲存在這部裝置，訪客與登入時皆可查看。解除安裝後會刪除。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (saveFailed) {
                Text("無法儲存行程，請再試一次。", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    when (picker) {
        EditorPicker.StartDate -> CalendarDatePicker(startDate, onDismiss = { picker = null }, onSelect = {
            val duration = endDay - startDay
            startDay = it.toEpochDay()
            endDay = startDay + duration.coerceAtLeast(0)
            picker = null
        })
        EditorPicker.EndDate -> CalendarDatePicker(endDate, onDismiss = { picker = null }, onSelect = {
            endDay = it.toEpochDay()
            picker = null
        })
        EditorPicker.StartTime -> CalendarTimePicker(startTime, onDismiss = { picker = null }, onSelect = {
            startMinute = it
            picker = null
        })
        EditorPicker.EndTime -> CalendarTimePicker(endTime, onDismiss = { picker = null }, onSelect = {
            endMinute = it
            picker = null
        })
        null -> Unit
    }
    if (discard) {
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("捨棄尚未儲存的變更？") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("捨棄") } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("繼續編輯") } },
        )
    }
}

@Composable
private fun EditorDateRow(
    label: String,
    date: LocalDate,
    time: LocalTime?,
    enabled: Boolean,
    onDate: () -> Unit,
    onTime: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text(label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onDate, enabled = enabled, modifier = Modifier.semantics {
                contentDescription = "$label 日期 ${date.format(editorDateFormat)}"
            }) {
                Text(date.format(editorDateFormat))
            }
            if (time != null) {
                TextButton(onClick = onTime, enabled = enabled, modifier = Modifier.semantics {
                    contentDescription = "$label 時間 ${time.format(editorTimeFormat)}"
                }) { Text(time.format(editorTimeFormat)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarTimePicker(time: LocalTime, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    val state = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("選擇時間") },
        text = { TimeInput(state) },
        confirmButton = {
            TextButton(
                enabled = state.hourInput in 0..23 && state.minuteInput in 0..59,
                onClick = { onSelect(state.hour * 60 + state.minute) },
            ) { Text("確定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Preview(name = "新增個人行程", widthDp = 390, heightDp = 844)
@Preview(name = "新增個人行程 · 大字體", widthDp = 320, heightDp = 900, fontScale = 1.5f)
@Composable
private fun CalendarEditorPreview() {
    ScoreTheme {
        Surface {
            EditorContent(null, LocalDate.of(2026, 11, 27), {}, { _, _ -> })
        }
    }
}
