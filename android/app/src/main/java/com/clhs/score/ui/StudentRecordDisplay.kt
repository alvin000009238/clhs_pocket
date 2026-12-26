package com.clhs.score.ui

import androidx.compose.runtime.Immutable
import com.clhs.score.data.AttendanceDetail
import com.clhs.score.data.MeritRecord
import com.clhs.score.data.RecordCategoryCount
import java.time.DateTimeException
import java.time.LocalDate

@Immutable
internal data class AttendanceDateGroup(val date: String, val records: List<AttendanceDetail>)

private val MERIT_REWARD_GROUPS = setOf("獎", "獎勵")
private val MERIT_PENALTY_GROUPS = setOf("懲", "懲處", "罰", "懲罰")
private val ATTENDANCE_EXCLUDED_CATEGORIES = setOf("全部", "合計", "總計", "總數", "總節數", "總節次", "總缺曠", "缺曠總計")
private val ATTENDANCE_PREFERRED_CATEGORIES = listOf("病假", "事假", "曠課")
private val RECORD_DATE_PATTERN = Regex("^(?:民國)?(\\d{2,4})[年/.-](\\d{1,2})[月/.-](\\d{1,2})(?:日)?(?:\\s*[（(].*[）)])?$")

internal enum class MeritFilter(val label: String) {
    ALL("全部"), REWARDS("獎勵"), PENALTIES("懲處");

    fun includes(record: MeritRecord): Boolean = when (this) {
        ALL -> true
        REWARDS -> record.group.trim() in MERIT_REWARD_GROUPS
        PENALTIES -> record.group.trim() in MERIT_PENALTY_GROUPS
    }
}

internal fun attendanceHighlights(summary: List<RecordCategoryCount>): List<RecordCategoryCount> {
    val categories = summary.filterNot { it.category.trim() in ATTENDANCE_EXCLUDED_CATEGORIES }
    return categories.sortedWith(
        compareBy<RecordCategoryCount> { ATTENDANCE_PREFERRED_CATEGORIES.indexOf(it.category.trim()).takeIf { index -> index >= 0 } ?: ATTENDANCE_PREFERRED_CATEGORIES.size }
            .thenByDescending { if (it.category.trim() in ATTENDANCE_PREFERRED_CATEGORIES) 0 else it.count },
    ).take(3)
}

internal fun attendanceDateGroups(details: List<AttendanceDetail>): List<AttendanceDateGroup> =
    details.groupBy { it.date }.entries
        .sortedWith(compareByDescending { recordDate(it.key) })
        .map { AttendanceDateGroup(it.key, it.value) }

private data class DatedMeritRecord(val record: MeritRecord, val date: LocalDate?)

internal fun sortMeritRecordsByDate(
    records: List<MeritRecord>,
    dateOf: (MeritRecord) -> LocalDate? = { recordDate(it.date) },
): List<MeritRecord> {
    val dates = records.map(dateOf)
    var alreadyLatestFirst = true
    for (index in 1 until dates.size) {
        if (compareValues(dates[index - 1], dates[index]) < 0) {
            alreadyLatestFirst = false
            break
        }
    }
    if (alreadyLatestFirst) return records

    return records.indices
        .map { index -> DatedMeritRecord(records[index], dates[index]) }
        .sortedWith(compareByDescending { it.date })
        .map { it.record }
}

internal fun recordDate(source: String): LocalDate? {
    val match = RECORD_DATE_PATTERN
        .matchEntire(source.trim()) ?: return null
    val (yearText, monthText, dayText) = match.destructured
    val year = yearText.toInt().let { if (it < 1000) it + 1911 else it }
    return try {
        LocalDate.of(year, monthText.toInt(), dayText.toInt())
    } catch (_: DateTimeException) {
        null
    }
}
