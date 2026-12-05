package com.clhs.score.ui.calendar

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.PersonalCalendarTime
import com.clhs.score.data.SCHOOL_COURSE_ZONE
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.theme.ScoreTheme
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.launch

private enum class EditorPicker { StartDate, EndDate, StartTime, EndTime }
private val editorDateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd")
private val editorTimeFormat = DateTimeFormatter.ofPattern("HH:mm")

internal fun calendarEditorInstant(time: LocalDateTime): Instant? {
    val zoned = time.atZone(SCHOOL_COURSE_ZONE)
    return zoned.toInstant().takeIf { zoned.toLocalDateTime() == time }
}

@Composable
internal fun CalendarEventEditor(
    original: PersonalCalendarEvent?,
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onSave: suspend (PersonalCalendarEvent, Boolean) -> Unit,
    canSave: Boolean = true,
    onRetryRead: (() -> Unit)? = null,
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
        val view = LocalView.current
        val darkStatusBarIcons = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkStatusBarIcons
            }
        }
        Surface(Modifier.fillMaxSize()) {
            EditorContent(original, initialDate, onDismiss, onSave, handleBack = true,
                canSave = canSave, onRetryRead = onRetryRead)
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
    canSave: Boolean = true,
    onRetryRead: (() -> Unit)? = null,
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
    val startInstant = if (allDay) null else calendarEditorInstant(startDate.atTime(startTime))
    val endInstant = if (allDay) null else calendarEditorInstant(endDate.atTime(endTime))
    val timeError = when {
        allDay -> "結束日期不得早於開始日期".takeIf { endDate < startDate }
        startInstant == null || endInstant == null -> "所選日期沒有這個時間，請調整開始或結束時間"
        !endInstant.isAfter(startInstant) -> "結束時間必須晚於開始時間"
        else -> null
    }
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
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surfaceContainerHigh,
        unfocusedContainerColor = colors.surfaceContainerLow,
        disabledContainerColor = colors.surfaceContainerLow,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.outlineVariant,
        disabledBorderColor = colors.outlineVariant,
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
            Button(
                enabled = canSave && !saving && title.isNotBlank() && timeError == null,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                onClick = {
                    val time = if (allDay) {
                        PersonalCalendarTime.AllDay(startDate.toString(), endDate.plusDays(1).toString())
                    } else {
                        PersonalCalendarTime.Timed(
                            checkNotNull(startInstant).toEpochMilli(),
                            checkNotNull(endInstant).toEpochMilli(),
                        )
                    }
                    val event = PersonalCalendarEvent(eventId, if (title == original?.title) title else title.trim(), time, location.trim(), note.trim())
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
            Modifier.widthIn(max = 540.dp).fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (onRetryRead != null) {
                Column {
                    Text("暫時無法讀取個人行程。", color = colors.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = onRetryRead) { Text("重試") }
                }
            }
            if (saveFailed) {
                Text("無法儲存行程，請再試一次。",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            }
            CalendarEditorField(
                title, { title = it.take(maxOf(PersonalCalendarEvent.TITLE_LIMIT, original?.title?.length ?: 0)) },
                label = "行程名稱", enabled = !saving,
                textStyle = MaterialTheme.typography.titleLarge,
                colors = fieldColors,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("日期與時間", Modifier.padding(start = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("全天", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(
                                checked = allDay,
                                onCheckedChange = { allDay = it },
                                enabled = !saving,
                                modifier = Modifier.semantics { contentDescription = "全天行程" },
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
                        EditorDateRow("開始", startDate, if (allDay) null else startTime, !saving,
                            onDate = { picker = EditorPicker.StartDate }, onTime = { picker = EditorPicker.StartTime })
                        Spacer(Modifier.height(8.dp))
                        EditorDateRow("結束", endDate, if (allDay) null else endTime, !saving,
                            onDate = { picker = EditorPicker.EndDate }, onTime = { picker = EditorPicker.EndTime })
                        if (timeError != null) Text(
                            timeError,
                            Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("行程細節", Modifier.padding(start = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                CalendarEditorField(
                    location, { location = it.take(PersonalCalendarEvent.LOCATION_LIMIT) },
                    label = "地點（選填）", enabled = !saving,
                    colors = fieldColors,
                )
                CalendarEditorField(
                    note, { note = it.take(PersonalCalendarEvent.NOTE_LIMIT) },
                    label = "備註（選填）", multiline = true, enabled = !saving,
                    colors = fieldColors,
                )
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
private fun CalendarEditorField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    colors: TextFieldColors,
    multiline: Boolean = false,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.padding(start = 4.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value, onValueChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
            enabled = enabled, singleLine = !multiline,
            minLines = if (multiline) 2 else 1, maxLines = if (multiline) 6 else 1,
            textStyle = textStyle, shape = MaterialTheme.shapes.large, colors = colors,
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
    val dateLabel = date.format(editorDateFormat)
    val pickerPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(onClick = onDate, enabled = enabled, contentPadding = pickerPadding, modifier = Modifier.semantics {
                contentDescription = "$label 日期 $dateLabel"
            }) {
                OutlinedRoundedSymbol("event", size = 18.dp, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(dateLabel)
            }
            if (time != null) {
                val timeLabel = time.format(editorTimeFormat)
                FilledTonalButton(onClick = onTime, enabled = enabled, contentPadding = pickerPadding, modifier = Modifier.semantics {
                    contentDescription = "$label 時間 $timeLabel"
                }) {
                    OutlinedRoundedSymbol("schedule", size = 18.dp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(timeLabel)
                }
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

@Preview(name = "編輯定時行程 · 深色大字體", widthDp = 320, heightDp = 900, fontScale = 1.5f,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CalendarTimedEditorPreview() {
    val date = LocalDate.of(2026, 11, 27)
    val start = date.atTime(16, 30).atZone(SCHOOL_COURSE_ZONE).toInstant()
    val event = PersonalCalendarEvent(
        id = "preview",
        title = "社團期末彩排",
        time = PersonalCalendarTime.Timed(start.toEpochMilli(), start.plusSeconds(5400).toEpochMilli()),
        location = "活動中心",
        note = "帶樂譜和水壺",
    )
    ScoreTheme {
        Surface {
            EditorContent(event, date, {}, { _, _ -> })
        }
    }
}
