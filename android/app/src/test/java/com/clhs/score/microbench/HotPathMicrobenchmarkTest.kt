package com.clhs.score.microbench

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.clhs.score.data.CachedGradeReport
import com.clhs.score.data.FakeData
import com.clhs.score.data.FakeScheduleData
import com.clhs.score.data.GradeReport
import com.clhs.score.data.MockGradeSystem
import com.clhs.score.data.ScheduleReport
import com.clhs.score.data.ScheduleScope
import com.clhs.score.data.SchoolAnnouncementParser
import com.clhs.score.data.SchoolCalendarIcsParser
import com.clhs.score.data.SchoolJson
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.StudentRecordsParser
import com.clhs.score.data.WeatherLocation
import com.clhs.score.data.YouBikeStation
import com.clhs.score.data.buildGradeAnalysis
import com.clhs.score.data.compareScheduleItems
import com.clhs.score.data.matchLocalWeatherLocations
import com.clhs.score.data.parseGradeReport
import com.clhs.score.data.parseScheduleItemsOrNull
import com.clhs.score.data.parseYouBikeSnapshot
import com.clhs.score.data.testGradeCacheStore
import com.clhs.score.data.testScheduleSnapshotStore
import com.clhs.score.data.toCachedGradeReport
import com.clhs.score.domain.overview.OverviewLayoutEngine
import com.clhs.score.domain.overview.calendarOverviewItems
import com.clhs.score.domain.overview.defaultOverviewWidgets
import com.clhs.score.domain.overview.overviewClockDelayMillis
import com.clhs.score.domain.overview.overviewContext
import com.clhs.score.domain.overview.scheduleOverviewHero
import com.clhs.score.domain.overview.scheduleOverviewItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Isolated JVM microbenchmark suite covering hot CPU & serialization paths.
 *
 * Gated out of normal `:app:test*UnitTest` runs by default; execute via:
 * `.\gradlew.bat :app:testDemoDebugUnitTest -PenableMicrobenchmarks=true --tests "com.clhs.score.microbench.HotPathMicrobenchmarkTest"`
 */
class HotPathMicrobenchmarkTest {

    @Volatile
    private var blackhole: Any? = null

    data class BenchmarkResult(
        val name: String,
        val batchSize: Int,
        val iterations: Int,
        val medianUs: Double,
        val p90Us: Double,
        val p95Us: Double,
        val p99Us: Double,
        val minUs: Double,
        val maxUs: Double,
        val meanUs: Double,
        val stddevUs: Double,
        val opsPerSecMedian: Double,
    )

