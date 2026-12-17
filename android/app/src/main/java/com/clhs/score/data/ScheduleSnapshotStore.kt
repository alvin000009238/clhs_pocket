package com.clhs.score.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime

@Entity(tableName = "schedule_snapshots", foreignKeys = [ForeignKey(
    entity = ScheduleSnapshotRow::class, parentColumns = ["id"], childColumns = ["semesterId"], onDelete = ForeignKey.CASCADE,
)], indices = [Index("semesterId"), Index(value = ["studentNo", "cacheKey", "capturedAt"]),
    Index(value = ["studentNo", "yearTerm", "classNo", "weekStart"])])
internal data class ScheduleSnapshotRow(
    @PrimaryKey val id: String,
    val studentNo: String,
    val cacheKey: String,
    val yearTerm: String,
    val classNo: String,
    val weekStart: String?,
    val capturedAt: Long,
    val reportJson: String,
    val semesterId: String?,
    val baselineOnly: Boolean = false,
)

@Entity(tableName = "schedule_pointers", primaryKeys = ["studentNo", "purpose"], foreignKeys = [ForeignKey(
    entity = ScheduleSnapshotRow::class, parentColumns = ["id"], childColumns = ["snapshotId"], onDelete = ForeignKey.CASCADE,
)], indices = [Index("snapshotId")])
internal data class ScheduleSnapshotPointer(val studentNo: String, val purpose: String, val snapshotId: String)

@Entity(tableName = "schedule_imports")
internal data class ScheduleImportMarker(@PrimaryKey val studentNo: String)

internal data class ScheduleSnapshotMeta(
    val id: String,
    val studentNo: String,
    val cacheKey: String,
    val weekStart: String?,
    val capturedAt: Long,
    val semesterId: String?,
    val baselineOnly: Boolean,
)

