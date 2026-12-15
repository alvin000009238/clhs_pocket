package com.clhs.score.data

import android.content.Context
import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.clhs.score.domain.overview.OverviewWidgetConfig
import com.clhs.score.domain.overview.OverviewWidgetDefinitions
import com.clhs.score.domain.overview.OverviewWidgetInstance
import com.clhs.score.domain.overview.OverviewWidgetSize
import com.clhs.score.domain.overview.defaultOverviewWidgets
import com.clhs.score.domain.overview.importOverviewWidgets
import com.clhs.score.domain.overview.legacyPersonalCalendarEvent
import com.clhs.score.domain.overview.withMigratedCountdown
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Entity(tableName = "overview_layout_metadata")
data class OverviewLayoutMetadata(@PrimaryKey val id: Int = 1, val formatVersion: Int = 1, val importedLegacy: Boolean = false)

data class OverviewLayoutSnapshot(val widgets: List<OverviewWidgetInstance>, val legacyOrder: Boolean)

@Entity(tableName = "overview_widget_instances")
data class OverviewWidgetEntity(@PrimaryKey val id: String, val type: String, val rank: Int,
    val columns: Int, val rows: Int, val enabled: Boolean, val configVersion: Int, val configuration: String,
    @ColumnInfo(defaultValue = "0") val ownRow: Boolean = false) {
    fun instance() = OverviewWidgetInstance(id, type, OverviewWidgetSize(columns, rows), enabled, configVersion, configuration, ownRow)
}

data class OverviewVersionedWidget(@Embedded val widget: OverviewWidgetEntity,
    @ColumnInfo(name = "layout_format_version") val layoutVersion: Int)

@Dao
abstract class OverviewLayoutDao {
    @Query("SELECT * FROM overview_layout_metadata WHERE id = 1") abstract suspend fun metadata(): OverviewLayoutMetadata?
    @Query("SELECT * FROM overview_widget_instances ORDER BY rank, id") abstract fun observe(): Flow<List<OverviewWidgetEntity>>
    @Query("SELECT w.*, m.formatVersion AS layout_format_version FROM overview_widget_instances w " +
        "JOIN overview_layout_metadata m ON m.id = 1 ORDER BY w.rank, w.id")
    abstract fun observeVersioned(): Flow<List<OverviewVersionedWidget>>
    @Query("UPDATE overview_layout_metadata SET formatVersion = 1 WHERE id = 1") abstract suspend fun markLegacy()
    @Transaction
    open suspend fun restore(widgets: List<OverviewWidgetEntity>, legacyOrder: Boolean) {
        replace(widgets)
        if (legacyOrder) markLegacy()
    }
    @Insert abstract suspend fun insertMetadata(metadata: OverviewLayoutMetadata)
    @Insert abstract suspend fun insertWidgets(widgets: List<OverviewWidgetEntity>)
    @Query("UPDATE overview_widget_instances SET configuration = :configuration WHERE id = :id " +
        "AND type = 'countdown' AND configVersion = 1 AND configuration = :expected " +
        "AND (SELECT formatVersion FROM overview_layout_metadata WHERE id = 1) IN (1, 2)")
    abstract suspend fun updateCountdown(id: String, expected: String, configuration: String): Int

    @Query("DELETE FROM overview_widget_instances") abstract suspend fun deleteWidgets()
    @Query("UPDATE overview_layout_metadata SET formatVersion = 2 WHERE id = 1") abstract suspend fun markOrdered()

    @Transaction
    open suspend fun initialize(widgets: List<OverviewWidgetEntity>, importedLegacy: Boolean) {
        val existing = metadata()
        if (existing != null) { check(existing.formatVersion in 1..2); return }
        insertWidgets(widgets)
        insertMetadata(OverviewLayoutMetadata(formatVersion = if (importedLegacy) 1 else 2, importedLegacy = importedLegacy))
    }

    @Transaction
    open suspend fun replace(widgets: List<OverviewWidgetEntity>) {
        check(metadata()?.formatVersion in 1..2)
        deleteWidgets()
        insertWidgets(widgets)
        markOrdered()
    }
}

// v2.0.0 stored Overview preferences in DataStore; this is the first released Room schema.
@Database(entities = [OverviewLayoutMetadata::class, OverviewWidgetEntity::class], version = 1, exportSchema = true)
abstract class OverviewLayoutDatabase : RoomDatabase() { abstract fun layoutDao(): OverviewLayoutDao }

