package com.clhs.score.ui

import com.clhs.score.data.AttendanceDetail
import com.clhs.score.data.MeritRecord
import com.clhs.score.data.RecordCategoryCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Collections
import java.util.Random

class StudentRecordDisplayTest {
    @Test
    fun highlightsUseOnlyProvidedCategoriesAndNeverSubstituteTotalsForMissingCategories() {
        val summary = listOf(
            RecordCategoryCount("合計", 20),
            RecordCategoryCount("遲到", 5),
            RecordCategoryCount("病假", 0),
            RecordCategoryCount("公假", 8),
        )
        assertEquals(listOf(summary[2], summary[3], summary[1]), attendanceHighlights(summary))
        assertEquals(emptyList<RecordCategoryCount>(), attendanceHighlights(listOf(summary[0])))
        assertEquals(listOf(summary[1]), attendanceHighlights(listOf(RecordCategoryCount("全部", 20), summary[1])))
    }

    @Test
    fun datesSortAcrossRocAndGregorianYearsWithoutDroppingDuplicatesOrUnknownDates() {
        val dates = listOf("114/12/31", "校方日期待確認", "2026-10-21", "115年10月22日", "2026-10-21", "115/02/30")
        val records = dates.map { AttendanceDetail(it, "病假", 1, "第 2 節") }
        val groups = attendanceDateGroups(records)
        assertEquals(listOf("115年10月22日", "2026-10-21", "114/12/31", "校方日期待確認", "115/02/30"), groups.map { it.date })
        assertEquals(2, groups[1].records.size)
        assertEquals(records.size, groups.sumOf { it.records.size })
        assertEquals(LocalDate.of(2026, 10, 21), recordDate("115/10/21"))
        assertEquals(LocalDate.of(2026, 10, 21), recordDate("2026/10/21"))
        assertNull(recordDate("10/21"))
        assertNull(recordDate("115/02/30"))
    }

    @Test
    fun meritFiltersUseOfficialGroupAndKeepUnknownGroupsInAll() {
        fun record(group: String) = MeritRecord("115/10/21", "", "", "校方類別", 1, "示範事由", "115-1", group)
        assertTrue(MeritFilter.REWARDS.includes(record("獎")))
        assertTrue(MeritFilter.REWARDS.includes(record("獎勵")))
        assertTrue(MeritFilter.PENALTIES.includes(record("懲")))
        assertTrue(MeritFilter.PENALTIES.includes(record("懲處")))
        assertFalse(MeritFilter.REWARDS.includes(record("待確認")))
        assertFalse(MeritFilter.PENALTIES.includes(record("")))
        assertTrue(MeritFilter.ALL.includes(record("待確認")))
        assertTrue(MeritFilter.ALL.includes(record("")))
    }

    @Test
    fun meritDateSortMatchesComparatorAndParsesEachFilteredRecordOnce() {
        for (size in listOf(100, 500, 2_000)) {
            for (newestFirst in listOf(true, false)) {
                val input = meritRecords(size, newestFirst)
                for (filter in MeritFilter.entries) {
                    val selected = input.filter(filter::includes)
                    var parsedCount = 0
                    val actual = sortMeritRecordsByDate(selected) { record ->
                        parsedCount++
                        recordDate(record.date)
                    }
                    val expected = selected.sortedWith(compareByDescending { recordDate(it.date) })
                    assertEquals("Equivalent output for $size records, newestFirst=$newestFirst, filter=$filter", expected, actual)
                    assertEquals("One date parse per selected record", selected.size, parsedCount)
                }
            }
        }
    }

    @Test
    fun meritDateSortKeepsEqualDateInputOrderAndPlacesInvalidDatesLast() {
        val records = listOf(
            merit("115/10/22", "較新先到"),
            merit("115/10/21", "同日先到"),
            merit("校方日期待確認", "無效日期先到"),
            merit("115/10/21", "同日後到"),
            merit("115/02/30", "無效日期後到"),
            merit("114/12/31", "較舊"),
        )
        val expected = records.sortedWith(compareByDescending { recordDate(it.date) })
        assertEquals(expected, sortMeritRecordsByDate(records))
        assertEquals(listOf("較新先到", "同日先到", "同日後到", "較舊", "無效日期先到", "無效日期後到"),
            sortMeritRecordsByDate(records).map { it.reason })
    }

    private fun meritRecords(size: Int, newestFirst: Boolean): List<MeritRecord> {
        val order = (0 until size).toMutableList()
        if (newestFirst) order.reverse() else Collections.shuffle(order, Random(0x10_5eedL + size))
        val base = LocalDate.of(2024, 1, 1)
        return order.map { rank ->
            val date = base.plusDays(rank.toLong())
            MeritRecord(
                date = "%03d/%02d/%02d".format(java.util.Locale.ROOT, date.year - 1911, date.monthValue, date.dayOfMonth),
                checkDate = "",
                cleanDate = "",
                category = "官方分類-$rank",
                count = 1,
                reason = "測試紀錄-$rank",
                yearTerm = "115上",
                group = when (rank % 3) { 0 -> "獎"; 1 -> "懲"; else -> "未知" },
            )
        }
    }

    private fun merit(date: String, reason: String) = MeritRecord(date, "", "", "校方類別", 1, reason, "115上", "獎")
}
