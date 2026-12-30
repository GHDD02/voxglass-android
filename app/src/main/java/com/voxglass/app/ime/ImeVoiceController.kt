package com.voxglass.app.ime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.voxglass.app.data.AppSettingsStore
import com.voxglass.app.data.HotwordsStore
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TextPostProcessor
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.joinWordsPlain
import com.voxglass.app.engine.AsrEvent
import com.voxglass.app.engine.LiveAsrUpdate
import com.voxglass.app.engine.LiveSessionController
import com.voxglass.app.engine.NativeBridge
import com.voxglass.app.engine.TinyAsrEngine
import com.voxglass.app.engine.VoiceInputArbiter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

sealed interface VoiceStageState {
    data object Idle : VoiceStageState
    data class Loading(val label: String) : VoiceStageState
    data class Listening(
        val langLabel: String,
        val committedText: String,
        val partialText: String,
        val rmsLevel: Float,
        val isLocked: Boolean,
        val elapsedSec: Float
    ) : VoiceStageState
    data class Processing(val text: String) : VoiceStageState
    data class Error(val message: String, val needsPermission: Boolean = false) : VoiceStageState
}

/**
 * Shared offline dictation controller powering VoxGlass Keyboard hold-spacebar/mic voice input
 * and Android's system RecognitionService. Uses TinyASR lazily and coordinates via VoiceInputArbiter.
 */