@Dao
internal abstract class ScheduleSnapshotDao {
    @Query("SELECT * FROM schedule_snapshots WHERE studentNo = :student")
    abstract suspend fun rows(student: String): List<ScheduleSnapshotRow>
    @Query("SELECT id, studentNo, cacheKey, weekStart, capturedAt, semesterId, baselineOnly FROM schedule_snapshots WHERE studentNo = :student")
    abstract suspend fun rowMeta(student: String): List<ScheduleSnapshotMeta>
    @Query("SELECT * FROM schedule_snapshots WHERE id = :id LIMIT 1")
    abstract suspend fun rowById(id: String): ScheduleSnapshotRow?
    @Query("SELECT * FROM schedule_snapshots WHERE studentNo = :student AND id = :id LIMIT 1")
    abstract suspend fun rowForStudentById(student: String, id: String): ScheduleSnapshotRow?
    @Query("SELECT * FROM schedule_snapshots WHERE id IN (:ids)")
    abstract suspend fun rowsByIds(ids: List<String>): List<ScheduleSnapshotRow>
    @Query("SELECT * FROM schedule_snapshots WHERE studentNo = :student AND cacheKey = :cacheKey AND baselineOnly = 0 ORDER BY capturedAt DESC")
    abstract suspend fun rowsForCacheKey(student: String, cacheKey: String): List<ScheduleSnapshotRow>
    @Query("SELECT * FROM schedule_snapshots WHERE studentNo = :student AND cacheKey = :cacheKey AND baselineOnly = 0 ORDER BY capturedAt DESC LIMIT 1")
    abstract suspend fun latestRowForCacheKey(student: String, cacheKey: String): ScheduleSnapshotRow?
    @Query("SELECT * FROM schedule_snapshots WHERE studentNo = :student AND cacheKey = :cacheKey AND baselineOnly = 0 AND ((:weekStart IS NULL AND weekStart IS NULL) OR weekStart = :weekStart) ORDER BY capturedAt DESC LIMIT 1")
    abstract suspend fun latestRowForSelection(student: String, cacheKey: String, weekStart: String?): ScheduleSnapshotRow?
    @Query("SELECT * FROM schedule_pointers")
    abstract suspend fun pointers(): List<ScheduleSnapshotPointer>
    @Query("SELECT * FROM schedule_pointers WHERE purpose = :purpose LIMIT 1")
    abstract suspend fun pointerByPurpose(purpose: String): ScheduleSnapshotPointer?
    @Query("SELECT * FROM schedule_pointers WHERE studentNo = :student AND purpose = :purpose LIMIT 1")
    abstract suspend fun pointer(student: String, purpose: String): ScheduleSnapshotPointer?
    @Query("SELECT * FROM schedule_pointers WHERE studentNo = :student")
    abstract suspend fun pointersForStudent(student: String): List<ScheduleSnapshotPointer>
    @Query("SELECT COUNT(*) FROM schedule_snapshots")
    abstract fun observeRowCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM schedule_pointers")
    abstract fun observePointerCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM schedule_imports WHERE studentNo = :student")
    abstract suspend fun imported(student: String): Int
    @Upsert abstract suspend fun putRows(rows: List<ScheduleSnapshotRow>)
    @Upsert abstract suspend fun putPointers(pointers: List<ScheduleSnapshotPointer>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun markImported(marker: ScheduleImportMarker)
    @Query("DELETE FROM schedule_snapshots WHERE studentNo = :student AND id NOT IN (:keep)")
    abstract suspend fun prune(student: String, keep: List<String>)
    @Query("DELETE FROM schedule_pointers WHERE purpose = 'widget'")
    abstract suspend fun clearWidget()
    @Query("DELETE FROM schedule_pointers WHERE purpose = 'widget' AND studentNo = :student")
    abstract suspend fun clearWidget(student: String)
    @Query("DELETE FROM schedule_snapshots WHERE studentNo = :student")
    abstract suspend fun clearStudent(student: String)
    @Query("DELETE FROM schedule_imports WHERE studentNo = :student")
    abstract suspend fun clearMarker(student: String)
    @Query("DELETE FROM schedule_snapshots") abstract suspend fun clearRows()
    @Query("DELETE FROM schedule_imports") abstract suspend fun clearMarkers()

    @Transaction
    open suspend fun commit(rows: List<ScheduleSnapshotRow>, pointers: List<ScheduleSnapshotPointer>,
        importedStudent: String?, replaceWidget: Boolean, shouldCommit: () -> Boolean) {
        if (!shouldCommit()) throw CancellationException("Session changed")
        if (importedStudent != null && imported(importedStudent) != 0) return
        if (rows.isNotEmpty()) {
            val existingById = if (rows.size <= 500) {
                rowsByIds(rows.map { it.id }).associateBy { it.id }
            } else {
                rows.map { it.id }.chunked(500).flatMap { rowsByIds(it) }.associateBy { it.id }
            }
            val safeRows = rows.map { incoming ->
                val previous = existingById[incoming.id]
                if (previous != null && previous.capturedAt > incoming.capturedAt) previous
                else incoming.copy(baselineOnly = incoming.baselineOnly && previous?.baselineOnly != false)
            }
            val baseRows = safeRows.filter { it.semesterId == null }
            val weekRows = safeRows.filter { it.semesterId != null }
            if (baseRows.isNotEmpty()) putRows(baseRows)
            if (weekRows.isNotEmpty()) putRows(weekRows)
        }
        if (replaceWidget) clearWidget()
        if (pointers.isNotEmpty()) putPointers(pointers)
        if (importedStudent != null) markImported(ScheduleImportMarker(importedStudent))
        if (!shouldCommit()) throw CancellationException("Session changed")
    }

    @Transaction open suspend fun pruneRetained(student: String) {
        val rows = rowMeta(student)
        val pointers = pointersForStudent(student)
        val unique = rows.associateBy { it.id }
        val newest = unique.values.filterNot { it.baselineOnly }.groupBy { it.cacheKey to it.weekStart }
            .values.map { versions -> versions.maxBy { it.capturedAt } }
        val weeks = newest.filter { it.weekStart != null }.sortedByDescending { it.weekStart }.take(32)
        val keep = (weeks + newest.filter { it.weekStart == null }).map { it.id }.toMutableSet()
        keep += pointers.map { it.snapshotId }
        var added: Boolean
        do {
            added = false
            keep.toList().mapNotNull { unique[it]?.semesterId }.forEach { if (keep.add(it)) added = true }
        } while (added)
        prune(student, keep.toList())
    }

    @Transaction open suspend fun deleteStudent(student: String) { clearStudent(student); clearMarker(student) }
    @Transaction open suspend fun deleteAll() { clearRows(); clearMarkers() }
}

@Database(entities = [ScheduleSnapshotRow::class, ScheduleSnapshotPointer::class, ScheduleImportMarker::class], version = 1, exportSchema = true)
internal abstract class ScheduleSnapshotDatabase : RoomDatabase() {
    abstract fun snapshots(): ScheduleSnapshotDao
    companion object {
        @Volatile private var instance: ScheduleSnapshotDatabase? = null
        fun get(context: Context): ScheduleSnapshotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ScheduleSnapshotDatabase::class.java, "schedule_snapshots.db")
                .build().also { instance = it }
        }
    }
}

