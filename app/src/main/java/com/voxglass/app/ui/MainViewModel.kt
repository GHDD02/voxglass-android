package com.voxglass.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voxglass.app.VoxGlassApplication
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.HistoryFilter
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.formatDuration
import com.voxglass.app.data.joinWordsPlain
import com.voxglass.app.engine.AsrEvent
import com.voxglass.app.engine.FileAsrUpdate
import com.voxglass.app.engine.LiveAsrUpdate
import com.voxglass.app.engine.LiveCaptureService
import com.voxglass.app.engine.ModelInstallState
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    val isDarkTheme: Boolean = true,
    val fontSizeSp: Int = 16,
    val showTimestamps: Boolean = true,
    val selectedSource: TranscriptSource = TranscriptSource.MICROPHONE,
    val selectedLangMode: LanguageMode = LanguageMode.AUTO,
    val modelState: ModelInstallState = ModelInstallState.Idle,
    val engineReady: Boolean = false,
    val engineError: String? = null,
    // Live stream state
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
    // Hotwords & Export
    val hotwords: List<String> = emptyList(),
    val showHotwordsSheet: Boolean = false,
    val exportRecord: TranscriptRecord? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoxGlassApplication
    private val installer = app.modelInstaller
    private val engine = app.asrEngine
    private val repo = app.transcriptRepository
    private val hotwordsStore = app.hotwordsStore

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<UiSnackbarMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiSnackbarMessage> = _messages.asSharedFlow()

    private var fileJob: Job? = null
    private var liveWasRunning = false
    private var discardingLive = false
    private var rejectedLive = false
    private var pendingWavPath: String? = null
    private var liveSessionStartedAt: Long = 0L

    init {
        viewModelScope.launch {
            installer.state.collect { state ->
                _uiState.update { it.copy(modelState = state) }
            }
        }
        viewModelScope.launch {
            hotwordsStore.words.collect { list ->
                _uiState.update { it.copy(hotwords = list) }
            }
        }
        viewModelScope.launch {
            repo.records.collect {
                refreshFilteredHistory()
            }
        }
        viewModelScope.launch {
            LiveCaptureService.status.collect { status ->
                if (status.error != null) {
                    _messages.tryEmit(UiSnackbarMessage(status.error))
                    if (!status.isRunning && !liveWasRunning) {
                        _uiState.update {
                            it.copy(
                                isRecording = false,
                                isPaused = false,
                                isDetectingLang = false
                            )
                        }
                    }
                }
                if (status.isRunning) {
                    liveWasRunning = true
                    pendingWavPath = status.wavPath
                    _uiState.update {
                        it.copy(
                            isRecording = true,
                            isPaused = status.isPaused,
                            liveElapsedSec = status.elapsedSec
                        )
                    }
                } else if (liveWasRunning) {
                    liveWasRunning = false
                    val shouldDiscard = discardingLive
                    val wasRejected = rejectedLive
                    discardingLive = false
                    rejectedLive = false
                    when {
                        wasRejected -> {
                            engine.abortLiveSession()
                            _uiState.update {
                                it.copy(
                                    isRecording = false,
                                    isPaused = false,
                                    isDetectingLang = false,
                                    liveOpenPartial = emptyList(),
                                    liveTailPartial = emptyList()
                                )
                            }
                        }
                        shouldDiscard -> {
                            engine.abortLiveSession()
                            clearLiveUi()
                        }
                        else -> {
                            finalizeLiveSession(status.wavPath ?: pendingWavPath, status.elapsedSec)
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            LiveCaptureService.chunks.collect { chunk ->
                if (!_uiState.value.isRecording || _uiState.value.isPaused) return@collect
                val peak = (chunk.rms * 4.2f).coerceIn(0.08f, 1f)
                _uiState.update { st ->
                    val nextWave = (st.liveWaveform + peak).takeLast(96)
                    st.copy(liveWaveform = nextWave, liveElapsedSec = chunk.elapsedSec)
                }
                val updates = engine.pushLiveAudio(chunk.pcm16k)
                applyLiveUpdates(updates)
            }
        }
        bootstrapModels()
    }

    fun bootstrapModels() {
        viewModelScope.launch {
            _uiState.update { it.copy(engineError = null) }
            val installResult = installer.ensureInstalled()
            installResult.onSuccess { paths ->
                engine.initialize(paths)
                    .onSuccess {
                        _uiState.update { it.copy(engineReady = true, engineError = null) }
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(engineReady = false, engineError = err.message ?: "Ошибка загрузки TinyASR")
                        }
                    }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(engineReady = false, engineError = err.message ?: "Ошибка распаковки моделей")
                }
            }
        }
    }

    fun selectTab(tab: AppTab) = _uiState.update { it.copy(selectedTab = tab) }

    fun toggleTheme() = _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }

    fun cycleFontSize() = _uiState.update {
        val next = when (it.fontSizeSp) {
            15 -> 18
            18 -> 21
            else -> 15
        }
        it.copy(fontSizeSp = next)
    }

    fun toggleTimestamps() = _uiState.update { it.copy(showTimestamps = !it.showTimestamps) }

    fun selectSource(source: TranscriptSource) = _uiState.update { it.copy(selectedSource = source) }

    fun selectLangMode(mode: LanguageMode) = _uiState.update { it.copy(selectedLangMode = mode) }

    fun dismissLiveRejection() = _uiState.update { it.copy(liveRejection = null) }

    fun dismissFileRejection() = _uiState.update { it.copy(fileRejection = null) }

    fun startMicRecording(context: Context) {
        if (!_uiState.value.engineReady) {
            _messages.tryEmit(UiSnackbarMessage("Модели ещё загружаются"))
            return
        }
        viewModelScope.launch {
            prepareLiveUi(TranscriptSource.MICROPHONE)
            engine.beginLiveSession(_uiState.value.selectedLangMode, hotwordsStore.asContextCaption())
            LiveCaptureService.startMic(context)
        }
    }

    fun startSystemRecording(context: Context, resultCode: Int, data: Intent) {
        if (!_uiState.value.engineReady) {
            _messages.tryEmit(UiSnackbarMessage("Модели ещё загружаются"))
            return
        }
        viewModelScope.launch {
            prepareLiveUi(TranscriptSource.SYSTEM)
            engine.beginLiveSession(_uiState.value.selectedLangMode, hotwordsStore.asContextCaption())
            LiveCaptureService.startSystem(context, resultCode, data)
        }
    }

    private fun prepareLiveUi(source: TranscriptSource) {
        discardingLive = false
        rejectedLive = false
        liveSessionStartedAt = System.currentTimeMillis()
        pendingWavPath = null
        _uiState.update {
            it.copy(
                selectedSource = source,
                isRecording = true,
                isPaused = false,
                isDetectingLang = true,
                liveDetectedLang = "",
                liveElapsedSec = 0f,
                liveWaveform = emptyList(),
                liveWords = emptyList(),
                liveOpenPartial = emptyList(),
                liveTailPartial = emptyList(),
                liveBookmarks = emptyList(),
                liveRejection = null,
                lastLiveRecord = null
            )
        }
    }

    fun togglePauseRecording(context: Context) {
        if (_uiState.value.isPaused) {
            LiveCaptureService.resume(context)
        } else {
            LiveCaptureService.pause(context)
        }
    }

    fun finishRecording(context: Context) {
        discardingLive = false
        LiveCaptureService.stop(context)
    }

    fun discardRecording(context: Context) {
        discardingLive = true
        LiveCaptureService.stop(context)
        _messages.tryEmit(UiSnackbarMessage("Запись сброшена"))
    }

    private suspend fun finalizeLiveSession(wavPath: String?, elapsedSec: Float) {
        val updates = engine.finishLiveSession()
        applyLiveUpdates(updates)

        val st = _uiState.value
        _uiState.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                isDetectingLang = false,
                liveOpenPartial = emptyList(),
                liveTailPartial = emptyList()
            )
        }

        if (st.liveRejection != null || st.liveWords.isEmpty()) {
            return
        }

        val dateTitle = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("ru"))
            .format(Date(liveSessionStartedAt.takeIf { it > 0L } ?: System.currentTimeMillis()))
        val record = TranscriptRecord(
            id = UUID.randomUUID().toString(),
            title = "${st.selectedSource.label} · $dateTitle",
            createdAtMillis = liveSessionStartedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
            source = st.selectedSource,
            language = st.liveDetectedLang.ifEmpty { "ru" },
            durationSec = maxOf(elapsedSec, st.liveWords.lastOrNull()?.end ?: 0f),
            words = st.liveWords,
            bookmarks = st.liveBookmarks,
            waveform = st.liveWaveform,
            audioPath = wavPath
        )
        repo.upsert(record)
        _uiState.update { it.copy(lastLiveRecord = record) }
        _messages.tryEmit(UiSnackbarMessage("Сохранено в историю (${record.wordCount} сл.)"))
    }

    private fun clearLiveUi() {
        _uiState.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                isDetectingLang = false,
                liveDetectedLang = "",
                liveElapsedSec = 0f,
                liveWaveform = emptyList(),
                liveWords = emptyList(),
                liveOpenPartial = emptyList(),
                liveTailPartial = emptyList(),
                liveBookmarks = emptyList(),
                liveRejection = null
            )
        }
    }

    private fun applyLiveUpdates(updates: List<LiveAsrUpdate>) {
        if (updates.isEmpty()) return
        for (u in updates) {
            when (u) {
                is LiveAsrUpdate.LanguageConfirmed -> {
                    _uiState.update {
                        it.copy(
                            isDetectingLang = false,
                            liveDetectedLang = u.lang
                        )
                    }
                }

                is LiveAsrUpdate.Events -> {
                    _uiState.update { st ->
                        var words = st.liveWords
                        var open = st.liveOpenPartial
                        var tail = st.liveTailPartial
                        for (ev in u.events) {
                            when (ev) {
                                is AsrEvent.Commit -> {
                                    words = words + ev.words
                                }
                                is AsrEvent.Replace -> {
                                    words = ev.words
                                }
                                is AsrEvent.Partial -> {
                                    open = ev.open
                                    tail = ev.tail
                                }
                                is AsrEvent.Eou -> Unit
                            }
                        }
                        st.copy(liveWords = words, liveOpenPartial = open, liveTailPartial = tail)
                    }
                }

                is LiveAsrUpdate.UnsupportedLanguage -> {
                    _uiState.update {
                        it.copy(
                            isDetectingLang = false,
                            liveWords = emptyList(),
                            liveOpenPartial = emptyList(),
                            liveTailPartial = emptyList(),
                            liveRejection = RejectionBannerState(
                                isNoSpeech = false,
                                detectedLang = u.detectedLang
                            )
                        )
                    }
                    if (_uiState.value.isRecording) {
                        rejectedLive = true
                        LiveCaptureService.stop(app)
                    }
                }

                LiveAsrUpdate.NoSpeech -> {
                    _uiState.update {
                        it.copy(
                            isDetectingLang = false,
                            liveRejection = RejectionBannerState(isNoSpeech = true)
                        )
                    }
                }

                is LiveAsrUpdate.Error -> {
                    _messages.tryEmit(UiSnackbarMessage(u.message))
                }
            }
        }
    }

    fun addBookmarkNow() {
        val st = _uiState.value
        val time = st.liveElapsedSec
        val wordIdx = st.liveWords.lastIndex.coerceAtLeast(-1)
        val snippet = st.liveWords.takeLast(4).joinToString(" ") { it.text }.ifBlank { "Момент ${formatDuration(time)}" }
        val bm = Bookmark(
            id = UUID.randomUUID().toString(),
            timeSec = time,
            label = snippet.take(48),
            wordIndex = wordIdx
        )
        _uiState.update { it.copy(liveBookmarks = (it.liveBookmarks + bm).sortedBy { b -> b.timeSec }) }
        _messages.tryEmit(UiSnackbarMessage("Метка добавлена: ${formatDuration(time)}"))
    }

    fun bookmarkLiveWord(wordIndex: Int) {
        val st = _uiState.value
        val w = st.liveWords.getOrNull(wordIndex) ?: return
        val bm = Bookmark(
            id = UUID.randomUUID().toString(),
            timeSec = w.start,
            label = w.text.take(48),
            wordIndex = wordIndex
        )
        _uiState.update { it.copy(liveBookmarks = (it.liveBookmarks + bm).sortedBy { b -> b.timeSec }) }
        st.lastLiveRecord?.let { rec -> repo.addBookmark(rec.id, bm) }
        _messages.tryEmit(UiSnackbarMessage("★ Метка на ${formatDuration(w.start)}"))
    }

    fun editLiveWord(wordIndex: Int, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        _uiState.update { st ->
            if (wordIndex !in st.liveWords.indices) st
            else {
                val updated = st.liveWords.toMutableList()
                updated[wordIndex] = updated[wordIndex].copy(text = clean)
                val updatedRec = st.lastLiveRecord?.copy(words = updated)
                if (updatedRec != null) repo.upsert(updatedRec)
                st.copy(liveWords = updated, lastLiveRecord = updatedRec)
            }
        }
        _messages.tryEmit(UiSnackbarMessage("Слово обновлено"))
    }

    fun handleIncomingFile(uri: Uri) {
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
        var confirmedLang = ""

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
                hotwordsCaption = hotwordsStore.asContextCaption()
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
                        val snapshot = accumulatedWords.toList()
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
                        val finalRecord = TranscriptRecord(
                            id = recId,
                            title = displayName,
                            createdAtMillis = createdAt,
                            source = TranscriptSource.FILE,
                            language = update.lang.ifEmpty { confirmedLang.ifEmpty { "ru" } },
                            durationSec = maxOf(update.durationSec, accumulatedWords.lastOrNull()?.end ?: 0f),
                            words = accumulatedWords.toList(),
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

    fun addHotword(word: String) {
        if (hotwordsStore.add(word)) {
            viewModelScope.launch { engine.updateLiveHotwords(hotwordsStore.asContextCaption()) }
        }
    }

    fun removeHotword(word: String) {
        hotwordsStore.remove(word)
        viewModelScope.launch { engine.updateLiveHotwords(hotwordsStore.asContextCaption()) }
    }

    fun clearHotwords() {
        hotwordsStore.clear()
        viewModelScope.launch { engine.updateLiveHotwords(null) }
    }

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
