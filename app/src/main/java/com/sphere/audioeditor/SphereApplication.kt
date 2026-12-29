package com.sphere.audioeditor

import android.app.Application
import com.sphere.audioeditor.audio.AiModelManager
import com.sphere.audioeditor.audio.AudioPlaybackEngine
import com.sphere.audioeditor.audio.ExportEngine
import com.sphere.audioeditor.audio.RecordingEngine
import com.sphere.audioeditor.project.ProjectRepository

class SphereApplication : Application() {
    lateinit var repository: ProjectRepository
        private set
    lateinit var playbackEngine: AudioPlaybackEngine
        private set
    lateinit var recordingEngine: RecordingEngine
        private set
    lateinit var exportEngine: ExportEngine
        private set
    lateinit var aiModelManager: AiModelManager
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ProjectRepository(this)
        playbackEngine = AudioPlaybackEngine(this)
        recordingEngine = RecordingEngine(this, repository)
        exportEngine = ExportEngine(this, repository)
        aiModelManager = AiModelManager(this, repository)
    }

    override fun onTerminate() {
        playbackEngine.release()
        super.onTerminate()
    }
}
