package com.jarvis.mobile.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

enum class EventKind { USER, JARVIS, SYSTEM, ERROR }

@Entity(tableName = "timeline_events")
data class TimelineEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val kind: EventKind,
    val text: String
)

@Entity(tableName = "local_notes")
data class LocalNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val text: String
)

@Entity(tableName = "installed_apps", indices = [Index(value = ["packageName"], unique = true)])
data class InstalledApp(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val label: String,
    val alias: String,
    val isCustomAlias: Boolean = false
)

@Dao
interface JarvisDao {
    @Insert
    suspend fun insertEvent(event: TimelineEvent)

    @Query("SELECT * FROM (SELECT * FROM timeline_events ORDER BY id DESC LIMIT 200) ORDER BY id ASC")
    fun observeEvents(): Flow<List<TimelineEvent>>

    @Query("DELETE FROM timeline_events")
    suspend fun clearTimeline()

    @Insert
    suspend fun insertNote(note: LocalNote)

    @Query("SELECT * FROM local_notes ORDER BY id DESC LIMIT :limit")
    suspend fun latestNotes(limit: Int): List<LocalNote>

    @Query("SELECT * FROM installed_apps")
    suspend fun allApps(): List<InstalledApp>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertApp(app: InstalledApp): Long

    @Query("UPDATE installed_apps SET label = :label WHERE packageName = :packageName")
    suspend fun updateLabel(packageName: String, label: String)

    /** Nunca pisa un alias personalizado. */
    @Query("UPDATE installed_apps SET alias = :alias WHERE packageName = :packageName AND isCustomAlias = 0")
    suspend fun updateAutoAlias(packageName: String, alias: String)

    @Query("UPDATE installed_apps SET alias = :alias, isCustomAlias = 1 WHERE packageName = :packageName")
    suspend fun setCustomAlias(packageName: String, alias: String)

    /** Libera un alias personalizado que estaba asignado a otra app. */
    @Query(
        "UPDATE installed_apps SET alias = lower(label), isCustomAlias = 0 " +
            "WHERE alias = :alias AND isCustomAlias = 1 AND packageName != :packageName"
    )
    suspend fun releaseCustomAlias(alias: String, packageName: String)

    @Query("DELETE FROM installed_apps WHERE packageName = :packageName")
    suspend fun deleteApp(packageName: String)

    @Transaction
    suspend fun assignAlias(packageName: String, alias: String) {
        releaseCustomAlias(alias, packageName)
        setCustomAlias(packageName, alias)
    }

    @Transaction
    suspend fun syncApps(scanned: List<InstalledApp>) {
        if (scanned.isEmpty()) return
        val installed = scanned.map { it.packageName }.toSet()
        allApps().filter { it.packageName !in installed }.forEach { deleteApp(it.packageName) }
        scanned.forEach { app ->
            if (insertApp(app) == -1L) {
                updateLabel(app.packageName, app.label)
                updateAutoAlias(app.packageName, app.alias)
            }
        }
    }
}

@Database(
    entities = [TimelineEvent::class, LocalNote::class, InstalledApp::class],
    version = 2,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun dao(): JarvisDao

    companion object {
        @Volatile
        private var instance: JarvisDatabase? = null

        fun get(context: Context): JarvisDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, JarvisDatabase::class.java, "jarvis.db"
            )
                // Solo si existiera una v1 previa (esquema desconocido) se recrea la base.
                .fallbackToDestructiveMigrationFrom(true, 1)
                .build()
                .also { instance = it }
        }
    }
}
