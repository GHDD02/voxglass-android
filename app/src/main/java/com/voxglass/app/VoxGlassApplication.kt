package com.voxglass.app

import android.app.Application
import com.voxglass.app.data.AppSettingsStore
import com.voxglass.app.data.HotwordsStore
import com.voxglass.app.data.TranscriptRepository
import com.voxglass.app.engine.LiveSessionController
import com.voxglass.app.engine.ModelInstaller
import com.voxglass.app.engine.TinyAsrEngine

class VoxGlassApplication : Application() {
    lateinit var modelInstaller: ModelInstaller
        private set
    lateinit var asrEngine: TinyAsrEngine
        private set
    lateinit var transcriptRepository: TranscriptRepository
        private set
    lateinit var hotwordsStore: HotwordsStore
        private set
    lateinit var appSettingsStore: AppSettingsStore
        private set
    lateinit var liveSessionController: LiveSessionController
        private set

    override fun onCreate() {
        super.onCreate()
        modelInstaller = ModelInstaller(this)
        asrEngine = TinyAsrEngine()
        transcriptRepository = TranscriptRepository(filesDir)
        hotwordsStore = HotwordsStore(filesDir)
        appSettingsStore = AppSettingsStore(filesDir)
        liveSessionController = LiveSessionController(
            appContext = this,
            installer = modelInstaller,
            engine = asrEngine,
            repo = transcriptRepository,
            hotwordsStore = hotwordsStore,
            settingsStore = appSettingsStore
        )
        Thread {
            runCatching { transcriptRepository.pruneOrphanedRecordings() }
        }.apply {
            name = "voxglass-wav-prune"
            isDaemon = true
            start()
        }
    }
}
