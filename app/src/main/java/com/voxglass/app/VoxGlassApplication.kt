package com.voxglass.app

import android.app.Application
import androidx.emoji2.bundled.BundledEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import com.voxglass.app.data.AppSettingsStore
import com.voxglass.app.data.HotwordsStore
import com.voxglass.app.data.TranscriptRepository
import com.voxglass.app.engine.LiveSessionController
import com.voxglass.app.engine.ModelInstaller
import com.voxglass.app.engine.TinyAsrEngine
import com.voxglass.app.engine.VoiceInputArbiter
import com.voxglass.app.ime.ClipboardHistoryStore
import com.voxglass.app.ime.EmojiCatalog
import com.voxglass.app.ime.ImeDictionaryEngine
import com.voxglass.app.ime.ImeVoiceController
import com.voxglass.app.ime.KeyboardSettingsStore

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
    lateinit var voiceInputArbiter: VoiceInputArbiter
        private set
    lateinit var keyboardSettingsStore: KeyboardSettingsStore
        private set
    lateinit var clipboardHistoryStore: ClipboardHistoryStore
        private set
    lateinit var imeDictionaryEngine: ImeDictionaryEngine
        private set
    lateinit var emojiCatalog: EmojiCatalog
        private set
    lateinit var liveSessionController: LiveSessionController
        private set
    lateinit var imeVoiceController: ImeVoiceController
        private set

    override fun onCreate() {
        super.onCreate()
        runCatching {
            val emojiExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "voxglass-emoji").apply { isDaemon = true }
            }
            val config = BundledEmojiCompatConfig(this, emojiExecutor).setReplaceAll(false)
            EmojiCompat.init(config)
        }
        modelInstaller = ModelInstaller(this)
        asrEngine = TinyAsrEngine()
        transcriptRepository = TranscriptRepository(filesDir)
        hotwordsStore = HotwordsStore(filesDir)
        appSettingsStore = AppSettingsStore(filesDir)
        voiceInputArbiter = VoiceInputArbiter()
        keyboardSettingsStore = KeyboardSettingsStore(filesDir)
        clipboardHistoryStore = ClipboardHistoryStore(filesDir)
        imeDictionaryEngine = ImeDictionaryEngine()
        emojiCatalog = EmojiCatalog()
        liveSessionController = LiveSessionController(
            appContext = this,
            installer = modelInstaller,
            engine = asrEngine,
            repo = transcriptRepository,
            hotwordsStore = hotwordsStore,
            settingsStore = appSettingsStore,
            voiceInputArbiter = voiceInputArbiter
        )
        imeVoiceController = ImeVoiceController(
            appContext = this,
            engine = asrEngine,
            liveController = liveSessionController,
            hotwordsStore = hotwordsStore,
            settingsStore = appSettingsStore,
            arbiter = voiceInputArbiter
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
