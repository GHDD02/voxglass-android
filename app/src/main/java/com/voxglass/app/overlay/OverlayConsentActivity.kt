package com.voxglass.app.overlay

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.voxglass.app.VoxGlassApplication

/**
 * Transparent trampoline Activity that requests RECORD_AUDIO and/or one-shot MediaProjection
 * consent right over any video player, hands the result to LiveSessionController, and finishes immediately.
 */
class OverlayConsentActivity : ComponentActivity() {
    private val app: VoxGlassApplication
        get() = application as VoxGlassApplication

    private var requestedMode: String = MODE_SYSTEM
    private var openSubtitles: Boolean = true
    private var launchedConsent = false

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            finishCleanly()
            return@registerForActivityResult
        }
        proceedWithMode()
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            if (openSubtitles) {
                app.liveSessionController.setSubtitlesVisible(true)
            }
            app.liveSessionController.startSystemRecording(this, result.resultCode, result.data!!)
        }
        finishCleanly()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedMode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_SYSTEM
        openSubtitles = intent?.getBooleanExtra(EXTRA_OPEN_SUBTITLES, requestedMode == MODE_SYSTEM) ?: true

        if (savedInstanceState != null || launchedConsent) {
            return
        }
        launchedConsent = true

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            proceedWithMode()
        }
    }

    private fun proceedWithMode() {
        if (requestedMode == MODE_MIC) {
            if (openSubtitles) {
                app.liveSessionController.setSubtitlesVisible(true)
            }
            app.liveSessionController.startMicRecording(this)
            finishCleanly()
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            finishCleanly()
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching {
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }.onFailure {
            finishCleanly()
        }
    }

    private fun finishCleanly() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_MODE = "overlay_consent_mode"
        const val EXTRA_OPEN_SUBTITLES = "overlay_open_subtitles"
        const val MODE_SYSTEM = "system"
        const val MODE_MIC = "mic"

        fun createIntent(context: Context, mode: String, openSubtitles: Boolean = true): Intent =
            Intent(context, OverlayConsentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_MODE, mode)
                putExtra(EXTRA_OPEN_SUBTITLES, openSubtitles)
            }
    }
}