class ImeVoiceController(
    private val appContext: Context,
    private val engine: TinyAsrEngine,
    private val liveController: LiveSessionController,
    private val hotwordsStore: HotwordsStore,
    private val settingsStore: AppSettingsStore,
    private val arbiter: VoiceInputArbiter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<VoiceStageState>(VoiceStageState.Idle)
    val state: StateFlow<VoiceStageState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private var activeOwner: VoiceInputArbiter.Owner = VoiceInputArbiter.Owner.NONE
    private var committedWords: List<TranscriptWord> = emptyList()
    private var partialText: String = ""
    private var langLabel: String = "RU/EN"
    private var locked: Boolean = false
    private var startedAtMs: Long = 0L
    private var onFinalCallback: ((String) -> Unit)? = null
    private var onPartialCallback: ((String) -> Unit)? = null
    private var onRmsCallback: ((Float) -> Unit)? = null

    @Volatile
    private var stopRequested: Boolean = false

    @Volatile
    private var cancelRequested: Boolean = false

    fun isActive(): Boolean = _state.value !is VoiceStageState.Idle

    fun start(
        owner: VoiceInputArbiter.Owner = VoiceInputArbiter.Owner.IME_VOICE,
        langPref: VoiceLangPref,
        activeKeyboardLang: KeyboardLanguage,
        isLocked: Boolean = false,
        onPartial: ((String) -> Unit)? = null,
        onRms: ((Float) -> Unit)? = null,
        onFinal: (String) -> Unit
    ): Boolean {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.value = VoiceStageState.Error("Нужен доступ к микрофону", needsPermission = true)
            return false
        }
        if (!arbiter.acquire(owner)) {
            _state.value = VoiceStageState.Error("Микрофон занят активной записью VoxGlass")
            return false
        }
        recordJob?.cancel()
        activeOwner = owner
        locked = isLocked
        stopRequested = false
        cancelRequested = false
        committedWords = emptyList()
        partialText = ""
        onFinalCallback = onFinal
        onPartialCallback = onPartial
        onRmsCallback = onRms
        startedAtMs = System.currentTimeMillis()

        val mode = when (langPref) {
            VoiceLangPref.AUTO -> LanguageMode.AUTO
            VoiceLangPref.CURRENT -> if (activeKeyboardLang == KeyboardLanguage.EN) LanguageMode.EN else LanguageMode.RU
            VoiceLangPref.RU -> LanguageMode.RU
            VoiceLangPref.EN -> LanguageMode.EN
        }
        langLabel = when (mode) {
            LanguageMode.AUTO -> "RU/EN"
            LanguageMode.RU -> "RU"
            LanguageMode.EN -> "EN"
        }

        _state.value = VoiceStageState.Loading("Загрузка TinyASR…")
        recordJob = scope.launch { runDictationLoop(mode, owner) }
        return true
    }

    fun setLocked(isLocked: Boolean) {
        locked = isLocked
        val cur = _state.value
        if (cur is VoiceStageState.Listening) {
            _state.value = cur.copy(isLocked = isLocked)
        }
    }

    fun stopAndCommit() {
        stopRequested = true
    }

    fun cancel() {
        cancelRequested = true
        stopRequested = true
        recordJob?.cancel()
        resetIdle()
    }

    fun dismissError() {
        if (_state.value is VoiceStageState.Error) {
            _state.value = VoiceStageState.Idle
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runDictationLoop(mode: LanguageMode, owner: VoiceInputArbiter.Owner) {
        var recorder: AudioRecord? = null
        var suppressor: NoiseSuppressor? = null
        var dspHandle: Long = 0L
        val rules = hotwordsStore.profile.value.autoReplaces
        val appSettings = settingsStore.settings.value

        try {
            val readyRes = liveController.awaitModelsReady()
            if (readyRes.isFailure) {
                _state.value = VoiceStageState.Error(
                    readyRes.exceptionOrNull()?.message ?: "Не удалось загрузить модель TinyASR"
                )
                return
            }
            if (cancelRequested) return

            engine.beginLiveSession(
                mode = mode,
                profile = hotwordsStore.profile.value,
                beam = appSettings.activeBeam,
                cinemaMode = false,
                fastStart = true
            )

            val minBuf = AudioRecord.getMinBufferSize(
                16_000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(6_400)

            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                16_000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                _state.value = VoiceStageState.Error("Не удалось открыть микрофон")
                return
            }
            if (appSettings.micNoiseSuppressor && NoiseSuppressor.isAvailable()) {
                runCatching { suppressor = NoiseSuppressor.create(recorder.audioSessionId) }
            }
            if (appSettings.dspEnabled) {
                dspHandle = runCatching { NativeBridge.nativeDspCreate() }.getOrDefault(0L)
            }

            recorder.startRecording()
            startedAtMs = System.currentTimeMillis()
            val pcmShort = ShortArray(1_600) // 100 ms chunks
            var smoothRms = 0f

            _state.value = VoiceStageState.Listening(
                langLabel = langLabel,
                committedText = "",
                partialText = "",
                rmsLevel = 0.08f,
                isLocked = locked,
                elapsedSec = 0f
            )

            while (scope.isActive && !stopRequested && !cancelRequested) {
                val read = recorder.read(pcmShort, 0, pcmShort.size)
                if (read <= 0) continue

                val floats = FloatArray(read) { i -> pcmShort[i] / 32768f }
                if (dspHandle != 0L) {
                    runCatching {
                        NativeBridge.nativeDspProcessMono(dspHandle, floats, 0, floats.size, cinemaMode = false)
                    }
                }
                var sumSq = 0.0
                for (v in floats) sumSq += v * v
                val rms = (sqrt(sumSq / floats.size).toFloat() * 5.2f).coerceIn(0f, 1f)
                smoothRms = smoothRms * 0.65f + rms * 0.35f
                onRmsCallback?.invoke(smoothRms)

                val updates = engine.pushLiveAudio(floats)
                applyUpdates(updates, rules)

                val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000f).coerceAtLeast(0f)
                val committedStr = joinWordsPlain(committedWords)
                val combined = listOf(committedStr, partialText).filter { it.isNotBlank() }.joinToString(" ")
                onPartialCallback?.invoke(combined)

                _state.value = VoiceStageState.Listening(
                    langLabel = langLabel,
                    committedText = committedStr,
                    partialText = partialText,
                    rmsLevel = smoothRms.coerceAtLeast(0.06f),
                    isLocked = locked,
                    elapsedSec = elapsed
                )
            }

            if (cancelRequested) {
                engine.abortLiveSession()
                return
            }

            val preview = listOf(joinWordsPlain(committedWords), partialText).filter { it.isNotBlank() }.joinToString(" ")
            _state.value = VoiceStageState.Processing(preview)
            val tail = engine.finishLiveSession()
            applyUpdates(tail, rules)

            val finalText = TextPostProcessor.applyRulesToText(
                joinWordsPlain(TextPostProcessor.processWords(committedWords, rules)),
                rules
            ).trim()
            val cb = onFinalCallback
            onFinalCallback = null
            cb?.invoke(finalText)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            runCatching { engine.abortLiveSession() }
            throw ce
        } catch (t: Throwable) {
            runCatching { engine.abortLiveSession() }
            _state.value = VoiceStageState.Error(t.message ?: "Ошибка голосового ввода")
        } finally {
            runCatching { suppressor?.release() }
            runCatching {
                recorder?.stop()
                recorder?.release()
            }
            if (dspHandle != 0L) {
                runCatching { NativeBridge.nativeDspFree(dspHandle) }
            }
            arbiter.release(owner)
            activeOwner = VoiceInputArbiter.Owner.NONE
            liveController.scheduleIdleModelUnloadIfEligible()
            if (_state.value !is VoiceStageState.Error) {
                _state.value = VoiceStageState.Idle
            }
        }
    }

    private fun applyUpdates(updates: List<LiveAsrUpdate>, rules: List<com.voxglass.app.data.AutoReplaceRule>) {
        for (u in updates) {
            when (u) {
                is LiveAsrUpdate.LanguageConfirmed -> langLabel = u.lang.uppercase()
                is LiveAsrUpdate.Events -> {
                    for (ev in u.events) {
                        when (ev) {
                            is AsrEvent.Commit -> {
                                committedWords = TextPostProcessor.processWords(committedWords + ev.words, rules)
                            }
                            is AsrEvent.Replace -> {
                                committedWords = TextPostProcessor.processWords(ev.words, rules)
                            }
                            is AsrEvent.Partial -> {
                                partialText = joinWordsPlain(ev.open + ev.tail).trim()
                            }
                            is AsrEvent.Eou -> Unit
                        }
                    }
                }
                is LiveAsrUpdate.UnsupportedLanguage -> {
                    _state.value = VoiceStageState.Error("Поддерживаются только русский и английский")
                    stopRequested = true
                }
                is LiveAsrUpdate.Error -> {
                    _state.value = VoiceStageState.Error(u.message)
                }
                LiveAsrUpdate.NoSpeech, LiveAsrUpdate.SessionRolled -> Unit
            }
        }
    }

    private fun resetIdle() {
        if (activeOwner != VoiceInputArbiter.Owner.NONE) {
            arbiter.release(activeOwner)
            activeOwner = VoiceInputArbiter.Owner.NONE
        }
        _state.value = VoiceStageState.Idle
        onFinalCallback = null
        onPartialCallback = null
        onRmsCallback = null
    }
}