class OverviewLayoutRepository internal constructor(private val dao: OverviewLayoutDao, private val settings: SettingsRepository,
    private val personalCalendar: PersonalCalendarRepository? = null,
    private val legacyEvents: suspend () -> List<SchoolCalendarEvent> = { emptyList() }) {
    private val countdownMigration = Mutex()
    @Volatile
    private var legacyCountdownsClean = false
    fun observe(): Flow<List<OverviewWidgetInstance>> = observeLayout().map { it.widgets }

    fun observeLayout(): Flow<OverviewLayoutSnapshot> = flow {
        // Root startup has already run SettingsRepository's onboarding migration.
        var existingMetadata = dao.metadata()
        if (existingMetadata == null) {
            val snapshot = settings.loadOverviewMigration()
            val widgets = if (snapshot.second) importOverviewWidgets(snapshot.first, legacyEvents())
                else defaultOverviewWidgets()
            dao.initialize(widgets.entities(), snapshot.second)
            existingMetadata = dao.metadata()
        }
        check(existingMetadata?.formatVersion in 1..2)
        emitAll(dao.observeVersioned().map { rows ->
            // Nonempty layouts and their order version come from one database snapshot.
            val version = rows.firstOrNull()?.layoutVersion ?: dao.metadata()?.formatVersion
            check(version in 1..2)
            OverviewLayoutSnapshot(rows.map { it.widget.instance() }, legacyOrder = version == 1)
        })
    }

    internal suspend fun restore(snapshot: OverviewLayoutSnapshot) = countdownMigration.withLock {
        validate(snapshot.widgets)
        legacyCountdownsClean = false
        dao.restore(snapshot.widgets.entities(), snapshot.legacyOrder)
    }

    internal suspend fun migrateLegacyCountdowns() {
        val personal = personalCalendar ?: return
        if (legacyCountdownsClean) return
        countdownMigration.withLock {
            if (legacyCountdownsClean) return@withLock
            val pending = observe().first().mapNotNull { widget ->
                widget.legacyPersonalCalendarEvent()?.let { widget to it }
            }
            if (pending.isEmpty()) {
                legacyCountdownsClean = true
                return@withLock
            }
            try {
                personal.importLegacyCountdowns(pending.map { it.second })
            } catch (_: IOException) {
                // Keep the original widget configuration until the personal store can be read.
                return@withLock
            }
            pending.forEach { (widget, event) ->
                val migrated = widget.withConfig(OverviewWidgetConfig.PersonalEvent(event.id))
                dao.updateCountdown(widget.id, widget.configuration, migrated.configuration)
            }
            legacyCountdownsClean = true
        }
    }

    suspend fun save(widgets: List<OverviewWidgetInstance>): List<OverviewWidgetInstance> = countdownMigration.withLock {
        validate(widgets)
        val resolved = if (widgets.any { it.config() is OverviewWidgetConfig.CustomCountdown }) {
            val references = observe().first().mapNotNull { widget ->
                (widget.config() as? OverviewWidgetConfig.PersonalEvent)?.let { widget.id to it }
            }.toMap()
            widgets.map { it.withMigratedCountdown(references[it.id]) }
        } else widgets
        dao.replace(resolved.entities())
        resolved
    }

    private fun validate(widgets: List<OverviewWidgetInstance>) {
        require(widgets.map { it.id }.distinct().size == widgets.size && widgets.all { it.id.isNotBlank() })
        widgets.filter { it.config() != null }.forEach {
            require(it.size in requireNotNull(OverviewWidgetDefinitions[it.type]).sizes)
        }
        val singletons = widgets.filter { OverviewWidgetDefinitions[it.type]?.multiple == false }.groupBy { it.type }
        require(singletons.values.all { it.size == 1 })
    }

    companion object {
        @Volatile private var instance: OverviewLayoutRepository? = null
        fun get(context: Context): OverviewLayoutRepository = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                val database = Room.databaseBuilder(app, OverviewLayoutDatabase::class.java, "overview_layout.db").build()
                OverviewLayoutRepository(database.layoutDao(), SettingsRepository(app), PersonalCalendarRepository(app)) {
                    NetworkSchoolCalendarRepository(app.cacheDir).loadCached()?.feed?.events.orEmpty()
                }.also { instance = it }
            }
        }
    }
}

private fun List<OverviewWidgetInstance>.entities(): List<OverviewWidgetEntity> = mapIndexed { rank, it ->
    OverviewWidgetEntity(it.id, it.type, rank, it.size.columns, it.size.rows, it.enabled, it.configVersion, it.configuration, it.ownRow)
}
