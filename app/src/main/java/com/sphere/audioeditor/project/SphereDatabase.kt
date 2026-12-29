package com.sphere.audioeditor.project

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val projectJsonPath: String,
    val sampleRate: Int,
    val trackCount: Int,
    val durationMs: Long,
    val updatedAtMs: Long,
    val createdAtMs: Long,
    val isPodcastTemplate: Boolean = false
)

@Entity(tableName = "project_snapshots")
data class ProjectSnapshotEntity(
    @PrimaryKey val snapshotId: String,
    val projectId: String,
    val label: String,
    val snapshotJsonPath: String,
    val createdAtMs: Long
)

@Entity(tableName = "effect_presets")
data class CustomEffectPresetEntity(
    @PrimaryKey val name: String,
    val chainJson: String,
    val updatedAtMs: Long
)

@Entity(tableName = "export_presets")
data class CustomExportPresetEntity(
    @PrimaryKey val name: String,
    val configJson: String,
    val updatedAtMs: Long
)

@Dao
interface SphereDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    suspend fun getAllProjects(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getProject(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(entity: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProject(id: String)

    @Query("SELECT * FROM project_snapshots WHERE projectId = :projectId ORDER BY createdAtMs DESC")
    fun observeSnapshots(projectId: String): Flow<List<ProjectSnapshotEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: ProjectSnapshotEntity)

    @Query("SELECT * FROM effect_presets ORDER BY updatedAtMs DESC")
    fun observeEffectPresets(): Flow<List<CustomEffectPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEffectPreset(preset: CustomEffectPresetEntity)

    @Query("DELETE FROM effect_presets WHERE name = :name")
    suspend fun deleteEffectPreset(name: String)

    @Query("SELECT * FROM export_presets ORDER BY updatedAtMs DESC")
    fun observeExportPresets(): Flow<List<CustomExportPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExportPreset(preset: CustomExportPresetEntity)
}

@Database(
    entities = [
        ProjectEntity::class,
        ProjectSnapshotEntity::class,
        CustomEffectPresetEntity::class,
        CustomExportPresetEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SphereDatabase : RoomDatabase() {
    abstract fun dao(): SphereDao

    companion object {
        @Volatile
        private var INSTANCE: SphereDatabase? = null

        fun getInstance(context: Context): SphereDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SphereDatabase::class.java,
                    "sphere_audio_editor.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
