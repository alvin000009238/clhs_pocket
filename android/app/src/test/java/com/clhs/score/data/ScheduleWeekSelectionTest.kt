package com.clhs.score.data

import java.time.LocalDate
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ScheduleWeekSelectionTest {
    @Test
    fun includesBothBoundaryDates() {
        val option = week("1", "2026-07-13", "2026-07-19")

        assertSame(option, selectScheduleWeek(listOf(option), LocalDate.parse(option.startDate)))
        assertSame(option, selectScheduleWeek(listOf(option), LocalDate.parse(option.endDate)))
    }

    @Test
    fun keepsFirstMatchingOptionWhenValuesRepeat() {
        val first = week("1", "2026-07-13", "2026-07-19")
        val second = week("1", "2026-07-14", "2026-07-20")

        assertSame(first, selectScheduleWeek(listOf(first, second), LocalDate.parse("2026-07-16")))
    }

    @Test
    fun returnsNullWhenDifferentWeekValuesOverlapOnTargetDate() {
        val first = week("1", "2026-07-13", "2026-07-19")
        val second = week("2", "2026-07-19", "2026-07-25")

        assertNull(selectScheduleWeek(listOf(first, second), LocalDate.parse("2026-07-19")))
    }

    @Test
    fun skipsInvalidDatesAndReversedIntervals() {
        val invalidStart = week("invalid-start", "2026-02-30", "2026-03-01")
        val invalidEnd = week("invalid-end", "2026-03-01", "2026-02-30")
        val reversed = week("reversed", "2026-07-20", "2026-07-13")
        val valid = week("valid", "2026-07-13", "2026-07-19")

        assertSame(
            valid,
            selectScheduleWeek(
                listOf(invalidStart, invalidEnd, reversed, valid),
                LocalDate.parse("2026-07-16"),
            ),
        )
    }

    @Test
    fun parsesLegalYearsOutsideFourDigitRange() {
        val options = listOf(
            week("year-zero", "0000-01-01", "0000-01-07"),
            week("negative-year", "-0001-05-01", "-0001-05-07"),
            week("five-digit-year", "+10000-01-01", "+10000-01-07"),
        )
        val targets = listOf(
            LocalDate.of(0, 1, 4),
            LocalDate.of(-1, 5, 4),
            LocalDate.of(10_000, 1, 4),
        )

        options.zip(targets).forEach { (option, target) ->
            assertSame(option, selectScheduleWeek(options, target))
            assertSame(referenceSelectScheduleWeek(options, target), selectScheduleWeek(options, target))
        }
    }

    @Test
    fun matchesPreviousSelectionForValidInvalidDuplicateAndOverlappingInputs() {
        val boundaries = listOf(
            "2026-02-30",
            "2024-02-29",
            "2026-09-30",
            "2026-10-01",
            "2026-09-29",
            "2026-9-29",
            "2026-09-3x",
            "2026-09-00",
            "2026-01-01T00:00",
            "0000-01-01",
            "0001-03-08",
            "-0001-05-01",
            "9999-12-31",
            "+10000-01-01",
            "-999999999-01-01",
            "+999999999-12-31",
            "",
            "２０２６-０９-３０",
        )
        val targets = boundaries.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.distinct()
        val base = week("11", "2026-09-30", "2026-10-04")

        for (target in targets) {
            for (start in boundaries) {
                for (end in boundaries) {
                    for (value in listOf("11", "12")) {
                        val candidate = week(value, start, end)
                        val cases = listOf(
                            listOf(candidate),
                            listOf(base, candidate),
                            listOf(candidate, base),
                            listOf(base, candidate.copy(value = base.value)),
                        )
                        for (options in cases) {
                            val expected = referenceSelectScheduleWeek(options, target)
                            assertSame(
                                "target=$target options=$options",
                                expected,
                                selectScheduleWeek(options, target),
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun returnsNullWhenNoValidWeekMatches() {
        assertNull(
            selectScheduleWeek(
                listOf(week("1", "2026-07-13", "2026-07-19")),
                LocalDate.parse("2026-07-20"),
            ),
        )
    }

    private fun week(value: String, startDate: String, endDate: String) =
        ScheduleWeekOption("week $value", value, startDate, endDate)

    private fun referenceSelectScheduleWeek(
        options: List<ScheduleWeekOption>,
        targetDate: LocalDate,
    ): ScheduleWeekOption? =
        options
            .filter { option ->
                val start = runCatching { LocalDate.parse(option.startDate) }.getOrNull()
                val end = runCatching { LocalDate.parse(option.endDate) }.getOrNull()
                start != null && end != null && targetDate in start..end
            }
            .distinctBy { it.value }
            .singleOrNull()
}