    @Test
    fun runHotPathMicrobenchmarks() {
        val androidRoot = findAndroidRoot()
        val nowInstant = Instant.parse("2026-10-15T02:30:00Z")
        val nowLocal = LocalDateTime.of(2026, 10, 15, 10, 30)
        val today = nowLocal.toLocalDate()

        // --- Fixtures ---
        val gradeJson = buildRealisticGradeJson()
        val scheduleJson = buildRealisticScheduleJson()
        val semesterSchedule = FakeScheduleData.report("114_1", "230", ScheduleScope.SEMESTER, today)
        val weekSchedule = FakeScheduleData.report("114_1", "230", ScheduleScope.CURRENT_WEEK, today)
        val currentGradeReport = FakeData.latestReport()
        val previousGradeReport = FakeData.previousReport()
        val cachedGradeReport = currentGradeReport.toCachedGradeReport()
        val cachedGradeJson = SchoolJson.encodeToString(cachedGradeReport)
        val scheduleReportJson = SchoolJson.encodeToString(weekSchedule)

        val icsPayload = buildRealisticIcs(eventCount = 120, recurringCount = 15)
        val parsedCalendar = SchoolCalendarIcsParser.parse(icsPayload)
        val sortedCalendarEvents = parsedCalendar.events.sortedBy { it.start }
        val deadlines = sortedCalendarEvents.flatMap { listOf(it.start, it.endExclusive) }

        val announcementPageJson = buildAnnouncementPageJson(20)
        val announcementHomeHtml = buildAnnouncementFilterHtml(unitCount = 30, categoryCount = 12)
        val announcementDetailJson = buildAnnouncementDetailJson()

        val studentSemestersJson = """[{"Year":115,"Term":1,"YearTermInfoFullName":"115 上"},{"Year":114,"Term":2,"YearTermInfoFullName":"114 下"},{"Year":114,"Term":1,"YearTermInfoFullName":"114 上"},{"Year":113,"Term":2,"YearTermInfoFullName":"113 下"},{"Year":113,"Term":1,"YearTermInfoFullName":"113 上"}]"""
        val attendanceDetailsJson = buildAttendanceDetailsJson(24)
        val meritsJson = buildMeritsJson(20)

        val youBike500Json = buildYouBikeFeedJson(500)
        val weatherLocationsJson = Files.readString(androidRoot.resolve("app/src/main/assets/weather_locations.json"))
        val weatherLocations = SchoolJson.decodeFromString<List<WeatherLocation>>(weatherLocationsJson)

        val defaultWidgets = defaultOverviewWidgets()
        val simulatorReport = MockGradeSystem.generateReport(
            customScores = listOf(84.0, 78.0, 92.0, 88.0, 73.0, 81.0, 70.0),
        )

        val results = mutableListOf<BenchmarkResult>()

        results += measure("parseGradeReport_7subjects", targetBatchMs = 15.0) {
            parseGradeReport(gradeJson)
        }
        results += measure("parseScheduleItems_40slots", targetBatchMs = 15.0) {
            parseScheduleItemsOrNull(scheduleJson)
        }
        results += measure("compareScheduleItems_40slots", targetBatchMs = 10.0) {
            compareScheduleItems(semesterSchedule.items, weekSchedule.items)
        }
        results += measure("studentRecords_parseAll", targetBatchMs = 15.0) {
            val s = StudentRecordsParser.semesters(studentSemestersJson)
            val a = StudentRecordsParser.attendanceDetails(attendanceDetailsJson)
            val m = StudentRecordsParser.merits(meritsJson)
            s.size + a.size + m.size
        }
        results += measure("announcement_parsePage20", targetBatchMs = 15.0) {
            SchoolAnnouncementParser.parsePage(announcementPageJson, nowInstant)
        }
        results += measure("announcement_parseFilterHtml", targetBatchMs = 15.0) {
            SchoolAnnouncementParser.parseFilterOptions(announcementHomeHtml)
        }
        results += measure("announcement_parseDetailHtmlClean", targetBatchMs = 20.0) {
            SchoolAnnouncementParser.parseDetail(announcementDetailJson, "45072", "公告")
        }
        results += measure("schoolCalendar_biweeklyIcs120", targetBatchMs = 20.0) {
            SchoolCalendarIcsParser.parse(icsPayload)
        }
        results += measure("json_gradeReportRoundTrip", targetBatchMs = 15.0) {
            val decoded = SchoolJson.decodeFromString<CachedGradeReport>(cachedGradeJson)
            SchoolJson.encodeToString(decoded)
        }
        results += measure("json_scheduleReportRoundTrip", targetBatchMs = 15.0) {
            val decoded = SchoolJson.decodeFromString<ScheduleReport>(scheduleReportJson)
            SchoolJson.encodeToString(decoded)
        }
        results += measure("overview_perMinuteRecompute120Events", targetBatchMs = 15.0) {
            val ctx = overviewContext(weekSchedule, nowLocal)
            val sItems = scheduleOverviewItems(weekSchedule, nowLocal)
            val cItems = calendarOverviewItems(sortedCalendarEvents, nowLocal)
            val hero = scheduleOverviewHero(weekSchedule, nowLocal)
            val delay = overviewClockDelayMillis(nowLocal, deadlines, deadlines.take(10))
            val layout = OverviewLayoutEngine.pack(defaultWidgets, columns = 4)
            ctx.ordinal + sItems.size + cItems.size + (hero?.courseName?.length ?: 0) + delay.toInt() + layout.size
        }
        results += measure("gradeAnalysis_withComparison", targetBatchMs = 15.0) {
            buildGradeAnalysis(currentGradeReport, previousGradeReport)
        }
        results += measure("gradeSimulator_calculate", targetBatchMs = 10.0) {
            SimulatorCredits.calculate(
                simulatorReport.subjects,
                credits = mapOf("國文" to 4, "英文" to 4, "數學" to 4, "自然" to 4, "社會" to 2, "地理" to 2, "歷史" to 2),
            )
        }
        results += measure("gradeSimulator_infer7Subjects", targetBatchMs = 25.0) {
            SimulatorCredits.infer(simulatorReport.subjects, simulatorReport.examSummary)
        }
        results += measure("youBike_parse500Stations", targetBatchMs = 20.0) {
            parseYouBikeSnapshot(youBike500Json, nowInstant, YouBikeStation.SCHOOL.id)
        }
        results += measure("weather_catalogDecodeAndSearch", targetBatchMs = 20.0) {
            val decoded = SchoolJson.decodeFromString<List<WeatherLocation>>(weatherLocationsJson)
            matchLocalWeatherLocations(decoded, "桃園 中壢")
        }
        results += measure("weather_catalogSearchOnly", targetBatchMs = 10.0) {
            matchLocalWeatherLocations(weatherLocations, "桃園 中壢")
        }

        // --- Persistence / Store benchmarks (32 weeks in ScheduleSnapshotStore + DataStore file read/write) ---
        val tempDir = Files.createTempDirectory("clhs-microbench-").toFile()
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val snapshotStore = testScheduleSnapshotStore { nowLocal }
            runBlocking {
                for (w in 0 until 32) {
                    val d = today.minusWeeks((31 - w).toLong())
                    val wk = FakeScheduleData.report("114_1", "230", ScheduleScope.CURRENT_WEEK, d)
                    snapshotStore.save("DEMO-000", wk, automatic = true, shouldCommit = { true }, baseline = semesterSchedule, capturedAt = 1_000_000L + w)
                }
            }
            results += measure("scheduleSnapshotStore_selectedOverview_32weeks", targetBatchMs = 15.0) {
                runBlocking { snapshotStore.selected("DEMO-000", "overview") }
            }
            var saveCounter = 0L
            results += measure("scheduleSnapshotStore_saveWeek_32weeks", targetBatchMs = 20.0, maxBatch = 20) {
                saveCounter++
                runBlocking {
                    snapshotStore.save("DEMO-000", weekSchedule, automatic = true, shouldCommit = { true }, baseline = semesterSchedule, capturedAt = 2_000_000L + saveCounter)
                }
            }

            val prefsStore = PreferenceDataStoreFactory.create(scope = dataStoreScope) {
                tempDir.resolve("bench_grade_cache.preferences_pb")
            }
            val cacheStore = testGradeCacheStore(prefsStore, {})
            runBlocking {
                cacheStore.saveGradeReport("DEMO-000", "114_1", "114_1_E4", currentGradeReport) { true }
            }
            results += measure("gradeCacheStore_loadGradeReport", targetBatchMs = 15.0) {
                runBlocking { cacheStore.loadGradeReport("DEMO-000", "114_1", "114_1_E4") }
            }
            results += measure("gradeCacheStore_saveGradeReport", targetBatchMs = 20.0, maxBatch = 20) {
                runBlocking { cacheStore.saveGradeReport("DEMO-000", "114_1", "114_1_E4", currentGradeReport) { true } }
            }
        } finally {
            dataStoreScope.cancel()
            tempDir.deleteRecursively()
        }