internal data class LegacyScheduleSnapshot(val cacheKey: String, val report: ScheduleReport, val capturedAt: Long, val purpose: String? = null)

internal class ScheduleSnapshotStore private constructor(
    private val dao: ScheduleSnapshotDao,
    private val database: ScheduleSnapshotDatabase?,
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now(SCHOOL_COURSE_ZONE) },
) {
    constructor(database: ScheduleSnapshotDatabase) : this(database.snapshots(), database)
    internal constructor(
        dao: ScheduleSnapshotDao,
        nowProvider: () -> LocalDateTime = { LocalDateTime.now(SCHOOL_COURSE_ZONE) },
    ) : this(dao, null, nowProvider)
    private val mutex = Mutex()
    private suspend fun <T> transaction(block: suspend () -> T): T {
        val db = database
        return if (db != null) db.withTransaction { block() } else mutex.withLock { block() }
    }
    private val json
        get() = IgnoreUnknownDefaultsJson
    val changes: Flow<Unit> = combine(dao.observeRowCount(), dao.observePointerCount()) { _, _ -> }

    private fun key(report: ScheduleReport): String = report.yearTermValue +
        report.classNo.takeIf(String::isNotBlank)?.let { "_$it" }.orEmpty() +
        if (report.scope == ScheduleScope.CURRENT_WEEK) "_current_week" else ""

    private fun row(student: String, report: ScheduleReport, at: Long, base: String? = null, baselineOnly: Boolean = false): ScheduleSnapshotRow {
        val raw = report.copy(items = report.items.sortedWith(compareBy({ it.dayOfWeek }, { it.period })), changes = null, subjectOverrides = emptyList())
        val encoded = json.encodeToString(raw)
        val id = MessageDigest.getInstance("SHA-256").digest("$student|$encoded|$base".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return ScheduleSnapshotRow(id, student, key(raw), raw.yearTermValue, raw.classNo, raw.weekStartDate, at, encoded, base, baselineOnly)
    }

    private fun reversedBase(report: ScheduleReport): ScheduleReport? {
        val changes = report.changes
        if (report.scope != ScheduleScope.CURRENT_WEEK || changes == null) return null
        val slots = report.items.associateBy { it.dayOfWeek to it.period }.toMutableMap()
        changes.forEach { change ->
            val slot = change.dayOfWeek to change.period
            val semesterItem = change.semesterItem
            if (semesterItem == null) slots.remove(slot) else slots[slot] = semesterItem
        }
        return ScheduleReport(report.yearTermValue, report.classNo, ScheduleScope.SEMESTER, items = slots.values.toList())
    }

    private fun encodedRows(student: String, report: ScheduleReport, at: Long, baseline: ScheduleReport?): List<ScheduleSnapshotRow> {
        val baseReport = baseline ?: reversedBase(report)
        val base = baseReport?.takeIf { it.scope == ScheduleScope.SEMESTER && it.yearTermValue == report.yearTermValue && it.classNo == report.classNo }
            ?.let { row(student, it, at, baselineOnly = baseline == null) }
        return listOfNotNull(base, row(student, report, at, base?.id))
    }

    private suspend fun decodeRow(
        row: ScheduleSnapshotRow,
        preDecodedRaw: ScheduleReport? = null,
    ): CachedScheduleReport {
        val baseRow = row.semesterId?.let { id -> dao.rowById(id) }
        return withContext(Dispatchers.Default) {
            val raw = preDecodedRaw ?: json.decodeFromString<ScheduleReport>(row.reportJson)
            val base = baseRow?.let { json.decodeFromString<ScheduleReport>(it.reportJson) }
            CachedScheduleReport(raw.copy(changes = base?.let { compareScheduleItems(it.items, raw.items) }), row.capturedAt)
        }
    }

    suspend fun imported(student: String): Boolean = dao.imported(student) != 0

    suspend fun importLegacy(student: String, legacy: List<LegacyScheduleSnapshot>, shouldCommit: () -> Boolean = { true }) = transaction {
        if (imported(student)) return@transaction
        val existingCapturedAt = dao.rowMeta(student).associate { it.id to it.capturedAt }
        val encodedLegacy = legacy.map { item -> item to encodedRows(student, item.report, item.capturedAt, null) }
        val rows = encodedLegacy.flatMap { it.second }
            .groupBy { it.id }.map { (_, versions) ->
                versions.maxBy { it.capturedAt }.copy(baselineOnly = versions.all { it.baselineOnly })
            }
            .filter { incoming ->
                val prev = existingCapturedAt[incoming.id]
                prev == null || prev <= incoming.capturedAt
            }
        val currentPointers = dao.pointersForStudent(student).map { it.purpose }.toSet()
        val pointers = encodedLegacy.filter { (item, _) -> item.purpose != null && item.purpose !in currentPointers }.map { (item, encoded) ->
            ScheduleSnapshotPointer(student, requireNotNull(item.purpose), encoded.last().id)
        }
        val browser = legacy.lastOrNull { it.purpose == "browser" }?.report
        val automatic = encodedLegacy.filter { (item, _) ->
            item.report.scope == ScheduleScope.CURRENT_WEEK && item.report.isValidOn(nowProvider().toLocalDate()) &&
                (browser == null || (item.report.yearTermValue == browser.yearTermValue && item.report.classNo == browser.classNo))
        }.maxByOrNull { it.first.capturedAt }
        val migratedPointers = if ("overview" !in currentPointers && pointers.none { it.purpose == "overview" } && automatic != null) {
            pointers + ScheduleSnapshotPointer(student, "overview", automatic.second.last().id)
        } else pointers
        dao.commit(rows, migratedPointers, student, migratedPointers.any { it.purpose == "widget" }, shouldCommit)
    }

    suspend fun save(student: String, report: ScheduleReport, automatic: Boolean, shouldCommit: () -> Boolean,
        baseline: ScheduleReport? = null, capturedAt: Long = System.currentTimeMillis(), browse: Boolean = true,
        publishToWidget: Boolean = browse || automatic) {
        val encoded = withContext(Dispatchers.Default) { encodedRows(student, report, capturedAt, baseline) }
        val version = encoded.last()
        transaction {
            val oldWidget = if (publishToWidget) {
                dao.pointerByPurpose("widget")?.let { pointer ->
                    dao.rowForStudentById(pointer.studentNo, pointer.snapshotId)?.let { json.decodeFromString<ScheduleReport>(it.reportJson) }
                }
            } else null
            val updates = mutableListOf<ScheduleSnapshotPointer>()
            if (browse) updates += ScheduleSnapshotPointer(student, "browser", version.id)
            val now = nowProvider()
            val replacesOverview = if (automatic) {
                true
            } else if (browse && report.scope == ScheduleScope.CURRENT_WEEK &&
                report.isValidOn(now.toLocalDate()) && !report.shouldRefreshAt(now)
            ) {
                val oldOverview = dao.pointer(student, "overview")?.let { pointer ->
                    dao.rowForStudentById(student, pointer.snapshotId)?.let { json.decodeFromString<ScheduleReport>(it.reportJson) }
                }
                oldOverview == null || oldOverview.yearTermValue != report.yearTermValue ||
                    oldOverview.classNo != report.classNo || oldOverview.scope != ScheduleScope.CURRENT_WEEK ||
                    (oldOverview.weekStartDate ?: "") <= (report.weekStartDate ?: "")
            } else {
                false
            }
            if (replacesOverview) {
                updates += ScheduleSnapshotPointer(student, "overview", version.id)
            }
            val publishWidget = publishToWidget && report.toWidgetReportOrNull(oldWidget) != null
            if (publishWidget) updates += ScheduleSnapshotPointer(student, "widget", version.id)
            dao.commit(encoded, updates, null, publishWidget, shouldCommit)
            dao.pruneRetained(student)
        }
    }

    suspend fun load(student: String, cacheKey: String, date: LocalDate? = null): CachedScheduleReport? = transaction {
        var preDecoded: ScheduleReport? = null
        val row = if (date == null) {
            dao.latestRowForCacheKey(student, cacheKey)
        } else {
            val candidates = dao.rowsForCacheKey(student, cacheKey)
            candidates.firstOrNull { candidate ->
                val start = candidate.weekStart?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (start != null && (date < start || date > start.plusDays(31))) return@firstOrNull false
                val decoded = json.decodeFromString<ScheduleReport>(candidate.reportJson)
                if (decoded.isValidOn(date)) {
                    preDecoded = decoded
                    true
                } else {
                    false
                }
            }
        }
        row?.let { decodeRow(it, preDecodedRaw = preDecoded) }
    }

    suspend fun select(student: String, report: ScheduleReport, automatic: Boolean, shouldCommit: () -> Boolean, browse: Boolean = true) = transaction {
        val selected = dao.latestRowForSelection(student, key(report), report.weekStartDate) ?: return@transaction
        val pointers = mutableListOf<ScheduleSnapshotPointer>()
        if (browse) pointers += ScheduleSnapshotPointer(student, "browser", selected.id)
        if (automatic) pointers += ScheduleSnapshotPointer(student, "overview", selected.id)
        val publishWidget = if (browse || automatic) {
            val oldWidget = dao.pointerByPurpose("widget")?.let { pointer ->
                dao.rowForStudentById(pointer.studentNo, pointer.snapshotId)?.let { json.decodeFromString<ScheduleReport>(it.reportJson) }
            }
            decodeRow(selected).report.toWidgetReportOrNull(oldWidget) != null
        } else {
            false
        }
        if (publishWidget) pointers += ScheduleSnapshotPointer(student, "widget", selected.id)
        dao.commit(emptyList(), pointers, null, publishWidget, shouldCommit)
    }

    suspend fun selected(student: String, purpose: String): CachedScheduleReport? = transaction {
        val pointers = dao.pointersForStudent(student)
        val selected = pointers.firstOrNull { it.purpose == purpose } ?: return@transaction null
        val row = dao.rowById(selected.snapshotId) ?: return@transaction null
        if (purpose == "overview") {
            val browseId = pointers.firstOrNull { it.purpose == "browser" }?.snapshotId
            val browse = browseId?.let { dao.rowById(it) }
            if (browse != null && (browse.yearTerm != row.yearTerm || browse.classNo != row.classNo)) return@transaction null
        }
        decodeRow(row)
    }

    suspend fun widget(): Pair<String, ScheduleReport>? = transaction {
        val pointer = dao.pointerByPurpose("widget") ?: return@transaction null
        val row = dao.rowById(pointer.snapshotId) ?: return@transaction null
        pointer.studentNo to json.decodeFromString<ScheduleReport>(row.reportJson).copy(changes = null)
    }
    suspend fun clearWidget(student: String?) = transaction { if (student == null) dao.clearWidget() else dao.clearWidget(student) }
    suspend fun clearStudent(student: String) = transaction { dao.deleteStudent(student) }
    suspend fun clearAll() = transaction { dao.deleteAll() }
}
