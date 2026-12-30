package com.voxglass.app.ime

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.voxglass.app.VoxGlassApplication
import com.voxglass.app.engine.VoiceInputArbiter

/**
 * Offline system RecognitionService backed by VoxGlass's shared ImeVoiceController and TinyASR.
 * Supports Russian and English ONLY.
 */
class VoxGlassRecognitionService : RecognitionService() {
    private val app: VoxGlassApplication
        get() = application as VoxGlassApplication

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        val requested = recognizerIntent?.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)?.lowercase().orEmpty()
        val langPref = when {
            requested.startsWith("ru") -> VoiceLangPref.RU
            requested.startsWith("en") -> VoiceLangPref.EN
            requested.isBlank() -> VoiceLangPref.AUTO
            else -> {
                runCatching { listener.error(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) }
                return
            }
        }

        val started = app.imeVoiceController.start(
            owner = VoiceInputArbiter.Owner.RECOGNITION_SERVICE,
            langPref = langPref,
            activeKeyboardLang = KeyboardLanguage.fromCode(app.keyboardSettingsStore.settings.value.lastActiveLanguage),
            isLocked = true,
            onPartial = { text ->
                if (text.isNotBlank()) {
                    val b = Bundle().apply {
                        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
                    }
                    runCatching { listener.partialResults(b) }
                }
            },
            onRms = { rms ->
                runCatching { listener.rmsChanged(rms * 10f) }
            },
            onFinal = { text ->
                val b = Bundle().apply {
                    putStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION,
                        if (text.isNotBlank()) arrayListOf(text) else arrayListOf()
                    )
                }
                runCatching {
                    listener.endOfSpeech()
                    if (text.isNotBlank()) listener.results(b)
                    else listener.error(SpeechRecognizer.ERROR_NO_MATCH)
                }
            }
        )

        if (started) {
            runCatching { listener.readyForSpeech(Bundle()) }
        } else {
            runCatching { listener.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
        }
    }

    override fun onStopListening(listener: Callback) {
        app.imeVoiceController.stopAndCommit()
    }

    override fun onCancel(listener: Callback) {
        app.imeVoiceController.cancel()
    }
}