        // Write report to android/build/microbench-results.json
        val outFile = androidRoot.resolve("build/microbench-results.json")
        Files.createDirectories(outFile.parent)
        Files.writeString(outFile, formatJsonReport(results))

        val summary = buildString {
            appendLine("=== JVM MICROBENCHMARK BASELINE ===")
            appendLine(String.format(Locale.ROOT, "%-42s %6s %10s %10s %10s %10s %10s %12s",
                "Benchmark", "Batch", "Median(us)", "P90(us)", "P95(us)", "P99(us)", "StdDev", "Ops/s"))
            for (r in results) {
                appendLine(String.format(Locale.ROOT, "%-42s %6d %10.2f %10.2f %10.2f %10.2f %10.2f %12.1f",
                    r.name, r.batchSize, r.medianUs, r.p90Us, r.p95Us, r.p99Us, r.stddevUs, r.opsPerSecMedian))
            }
        }
        println(summary)
        assertTrue(results.isNotEmpty())
    }

    private inline fun measure(
        name: String,
        targetBatchMs: Double = 15.0,
        warmupMs: Long = 500L,
        iterations: Int = 40,
        maxBatch: Int = 20_000,
        crossinline op: () -> Any?,
    ): BenchmarkResult {
        // Warmup until at least warmupMs and 30 iterations
        val warmupDeadline = System.nanoTime() + warmupMs * 1_000_000L
        var warmupOps = 0
        var singleProbeNs = 0L
        while (System.nanoTime() < warmupDeadline || warmupOps < 30) {
            val t0 = System.nanoTime()
            blackhole = op()
            val dt = System.nanoTime() - t0
            singleProbeNs = if (singleProbeNs == 0L) dt else (singleProbeNs * 3 + dt) / 4
            warmupOps++
        }

        val targetBatchNs = (targetBatchMs * 1_000_000.0).toLong()
        val batchSize = if (singleProbeNs <= 0L) maxBatch
        else (targetBatchNs / singleProbeNs).toInt().coerceIn(1, maxBatch)

        val samplesUs = DoubleArray(iterations)
        for (i in 0 until iterations) {
            val t0 = System.nanoTime()
            var acc = 0
            for (j in 0 until batchSize) {
                val res = op()
                blackhole = res
                acc = acc xor (res?.hashCode() ?: 0)
            }
            val dtNs = System.nanoTime() - t0
            blackhole = acc
            samplesUs[i] = (dtNs.toDouble() / batchSize) / 1_000.0
        }

        val sorted = samplesUs.sortedArray()
        val median = percentile(sorted, 0.50)
        val p90 = percentile(sorted, 0.90)
        val p95 = percentile(sorted, 0.95)
        val p99 = percentile(sorted, 0.99)
        val mean = samplesUs.average()
        val variance = if (samplesUs.size > 1) {
            samplesUs.sumOf { (it - mean) * (it - mean) } / (samplesUs.size - 1)
        } else 0.0
        val stddev = sqrt(variance)
        val opsPerSec = if (median > 0.0) 1_000_000.0 / median else 0.0

        return BenchmarkResult(
            name = name,
            batchSize = batchSize,
            iterations = iterations,
            medianUs = median,
            p90Us = p90,
            p95Us = p95,
            p99Us = p99,
            minUs = sorted.first(),
            maxUs = sorted.last(),
            meanUs = mean,
            stddevUs = stddev,
            opsPerSecMedian = opsPerSec,
        )
    }

    private fun percentile(sorted: DoubleArray, q: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val pos = q * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = ceil(pos).toInt()
        val frac = pos - lo
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    }

    private fun formatJsonReport(results: List<BenchmarkResult>): String {
        val items = results.joinToString(",\n") { r ->
            String.format(
                Locale.ROOT,
                """  {
    "name": "%s",
    "batch_size": %d,
    "iterations": %d,
    "median_us": %.3f,
    "p90_us": %.3f,
    "p95_us": %.3f,
    "p99_us": %.3f,
    "min_us": %.3f,
    "max_us": %.3f,
    "mean_us": %.3f,
    "stddev_us": %.3f,
    "ops_per_sec_median": %.2f
  }""",
                r.name, r.batchSize, r.iterations, r.medianUs, r.p90Us, r.p95Us, r.p99Us,
                r.minUs, r.maxUs, r.meanUs, r.stddevUs, r.opsPerSecMedian,
            )
        }
        return "[\n$items\n]\n"
    }

    private fun findAndroidRoot(): Path {
        var current = Paths.get("").toAbsolutePath()
        while (true) {
            if (Files.exists(current.resolve("settings.gradle.kts")) &&
                Files.exists(current.resolve("app/src/main/java/com/clhs/score/MainActivity.kt"))
            ) {
                return current
            }
            current = current.parent ?: error("Unable to locate Android project root")
        }
    }

    private fun buildRealisticGradeJson(): String {
        val subjects = listOf("國語文", "英語文", "數學", "物理", "化學", "歷史", "地理")
        val subjectEntries = subjects.mapIndexed { idx, name ->
            val score = 72.0 + idx * 3.1
            val avg = 70.5 + idx * 1.2
            """{"SubjectName":"$name","ScoreDisplay":"${"%.2f".format(Locale.ROOT, score)}","Score":$score,"ClassAVGScoreDisplay":"${"%.2f".format(Locale.ROOT, avg)}","ClassAVGScore":$avg,"ClassRank":${5 + idx},"ClassRankCount":38,"YearRank":${30 + idx * 4},"YearRankCount":226,"YearTermDisplay":"114學年度 第1學期","Flunk":false,"Is缺考":false,"Is作弊":false,"Year":114,"Term":"1","ExamName":"期末考","YearTermItem":{"TermText":"第 1 學期"}}"""
        }.joinToString(",")
        val stdEntries = subjects.map { name ->
            """{"SubjectName":"$name","頂標":91.0,"前標":84.0,"均標":76.0,"後標":68.0,"底標":55.0,"標準差":11.2,"大於90Count":4,"大於80Count":9,"大於70Count":12,"大於60Count":8,"大於50Count":3,"大於40Count":1,"大於30Count":1,"大於20Count":0,"大於10Count":0,"大於0Count":0}"""
        }.joinToString(",")
        return """{"Message":"OK","Result":{"StudentNo":"DEMO-000","StudentName":"範例學生","StudentClassName":"高二30班","StudentSeatNo":"12","GetDataTimeDisplay":"2026/10/15 10:00","Show班級排名":true,"Show班級排名人數":true,"Show類組排名":true,"Show類組排名人數":true,"ExamItem":{"Year":114,"Term":"1","ExamName":"期末考","TotalScoreDisplay":"1780.00","AVGScoreDisplay":"80.91","ClassRank":7.0,"ClassCount":38,"類組排名":38.0,"類組排名Count":226,"FlunkCount":0},"SubjectExamInfoList":[$subjectEntries],"成績五標List":[$stdEntries]}}"""
    }

    private fun buildRealisticScheduleJson(): String {
        val items = FakeScheduleData.report("114_1", "230", ScheduleScope.SEMESTER, LocalDate.of(2026, 10, 15)).items
        val rows = items.joinToString(",") { item ->
            """{"SubjectName":"${item.subjectName}","WeekDay":${item.dayOfWeek},"SectionSeq":${item.period},"TeacherNameDisplay":"${item.teacherName}","ClassroomName":"${item.classroom}"}"""
        }
        return """{"Data":[$rows]}"""
    }

    private fun buildRealisticIcs(eventCount: Int, recurringCount: Int): String = buildString {
        appendLine("BEGIN:VCALENDAR")
        appendLine("VERSION:2.0")
        appendLine("PRODID:-//CLHS//Calendar//ZH")
        appendLine("X-WR-TIMEZONE:Asia/Taipei")
        val baseDate = LocalDate.of(2026, 10, 1)
        for (i in 0 until eventCount) {
            val d = baseDate.plusDays((i % 90).toLong())
            val ds = d.toString().replace("-", "")
            appendLine("BEGIN:VEVENT")
            appendLine("UID:evt-$i@clhs.tyc.edu.tw")
            if (i % 3 == 0) {
                val end = d.plusDays(1).toString().replace("-", "")
                appendLine("DTSTART;VALUE=DATE:$ds")
                appendLine("DTEND;VALUE=DATE:$end")
            } else {
                appendLine("DTSTART:${ds}T010000Z")
                appendLine("DTEND:${ds}T030000Z")
            }
            appendLine("SUMMARY:校務會議與段考準備活動 #$i")
            if (i % 2 == 0) appendLine("LOCATION:中壢高中活動中心 ${i % 5 + 1} 樓")
            appendLine("END:VEVENT")
        }
        for (r in 0 until recurringCount) {
            appendLine("BEGIN:VEVENT")
            appendLine("UID:rec-$r@clhs.tyc.edu.tw")
            appendLine("DTSTART;VALUE=DATE:20260901")
            appendLine("RRULE:FREQ=WEEKLY")
            appendLine("SUMMARY:每週例行集會 #$r")
            appendLine("END:VEVENT")
        }
        appendLine("END:VCALENDAR")
    }

    private fun buildAnnouncementPageJson(count: Int): String {
        val rows = (0 until count).joinToString(",") { i ->
            """{"newsId":"${45000 + i}","top":${if (i < 2) 1 else 0},"time":"2026/10/${"%02d".format(Locale.ROOT, (i % 28) + 1)}","attr":"1","attr_name":"公告","title":"高二第${i + 1}次段考及校內重要通知公告事項","unit":"399","unit_name":"教務處","issuer":"100103","name":"教學組","content_type":"content","content":null}"""
        }
        return """[{"pageNum":0,"maxRows":$count,"totalPages":120},$rows]"""
    }

    private fun buildAnnouncementFilterHtml(unitCount: Int, categoryCount: Int): String = buildString {
        append("<html><body><select class='select-unit-x'>")
        for (i in 1..unitCount) append("<option value='$i'>行政單位$i</option>")
        append("</select><select class='select-attr-x'>")
        for (i in 1..categoryCount) append("<option value='$i'>公告分類$i</option>")
        append("</select></body></html>")
    }

    private fun buildAnnouncementDetailJson(): String {
        val html = buildString {
            append("<script>alert(1)</script>")
            append("<h1><span>重要考試公告</span></h1>")
            repeat(8) { i ->
                append("<p><strong>第${i + 1}項說明</strong>：請同學留意 <a href=\"/notice/$i\">詳細規定</a> 與 <a href=\"javascript:void(0)\">無效連結</a>。</p>")
                append("<ul><li>高一、高二請依規定時間至指定教室應試。</li><li>禁止攜帶未經許可之電子產品入場。</li></ul>")
            }
            append("<img src=\"/ischool/static/image/news.jpg\" alt=\"公告圖片\">")
            append("<table><tr><td>節次</td><td>科目</td></tr><tr><td>1</td><td>國文</td></tr></table>")
        }
        val encoded = java.net.URLEncoder.encode(html, "UTF-8").replace("+", "%20")
        return """[{"rcode":200,"newsId":"45072","time":"2026-10-15 08:30:00","title":"第二次段考考程與注意事項","unit":"教務處","issuer":"教學組","content":"$encoded","content_type":"content","attachedfile":"[[\"opaque\",245760,\"%u8003%u7A0B%u8868.pdf\"],[\"opaque\",102400,\"%u7BC4%u570D.pdf\"]]"}]"""
    }

    private fun buildAttendanceDetailsJson(count: Int): String {
        val rows = (0 until count).joinToString(",") { i ->
            """{"AbsentDateDisplayText":"115/10/${"%02d".format(Locale.ROOT, (i % 28) + 1)}","AbsentText":"病假","AbsentCount":2,"SectionListDisplay":"一、二","AbsentSectionList":[{"SectionName":"一","AbsentText":"病假","Remark":"已核准"},{"SectionName":"二","AbsentText":"病假","Remark":""}]}"""
        }
        return """{"Status":"Success","Result":{"absentDetailList":[$rows]}}"""
    }

    private fun buildMeritsJson(count: Int): String {
        val rows = (0 until count).joinToString(",") { i ->
            """{"MertiPenaltyText":"嘉獎","MertiPenaltyType":"獎","MertiPenaltyCount":1,"MertipenaltyReason":"協助校慶活動服務表現優良 #$i","MeritPenaltyDateDisplayString":"115/10/${"%02d".format(Locale.ROOT, (i % 28) + 1)}","MeritPenaltyCheckDateDisplayString":"115/10/28","MertipenaltyCleanDateDisplayString":null,"MertipenaltyYearTerm":"115上"}"""
        }
        return """{"Status":"Success","Result":[$rows]}"""
    }

    private fun buildYouBikeFeedJson(stationCount: Int): String = buildString {
        append('[')
        for (i in 0 until stationCount) {
            if (i > 0) append(',')
            val no = if (i == stationCount / 2) YouBikeStation.SCHOOL.id else "500999${"%03d".format(Locale.ROOT, i)}"
            append("""{"station_no":"$no","name_tw":"中壢高中站$i","district_tw":"中壢區","address_tw":"中央西路二段${i}號","parking_spaces":52,"available_spaces":12,"empty_spaces":40,"status":1,"available_spaces_detail":{"yb2":8,"eyb":4},"updated_at":"2026-10-02 12:43:03"}""")
        }
        append(']')
    }
}
