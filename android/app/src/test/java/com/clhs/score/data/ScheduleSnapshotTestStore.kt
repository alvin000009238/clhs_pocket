package com.clhs.score.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.util.WeakHashMap

private class MemoryScheduleDao : ScheduleSnapshotDao() {
    private val records = linkedMapOf<String, ScheduleSnapshotRow>()
    private val selections = linkedMapOf<Pair<String, String>, ScheduleSnapshotPointer>()
    private val markers = mutableSetOf<String>()
    private val rowVersionFlow = MutableStateFlow(0)
    private val pointerVersionFlow = MutableStateFlow(0)
    private var transaction = false
    private fun publish() { if (!transaction) { rowVersionFlow.value++; pointerVersionFlow.value++ } }
    override suspend fun rows(student: String) = records.values.filter { it.studentNo == student }
    override suspend fun rowMeta(student: String) = records.values
        .filter { it.studentNo == student }
        .map { ScheduleSnapshotMeta(it.id, it.studentNo, it.cacheKey, it.weekStart, it.capturedAt, it.semesterId, it.baselineOnly) }
    override suspend fun rowById(id: String) = records[id]
    override suspend fun rowForStudentById(student: String, id: String) = records[id]?.takeIf { it.studentNo == student }
    override suspend fun rowsByIds(ids: List<String>) = ids.mapNotNull { records[it] }
    override suspend fun rowsForCacheKey(student: String, cacheKey: String) = records.values
        .filter { it.studentNo == student && it.cacheKey == cacheKey && !it.baselineOnly }
        .sortedByDescending { it.capturedAt }
    override suspend fun latestRowForCacheKey(student: String, cacheKey: String) =
        rowsForCacheKey(student, cacheKey).firstOrNull()
    override suspend fun latestRowForSelection(student: String, cacheKey: String, weekStart: String?) = records.values
        .filter { it.studentNo == student && it.cacheKey == cacheKey && !it.baselineOnly && it.weekStart == weekStart }
        .maxByOrNull { it.capturedAt }
    override suspend fun pointers() = selections.values.toList()
    override suspend fun pointerByPurpose(purpose: String) = selections.values.firstOrNull { it.purpose == purpose }
    override suspend fun pointer(student: String, purpose: String) = selections[student to purpose]
    override suspend fun pointersForStudent(student: String) = selections.values.filter { it.studentNo == student }
    override fun observeRowCount(): Flow<Int> = rowVersionFlow
    override fun observePointerCount(): Flow<Int> = pointerVersionFlow
    override suspend fun imported(student: String) = if (student in markers) 1 else 0
    override suspend fun putRows(rows: List<ScheduleSnapshotRow>) { rows.forEach { records[it.id] = it }; publish() }
    override suspend fun putPointers(pointers: List<ScheduleSnapshotPointer>) { pointers.forEach { selections[it.studentNo to it.purpose] = it }; publish() }
    override suspend fun markImported(marker: ScheduleImportMarker) { markers += marker.studentNo }
    override suspend fun prune(student: String, keep: List<String>) { records.entries.removeAll { it.value.studentNo == student && it.key !in keep }; publish() }
    override suspend fun clearWidget() { selections.entries.removeAll { it.key.second == "widget" }; publish() }
    override suspend fun clearWidget(student: String) { selections.remove(student to "widget"); publish() }
    override suspend fun clearStudent(student: String) { records.entries.removeAll { it.value.studentNo == student }; selections.entries.removeAll { it.key.first == student }; publish() }
    override suspend fun clearMarker(student: String) { markers.remove(student) }
    override suspend fun clearRows() { records.clear(); selections.clear(); publish() }
    override suspend fun clearMarkers() { markers.clear() }
    override suspend fun commit(rows: List<ScheduleSnapshotRow>, pointers: List<ScheduleSnapshotPointer>, importedStudent: String?, replaceWidget: Boolean, shouldCommit: () -> Boolean) {
        val oldRows = records.toMap(); val oldPointers = selections.toMap(); val oldMarkers = markers.toSet()
        transaction = true
        try { super.commit(rows, pointers, importedStudent, replaceWidget, shouldCommit) }
        catch (error: Throwable) { records.clear(); records.putAll(oldRows); selections.clear(); selections.putAll(oldPointers); markers.clear(); markers.addAll(oldMarkers); throw error }
        finally { transaction = false; publish() }
    }
}

private val stores = WeakHashMap<DataStore<Preferences>, ScheduleSnapshotStore>()
internal fun testGradeCacheStore(dataStore: DataStore<Preferences>, recordDiagnostic: (String) -> Unit): GradeCacheStore =
    testGradeCacheStore(dataStore, recordDiagnostic, flowOf(true))

internal fun testScheduleSnapshotStore(
    nowProvider: () -> java.time.LocalDateTime,
): ScheduleSnapshotStore = ScheduleSnapshotStore(MemoryScheduleDao(), nowProvider)

internal fun testGradeCacheStore(dataStore: DataStore<Preferences>, recordDiagnostic: (String) -> Unit,
    privateSnapshotAllowed: Flow<Boolean>, commitSchedule: suspend (suspend () -> Unit) -> Unit = { it() }): GradeCacheStore =
    GradeCacheStore(dataStore, recordDiagnostic, privateSnapshotAllowed,
        synchronized(stores) { stores.getOrPut(dataStore) { ScheduleSnapshotStore(MemoryScheduleDao()) } }, commitSchedule)
