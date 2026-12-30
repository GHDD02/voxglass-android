package com.voxglass.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voxglass.app.VoxGlassApplication
import com.voxglass.app.data.AppSettings
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.ContextProfile
import com.voxglass.app.data.HistoryFilter
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TextPostProcessor
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.joinWordsPlain
import com.voxglass.app.engine.FileAsrUpdate
import com.voxglass.app.engine.ModelInstallState
import com.voxglass.app.ime.KeyboardSettings
import com.voxglass.app.ui.components.AppTab
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class RejectionBannerState(
    val isNoSpeech: Boolean,
    val detectedLang: String? = null
)

data class UiSnackbarMessage(
    val message: String,
    val undoRecord: TranscriptRecord? = null
)

data class MainUiState(
    val selectedTab: AppTab = AppTab.STREAM,
    val settings: AppSettings = AppSettings(),
    val keyboardSettings: KeyboardSettings = KeyboardSettings(),
    val clipboardCount: Int = 0,
    val showKeyboardSettings: Boolean = false,
    val selectedSource: TranscriptSource = TranscriptSource.MICROPHONE,
    val selectedLangMode: LanguageMode = LanguageMode.AUTO,
    val modelState: ModelInstallState = ModelInstallState.Idle,
    val engineReady: Boolean = false,
    val engineError: String? = null,
    val overlayRunning: Boolean = false,
    // Live stream state (mirrored from application-scoped LiveSessionController)
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val isDetectingLang: Boolean = false,
    val liveDetectedLang: String = "",
    val liveElapsedSec: Float = 0f,
    val liveWaveform: List<Float> = emptyList(),
    val liveWords: List<TranscriptWord> = emptyList(),
    val liveOpenPartial: List<TranscriptWord> = emptyList(),
    val liveTailPartial: List<TranscriptWord> = emptyList(),
    val liveBookmarks: List<Bookmark> = emptyList(),
    val liveRejection: RejectionBannerState? = null,
    val lastLiveRecord: TranscriptRecord? = null,
    // File transcription state
    val fileProcessing: Boolean = false,
    val fileProgress: Float = 0f,
    val fileStage: String = "",
    val activeFileRecord: TranscriptRecord? = null,
    val activeFileUri: String? = null,
    val fileRejection: RejectionBannerState? = null,
    // History state
    val historyRecords: List<TranscriptRecord> = emptyList(),
    val historyQuery: String = "",
    val historyFilter: HistoryFilter = HistoryFilter.ALL,
    // Context & Quality sheets & Export
    val contextProfile: ContextProfile = ContextProfile(),
    val showHotwordsSheet: Boolean = false,
    val showQualitySheet: Boolean = false,
    val exportRecord: TranscriptRecord? = null
) {
    val isDarkTheme: Boolean get() = settings.isDarkTheme
    val fontSizeSp: Int get() = settings.fontSizeSp
    val showTimestamps: Boolean get() = settings.showTimestamps
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoxGlassApplication
    private val engine = app.asrEngine
    private val repo = app.transcriptRepository
    private val hotwordsStore = app.hotwordsStore
    private val settingsStore = app.appSettingsStore
    private val keyboardSettingsStore = app.keyboardSettingsStore
    private val clipboardHistoryStore = app.clipboardHistoryStore
    private val liveController = app.liveSessionController

    private val _uiState = MutableStateFlow(
        MainUiState(
            settings = settingsStore.settings.value,
            keyboardSettings = keyboardSettingsStore.settings.value,
            clipboardCount = clipboardHistoryStore.entries.value.size
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<UiSnackbarMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiSnackbarMessage> = _messages.asSharedFlow()

    private var fileJob: Job? = null

    init {
        viewModelScope.launch {
            settingsStore.settings.collect { s ->
                _uiState.update { it.copy(settings = s) }
            }
        }
        viewModelScope.launch {
            keyboardSettingsStore.settings.collect { ks ->
                _uiState.update { it.copy(keyboardSettings = ks) }
            }
        }
        viewModelScope.launch {
            clipboardHistoryStore.entries.collect { list ->
                _uiState.update { it.copy(clipboardCount = list.size) }
            }
        }
        viewModelScope.launch {
            hotwordsStore.profile.collect { profile ->
                _uiState.update { it.copy(contextProfile = profile) }
            }
        }
        viewModelScope.launch {
            repo.records.collect {
                refreshFilteredHistory()
            }
        }
        viewModelScope.launch {
            liveController.state.collect { live ->
                _uiState.update {
                    it.copy(
                        modelState = live.modelState,
                        engineReady = live.engineReady,
                        engineError = live.engineError,
                        selectedSource = live.selectedSource,
                        selectedLangMode = live.selectedLangMode,
                        overlayRunning = live.overlayRunning,
                        isRecording = live.isRecording,
                        isPaused = live.isPaused,
                        isDetectingLang = live.isDetectingLang,
                        liveDetectedLang = live.detectedLang,
                        liveElapsedSec = live.elapsedSec,
                        liveWaveform = live.waveform,
                        liveWords = live.words,
                        liveOpenPartial = live.openPartial,
                        liveTailPartial = live.tailPartial,
                        liveBookmarks = live.bookmarks,
                        liveRejection = live.rejection?.let { r ->
                            RejectionBannerState(isNoSpeech = r.isNoSpeech, detectedLang = r.detectedLang)
                        },
                        lastLiveRecord = live.lastRecord
                    )
                }
            }
        }
        viewModelScope.launch {
            liveController.messages.collect { text ->
                _messages.tryEmit(UiSnackbarMessage(text))
            }
        }
    }

    fun bootstrapModels() = liveController.bootstrapModels()

    fun selectTab(tab: AppTab) = _uiState.update { it.copy(selectedTab = tab) }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settingsStore.update(transform)
    }

    fun toggleTheme() {
        settingsStore.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun cycleFontSize() {
        settingsStore.update {
            val next = when (it.fontSizeSp) {
                15 -> 18
                18 -> 21
                else -> 15
            }
            it.copy(fontSizeSp = next)
        }
    }

    fun toggleTimestamps() {
        settingsStore.update { it.copy(showTimestamps = !it.showTimestamps) }
    }

    fun selectSource(source: TranscriptSource) = liveController.selectSource(source)

    fun selectLangMode(mode: LanguageMode) = liveController.selectLangMode(mode)

    fun dismissLiveRejection() = liveController.dismissRejection()

    fun dismissFileRejection() = _uiState.update { it.copy(fileRejection = null) }

    fun startMicRecording(context: Context) = liveController.startMicRecording(context)

    fun startSystemRecording(context: Context, resultCode: Int, data: Intent) =
        liveController.startSystemRecording(context, resultCode, data)

    fun togglePauseRecording(context: Context) = liveController.togglePauseRecording(context)

    fun finishRecording(context: Context) = liveController.finishRecording(context)

    fun discardRecording(context: Context) = liveController.discardRecording(context)

    fun addBookmarkNow() = liveController.addBookmarkNow()

    fun bookmarkLiveWord(wordIndex: Int) = liveController.bookmarkLiveWord(wordIndex)

    fun editLiveWord(wordIndex: Int, newText: String) = liveController.editLiveWord(wordIndex, newText)

    fun handleIncomingFile(uri: Uri) {
        if (liveController.isLiveRecording) {
            _messages.tryEmit(UiSnackbarMessage("Остановите текущую запись перед обработкой файла"))
            return
        }
        selectTab(AppTab.FILES)
        if (!_uiState.value.engineReady) {
            _messages.tryEmit(UiSnackbarMessage("Модели ещё загружаются — попробуйте через пару секунд"))
            return
        }
        fileJob?.cancel()
        val displayName = resolveDisplayName(uri) ?: "Аудиофайл"
        val recId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        val accumulatedWords = mutableListOf<TranscriptWord>()
        val previewWords = mutableListOf<TranscriptWord>()
        var confirmedLang = ""
        val activeSettings = settingsStore.settings.value
        val activeProfile = hotwordsStore.profile.value

        _uiState.update {
            it.copy(
                fileProcessing = true,
                fileProgress = 0.02f,
                fileStage = "Открытие файла…",
                fileRejection = null,
                activeFileUri = uri.toString(),
                activeFileRecord = TranscriptRecord(
                    id = recId,
                    title = displayName,
                    createdAtMillis = createdAt,
                    source = TranscriptSource.FILE,
                    language = "",
                    durationSec = 0f,
                    words = emptyList(),
                    audioPath = uri.toString()
                )
            )
        }

        fileJob = viewModelScope.launch {
            engine.transcribeFile(
                context = app,
                uri = uri,
                mode = _uiState.value.selectedLangMode,
                profile = activeProfile,
                beam = activeSettings.activeBeam,
                dspEnabled = activeSettings.dspEnabled
            ) { update ->
                when (update) {
                    is FileAsrUpdate.Progress -> {
                        _uiState.update {
                            it.copy(fileProgress = update.progress, fileStage = update.stage)
                        }
                    }

                    is FileAsrUpdate.LanguageConfirmed -> {
                        confirmedLang = update.lang
                        _uiState.update { st ->
                            st.copy(
                                activeFileRecord = st.activeFileRecord?.copy(language = update.lang)
                            )
                        }
                    }

                    is FileAsrUpdate.WordsChunk -> {
                        accumulatedWords.addAll(update.words)
                        val chunkProcessed = TextPostProcessor.processWords(
                            update.words,
                            hotwordsStore.profile.value.autoReplaces
                        )
                        previewWords.addAll(chunkProcessed)
                        val snapshot = previewWords.toList()
                        _uiState.update { st ->
                            st.copy(
                                fileProgress = update.progress,
                                activeFileRecord = st.activeFileRecord?.copy(
                                    words = snapshot,
                                    durationSec = maxOf(st.activeFileRecord.durationSec, snapshot.lastOrNull()?.end ?: 0f)
                                )
                            )
                        }
                    }

                    is FileAsrUpdate.Completed -> {
                        val processed = TextPostProcessor.processWords(
                            accumulatedWords.toList(),
                            hotwordsStore.profile.value.autoReplaces
                        )
                        val finalRecord = TranscriptRecord(
                            id = recId,
                            title = displayName,
                            createdAtMillis = createdAt,
                            source = TranscriptSource.FILE,
                            language = update.lang.ifEmpty { confirmedLang.ifEmpty { "ru" } },
                            durationSec = maxOf(update.durationSec, processed.lastOrNull()?.end ?: 0f),
                            words = processed,
                            waveform = update.waveform,
                            audioPath = uri.toString()
                        )
                        repo.upsert(finalRecord)
                        _uiState.update {
                            it.copy(
                                fileProcessing = false,
                                fileProgress = 1f,
                                fileStage = "Готово",
                                activeFileRecord = finalRecord
                            )
                        }
                        _messages.tryEmit(UiSnackbarMessage("Файл распознан (${finalRecord.wordCount} сл.)"))
                    }

                    is FileAsrUpdate.UnsupportedLanguage -> {
                        _uiState.update {
                            it.copy(
                                fileProcessing = false,
                                fileProgress = 0f,
                                activeFileRecord = null,
                                fileRejection = RejectionBannerState(
                                    isNoSpeech = false,
                                    detectedLang = update.detectedLang
                                )
                            )
                        }
                    }

                    FileAsrUpdate.NoSpeech -> {
                        _uiState.update {
                            it.copy(
                                fileProcessing = false,
                                fileProgress = 0f,
                                activeFileRecord = null,
                                fileRejection = RejectionBannerState(isNoSpeech = true)
                            )
                        }
                    }

                    is FileAsrUpdate.Error -> {
                        _uiState.update {
                            it.copy(fileProcessing = false, fileProgress = 0f)
                        }
                        _messages.tryEmit(UiSnackbarMessage(update.message))
                    }
                }
            }
        }
    }

    fun cancelFileProcessing() {
        fileJob?.cancel()
        fileJob = null
        _uiState.update { it.copy(fileProcessing = false, fileProgress = 0f, fileStage = "Отменено") }
    }

    fun setHistoryQuery(query: String) {
        _uiState.update { it.copy(historyQuery = query) }
        refreshFilteredHistory()
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _uiState.update { it.copy(historyFilter = filter) }
        refreshFilteredHistory()
    }

    private fun refreshFilteredHistory() {
        val st = _uiState.value
        _uiState.update { it.copy(historyRecords = repo.filter(st.historyQuery, st.historyFilter)) }
    }

    fun openHistoryRecord(record: TranscriptRecord) {
        _uiState.update {
            it.copy(
                selectedTab = AppTab.FILES,
                activeFileRecord = record,
                activeFileUri = record.audioPath,
                fileRejection = null,
                fileProcessing = false
            )
        }
    }

    fun toggleFavorite(id: String) = repo.toggleFavorite(id)

    fun renameRecord(id: String, newTitle: String) = repo.rename(id, newTitle)

    fun deleteRecord(id: String) {
        val removed = repo.delete(id) ?: return
        _messages.tryEmit(UiSnackbarMessage("Удалено: ${removed.title}", undoRecord = removed))
    }

    fun restoreRecord(record: TranscriptRecord) {
        repo.restore(record)
    }

    fun openHotwordsSheet() = _uiState.update { it.copy(showHotwordsSheet = true) }
    fun closeHotwordsSheet() = _uiState.update { it.copy(showHotwordsSheet = false) }

    fun openQualitySheet() = _uiState.update { it.copy(showQualitySheet = true) }
    fun closeQualitySheet() = _uiState.update { it.copy(showQualitySheet = false) }

    fun openKeyboardSettings() = _uiState.update { it.copy(showKeyboardSettings = true) }
    fun closeKeyboardSettings() = _uiState.update { it.copy(showKeyboardSettings = false) }

    fun updateKeyboardSettings(transform: (KeyboardSettings) -> KeyboardSettings) {
        keyboardSettingsStore.update(transform)
    }

    fun clearClipboardHistory() {
        clipboardHistoryStore.clearAll()
        _messages.tryEmit(UiSnackbarMessage("История буфера очищена"))
    }

    fun clearUserDictionary() {
        keyboardSettingsStore.clearUserDictionary()
        _messages.tryEmit(UiSnackbarMessage("Изученные слова удалены"))
    }

    fun setContextTitle(title: String) = hotwordsStore.setContextTitle(title)
    fun setContextDescription(desc: String) = hotwordsStore.setContextDescription(desc)

    fun addHotword(word: String) {
        hotwordsStore.add(word)
    }

    fun removeHotword(word: String) {
        hotwordsStore.remove(word)
    }

    fun clearHotwords() {
        hotwordsStore.clear()
    }

    fun addAutoReplace(from: String, to: String) {
        if (hotwordsStore.addAutoReplace(from, to)) {
            _messages.tryEmit(UiSnackbarMessage("Правило добавлено"))
        }
    }

    fun removeAutoReplace(from: String) = hotwordsStore.removeAutoReplace(from)

    fun clearAutoReplaces() = hotwordsStore.clearAutoReplaces()

    fun buildLiveExportRecord(): TranscriptRecord? {
        val st = _uiState.value
        st.lastLiveRecord?.let { return it }
        if (st.liveWords.isEmpty()) return null
        return TranscriptRecord(
            id = "live_draft",
            title = "Запись VoxGlass",
            createdAtMillis = System.currentTimeMillis(),
            source = st.selectedSource,
            language = st.liveDetectedLang.ifEmpty { "ru" },
            durationSec = st.liveElapsedSec,
            words = st.liveWords,
            bookmarks = st.liveBookmarks
        )
    }

    fun getLivePlainText(): String = joinWordsPlain(_uiState.value.liveWords)

    fun getActiveFilePlainText(): String = joinWordsPlain(_uiState.value.activeFileRecord?.words.orEmpty())

    fun openExportSheet(record: TranscriptRecord?) {
        if (record == null) return
        _uiState.update { it.copy(exportRecord = record) }
    }

    fun closeExportSheet() = _uiState.update { it.copy(exportRecord = null) }

    fun showToast(msg: String) {
        _messages.tryEmit(UiSnackbarMessage(msg))
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    override fun onCleared() {
        fileJob?.cancel()
        super.onCleared()
    }
}
