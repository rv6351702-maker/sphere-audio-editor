package com.sphere.audioeditor.project

import android.content.Context
import com.sphere.dsp.EffectNode
import com.sphere.dsp.WaveformPyramid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Disk & Room repository managing non-destructive project bundles, autosave,
 * crash recovery, version snapshots, waveform caches, and storage cleanup.
 */
class ProjectRepository(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val db = SphereDatabase.getInstance(context)
    private val dao = db.dao()

    val projectsRootDir: File = File(context.filesDir, "projects").apply { mkdirs() }
    val exportsDir: File = File(context.filesDir, "exports").apply { mkdirs() }
    val aiModelsDir: File = File(context.filesDir, "ai_models").apply { mkdirs() }
    private val settingsFile = File(context.filesDir, "sphere_settings.json")
    private val activeRecoveryFlagFile = File(context.filesDir, "active_session_id.txt")

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeProjects()
    fun observeSnapshots(projectId: String): Flow<List<ProjectSnapshotEntity>> = dao.observeSnapshots(projectId)
    fun observeEffectPresets(): Flow<List<CustomEffectPresetEntity>> = dao.observeEffectPresets()
    fun observeExportPresets(): Flow<List<CustomExportPresetEntity>> = dao.observeExportPresets()

    fun projectDir(projectId: String): File = File(projectsRootDir, projectId).apply { mkdirs() }
    fun sourcesDir(projectId: String): File = File(projectDir(projectId), "sources").apply { mkdirs() }
    fun editsDir(projectId: String): File = File(projectDir(projectId), "edits").apply { mkdirs() }
    fun peaksDir(projectId: String): File = File(projectDir(projectId), "peaks").apply { mkdirs() }
    fun snapshotsDir(projectId: String): File = File(projectDir(projectId), "snapshots").apply { mkdirs() }

    suspend fun createEmptyProject(
        name: String,
        sampleRate: Int = 44100,
        channels: Int = 2,
        podcastTemplate: Boolean = false
    ): SphereProject = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val tracks = if (podcastTemplate) {
            listOf(
                Track(id = UUID.randomUUID().toString(), name = "Host Voice", role = TrackRole.VOICE_HOST),
                Track(id = UUID.randomUUID().toString(), name = "Guest / Co-Host", role = TrackRole.VOICE_GUEST),
                Track(id = UUID.randomUUID().toString(), name = "Intro / Outro", role = TrackRole.INTRO_OUTRO),
                Track(id = UUID.randomUUID().toString(), name = "Background Music", role = TrackRole.BGM_MUSIC, volumeDb = -14f)
            )
        } else {
            listOf(
                Track(id = UUID.randomUUID().toString(), name = "Track 1", role = TrackRole.STANDARD)
            )
        }
        val project = SphereProject(
            id = id,
            name = name,
            createdAtMs = now,
            updatedAtMs = now,
            sampleRate = sampleRate,
            channels = channels,
            tracks = tracks,
            activeTrackId = tracks.firstOrNull()?.id,
            isPodcastTemplate = podcastTemplate
        )
        saveProject(project)
        project
    }

    suspend fun saveProject(project: SphereProject) = withContext(Dispatchers.IO) {
        val updated = project.copy(updatedAtMs = System.currentTimeMillis())
        val dir = projectDir(updated.id)
        val jsonFile = File(dir, "project.json")
        jsonFile.writeText(json.encodeToString(updated))
        // Clear autosave once explicitly saved
        File(dir, "autosave.json").delete()

        val durationMs = computeProjectDurationMs(updated)
        dao.upsertProject(
            ProjectEntity(
                id = updated.id,
                name = updated.name,
                projectJsonPath = jsonFile.absolutePath,
                sampleRate = updated.sampleRate,
                trackCount = updated.tracks.size,
                durationMs = durationMs,
                updatedAtMs = updated.updatedAtMs,
                createdAtMs = updated.createdAtMs,
                isPodcastTemplate = updated.isPodcastTemplate
            )
        )
    }

    suspend fun saveProjectAs(source: SphereProject, newName: String): SphereProject = withContext(Dispatchers.IO) {
        val newId = UUID.randomUUID().toString()
        val srcDir = projectDir(source.id)
        val dstDir = projectDir(newId)
        srcDir.copyRecursively(dstDir, overwrite = true)

        val remappedTracks = source.tracks.map { track ->
            track.copy(
                clips = track.clips.map { clip ->
                    clip.copy(
                        sourceFilePath = clip.sourceFilePath.replace(source.id, newId),
                        workingPcmPath = clip.workingPcmPath.replace(source.id, newId),
                        peaksCachePath = clip.peaksCachePath.replace(source.id, newId)
                    )
                }
            )
        }
        val now = System.currentTimeMillis()
        val cloned = source.copy(
            id = newId,
            name = newName,
            createdAtMs = now,
            updatedAtMs = now,
            tracks = remappedTracks
        )
        saveProject(cloned)
        cloned
    }

    suspend fun autosaveProject(project: SphereProject) = withContext(Dispatchers.IO) {
        val dir = projectDir(project.id)
        val autoFile = File(dir, "autosave.json")
        autoFile.writeText(json.encodeToString(project.copy(updatedAtMs = System.currentTimeMillis())))
        activeRecoveryFlagFile.writeText(project.id)
    }

    fun clearActiveSessionFlag() {
        activeRecoveryFlagFile.delete()
    }

    suspend fun checkRecoverableProject(): SphereProject? = withContext(Dispatchers.IO) {
        if (!activeRecoveryFlagFile.exists()) return@withContext null
        val id = activeRecoveryFlagFile.readText().trim()
        if (id.isBlank()) return@withContext null
        val autoFile = File(projectDir(id), "autosave.json")
        if (!autoFile.exists()) return@withContext null
        runCatching { json.decodeFromString<SphereProject>(autoFile.readText()) }.getOrNull()
    }

    suspend fun openProject(projectId: String, preferAutosave: Boolean = false): SphereProject? =
        withContext(Dispatchers.IO) {
            val dir = projectDir(projectId)
            val autoFile = File(dir, "autosave.json")
            val mainFile = File(dir, "project.json")
            val target = if (preferAutosave && autoFile.exists()) autoFile else mainFile
            if (!target.exists()) return@withContext null
            runCatching { json.decodeFromString<SphereProject>(target.readText()) }.getOrNull()
        }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        dao.deleteProject(projectId)
        projectDir(projectId).deleteRecursively()
    }

    suspend fun createVersionSnapshot(project: SphereProject, label: String): ProjectSnapshotEntity =
        withContext(Dispatchers.IO) {
            val snapId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val snapFile = File(snapshotsDir(project.id), "$snapId.json")
            snapFile.writeText(json.encodeToString(project))
            val entity = ProjectSnapshotEntity(
                snapshotId = snapId,
                projectId = project.id,
                label = label,
                snapshotJsonPath = snapFile.absolutePath,
                createdAtMs = now
            )
            dao.insertSnapshot(entity)
            entity
        }

    suspend fun loadSnapshot(snapshot: ProjectSnapshotEntity): SphereProject? = withContext(Dispatchers.IO) {
        val file = File(snapshot.snapshotJsonPath)
        if (!file.exists()) return@withContext null
        runCatching { json.decodeFromString<SphereProject>(file.readText()) }.getOrNull()
    }

    suspend fun saveWaveformPyramid(path: String, pyramid: WaveformPyramid) = withContext(Dispatchers.IO) {
        File(path).apply { parentFile?.mkdirs() }.writeText(json.encodeToString(pyramid))
    }

    suspend fun loadWaveformPyramid(path: String): WaveformPyramid? = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.exists()) return@withContext null
        runCatching { json.decodeFromString<WaveformPyramid>(file.readText()) }.getOrNull()
    }

    suspend fun saveCustomEffectPreset(name: String, nodes: List<EffectNode>) = withContext(Dispatchers.IO) {
        dao.upsertEffectPreset(
            CustomEffectPresetEntity(
                name = name,
                chainJson = json.encodeToString(nodes),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun decodeEffectPreset(chainJson: String): List<EffectNode> =
        runCatching { json.decodeFromString<List<EffectNode>>(chainJson) }.getOrDefault(emptyList())

    suspend fun saveCustomExportPreset(name: String, config: ExportConfig) = withContext(Dispatchers.IO) {
        dao.upsertExportPreset(
            CustomExportPresetEntity(
                name = name,
                configJson = json.encodeToString(config),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun decodeExportPreset(configJson: String): ExportConfig? =
        runCatching { json.decodeFromString<ExportConfig>(configJson) }.getOrNull()

    suspend fun loadSettings(): AppSettings = withContext(Dispatchers.IO) {
        if (!settingsFile.exists()) return@withContext AppSettings()
        runCatching { json.decodeFromString<AppSettings>(settingsFile.readText()) }.getOrDefault(AppSettings())
    }

    suspend fun saveSettings(settings: AppSettings) = withContext(Dispatchers.IO) {
        settingsFile.writeText(json.encodeToString(settings))
    }

    fun calculateStorageUsageBytes(): Triple<Long, Long, Long> {
        val projectsSize = dirSize(projectsRootDir)
        val exportsSize = dirSize(exportsDir)
        val modelsSize = dirSize(aiModelsDir)
        return Triple(projectsSize, exportsSize, modelsSize)
    }

    suspend fun cleanupOrphanedCaches(): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        val allProjects = dao.getAllProjects().map { it.id }.toSet()
        projectsRootDir.listFiles()?.forEach { dir ->
            if (dir.isDirectory && dir.name !in allProjects) {
                freed += dirSize(dir)
                dir.deleteRecursively()
            }
        }
        context.cacheDir.listFiles()?.forEach { f ->
            freed += if (f.isDirectory) dirSize(f) else f.length()
            f.deleteRecursively()
        }
        freed
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    fun computeProjectDurationMs(project: SphereProject): Long {
        val maxFrame = project.tracks.flatMap { it.clips }
            .maxOfOrNull { it.timelineStartFrame + it.lengthFrames } ?: 0L
        return if (project.sampleRate <= 0) 0L else (maxFrame * 1000L) / project.sampleRate
    }
}
