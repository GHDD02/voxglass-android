package com.voxglass.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.voxglass.app.MainActivity
import com.voxglass.app.R
import com.voxglass.app.VoxGlassApplication
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.engine.SubtitleCaptionBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Manages the floating Arctic Acoustic Glass bubble, bottom drag-to-close zone, and
 * independent per-line transparent subtitles overlay window over any video/movie app.
 */
class OverlayService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var app: VoxGlassApplication
    private lateinit var windowManager: WindowManager

    private var bubbleView: ComposeView? = null
    private var bubbleLifecycle: OverlayLifecycleOwner? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var subtitlesView: ComposeView? = null
    private var subtitlesLifecycle: OverlayLifecycleOwner? = null
    private var subtitlesParams: WindowManager.LayoutParams? = null

    private var trashView: ComposeView? = null
    private var trashLifecycle: OverlayLifecycleOwner? = null
    private var trashHovering = mutableStateOf(false)

    private val bubbleExpanded = mutableStateOf(false)
    private val bubbleSnappedRight = mutableStateOf(true)
    private val screenWidthDpState = mutableStateOf(360)
    private var screenWidthPx = 1080
    private var screenHeightPx = 1920
    private var lastTouchLocked = false
    private var subtitlesHasVisibleContent = false
    private var isDraggingBubble = false
    private var observersStarted = false

    private val bubbleLayoutListener = View.OnLayoutChangeListener { v, _, _, right, _, oldLeft, _, oldRight, _ ->
        val newW = v.width
        val oldW = oldRight - oldLeft
        if (newW > 0 && newW != oldW && !isDraggingBubble) {
            repositionBubbleAfterResize(newW)
        }
        // Keep reference unused warning clean
        @Suppress("UNUSED_EXPRESSION")
        right
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as VoxGlassApplication
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        updateScreenBounds()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        startOverlayForeground()
        app.liveSessionController.setOverlayRunning(true)
        app.liveSessionController.ensureModelsReady()

        if (intent?.action == ACTION_START_WITH_SUBTITLES) {
            app.liveSessionController.setSubtitlesVisible(true)
        }

        ensureBubbleWindow()
        syncSubtitlesWindow()
        updateSubtitleWrapping()

        if (!observersStarted) {
            observersStarted = true
            serviceScope.launch {
                app.liveSessionController.state.collect { st ->
                    if (st.subtitlesVisible) {
                        ensureSubtitlesWindow()
                        if (st.subtitleLines.isNotEmpty() || (st.isRecording && st.isDetectingLang) || st.rejection != null) {
                            subtitlesView?.visibility = View.VISIBLE
                        }
                    } else {
                        removeSubtitlesWindow()
                    }
                }
            }
            serviceScope.launch {
                app.appSettingsStore.settings.collect { settings ->
                    updateSubtitleWrapping()
                    if (settings.subtitleTouchLocked != lastTouchLocked) {
                        lastTouchLocked = settings.subtitleTouchLocked
                        updateSubtitlesTouchability()
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateScreenBounds()
        clampBubbleToBounds()
        clampSubtitlesToBounds()
        updateSubtitleWrapping()
    }

    private fun startOverlayForeground() {
        val notification = buildNotification()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun updateScreenBounds() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            screenWidthPx = bounds.width().coerceAtLeast(320)
            screenHeightPx = bounds.height().coerceAtLeast(320)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getMetrics(dm)
            screenWidthPx = dm.widthPixels.coerceAtLeast(320)
            screenHeightPx = dm.heightPixels.coerceAtLeast(320)
        }
        screenWidthDpState.value = (screenWidthPx / resources.displayMetrics.density)
            .roundToInt()
            .coerceAtLeast(260)
    }

    private fun updateSubtitleWrapping() {
        val isLandscape = screenWidthPx > screenHeightPx
        val fontSp = app.appSettingsStore.settings.value.subtitleFontSp
        val chars = SubtitleCaptionBuffer.recommendedCharsPerLine(isLandscape, fontSp)
        app.liveSessionController.updateSubtitleMaxChars(chars)
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    private fun ensureBubbleWindow() {
        if (bubbleView != null) return

        val margin = dpToPx(10)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidthPx - dpToPx(64) - margin).coerceAtLeast(margin)
            y = (screenHeightPx * 0.22f).roundToInt()
        }
        bubbleParams = params
        bubbleSnappedRight.value = true

        val owner = OverlayLifecycleOwner()
        val view = ComposeView(this).apply {
            addOnLayoutChangeListener(bubbleLayoutListener)
            setContent {
                val st by app.liveSessionController.state.collectAsState()
                val settings by app.appSettingsStore.settings.collectAsState()
                BubbleOverlayContent(
                    state = st,
                    settings = settings,
                    expanded = bubbleExpanded.value,
                    snappedRight = bubbleSnappedRight.value,
                    onToggleExpanded = {
                        bubbleExpanded.value = !bubbleExpanded.value
                        clampBubbleToBounds()
                    },
                    onDragStart = {
                        isDraggingBubble = true
                        showTrashZone()
                    },
                    onDragDelta = { dx, dy -> moveBubbleBy(dx, dy) },
                    onDragEnd = {
                        isDraggingBubble = false
                        finishBubbleDrag()
                    },
                    onSelectSource = { src -> app.liveSessionController.selectSource(src) },
                    onStartOrStop = { handleOverlayStartOrStop() },
                    onTogglePause = { app.liveSessionController.togglePauseRecording(this@OverlayService) },
                    onToggleSubtitles = {
                        val next = !app.liveSessionController.state.value.subtitlesVisible
                        app.liveSessionController.setSubtitlesVisible(next)
                    },
                    onCycleLang = { app.liveSessionController.cycleLangMode() },
                    onUnlockSubtitles = {
                        app.appSettingsStore.update { it.copy(subtitleTouchLocked = false) }
                    },
                    onOpenApp = { openMainApp() },
                    onCloseOverlay = {
                        if (app.liveSessionController.isLiveRecording) {
                            app.liveSessionController.finishRecording(this@OverlayService)
                        }
                        stopOverlayAndSelf()
                    }
                )
            }
        }
        owner.attachTo(view)
        runCatching {
            windowManager.addView(view, params)
            bubbleView = view
            bubbleLifecycle = owner
        }.onFailure {
            view.removeOnLayoutChangeListener(bubbleLayoutListener)
            owner.destroy()
        }
    }

    private fun repositionBubbleAfterResize(newWidthPx: Int) {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val margin = dpToPx(10)
        val maxX = (screenWidthPx - newWidthPx - margin).coerceAtLeast(margin)
        params.x = if (bubbleSnappedRight.value) maxX else margin
        params.y = params.y.coerceIn(dpToPx(24), (screenHeightPx - dpToPx(96)).coerceAtLeast(dpToPx(24)))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun handleOverlayStartOrStop() {
        val st = app.liveSessionController.state.value
        if (st.isRecording) {
            app.liveSessionController.finishRecording(this)
            bubbleExpanded.value = false
            return
        }
        bubbleExpanded.value = false
        val mode = if (st.selectedSource == TranscriptSource.SYSTEM) {
            OverlayConsentActivity.MODE_SYSTEM
        } else {
            OverlayConsentActivity.MODE_MIC
        }
        startActivity(OverlayConsentActivity.createIntent(this, mode, openSubtitles = true))
    }

    private fun openMainApp() {
        bubbleExpanded.value = false
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun moveBubbleBy(dx: Float, dy: Float) {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val w = view.width.takeIf { it > 0 } ?: dpToPx(56)
        params.x = (params.x + dx.roundToInt()).coerceIn(0, (screenWidthPx - w).coerceAtLeast(0))
        params.y = (params.y + dy.roundToInt()).coerceIn(dpToPx(24), (screenHeightPx - dpToPx(64)).coerceAtLeast(dpToPx(24)))
        runCatching { windowManager.updateViewLayout(view, params) }

        val bubbleCenterX = params.x + w / 2
        val bubbleCenterY = params.y + dpToPx(28)
        val trashCenterX = screenWidthPx / 2
        val trashCenterY = screenHeightPx - dpToPx(72)
        trashHovering.value = hypot(
            (bubbleCenterX - trashCenterX).toDouble(),
            (bubbleCenterY - trashCenterY).toDouble()
        ) < dpToPx(76)
    }

    private fun finishBubbleDrag() {
        val shouldClose = trashHovering.value
        hideTrashZone()
        if (shouldClose) {
            if (app.liveSessionController.isLiveRecording) {
                app.liveSessionController.finishRecording(this)
            }
            stopOverlayAndSelf()
            return
        }
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val margin = dpToPx(10)
        val bubbleW = view.width.takeIf { it > 0 } ?: dpToPx(60)
        val snapRight = (params.x + bubbleW / 2) >= (screenWidthPx / 2)
        bubbleSnappedRight.value = snapRight
        params.x = if (snapRight) {
            (screenWidthPx - bubbleW - margin).coerceAtLeast(margin)
        } else {
            margin
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun clampBubbleToBounds() {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val margin = dpToPx(10)
        val w = view.width.takeIf { it > 0 } ?: dpToPx(64)
        val maxX = (screenWidthPx - w - margin).coerceAtLeast(margin)
        params.x = if (bubbleSnappedRight.value) maxX else margin
        params.y = params.y.coerceIn(dpToPx(24), (screenHeightPx - dpToPx(96)).coerceAtLeast(dpToPx(24)))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun maxTouchThroughAlpha(): Float {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(android.hardware.input.InputManager::class.java)
            (im?.maximumObscuringOpacityForTouch ?: 0.80f).coerceIn(0.50f, 0.80f)
        } else {
            0.80f
        }
    }

    private fun ensureSubtitlesWindow() {
        if (subtitlesView != null) return
        val locked = app.appSettingsStore.settings.value.subtitleTouchLocked
        lastTouchLocked = locked
        subtitlesHasVisibleContent = false

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

        // WRAP_CONTENT ensures transparent left/right edges never steal taps from video players underneath!
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dpToPx(if (screenWidthPx > screenHeightPx) 28 else 86)
            alpha = maxTouchThroughAlpha()
        }
        subtitlesParams = params

        val owner = OverlayLifecycleOwner()
        val view = ComposeView(this).apply {
            visibility = View.INVISIBLE
            setContent {
                val st by app.liveSessionController.state.collectAsState()
                val settings by app.appSettingsStore.settings.collectAsState()
                SubtitlesOverlayContent(
                    state = st,
                    settings = settings,
                    screenWidthDp = screenWidthDpState.value,
                    onHasVisibleContentChanged = { visible ->
                        if (subtitlesHasVisibleContent != visible) {
                            subtitlesHasVisibleContent = visible
                            updateSubtitlesTouchability()
                        }
                    },
                    onRenderedVisibleChanged = { rendered ->
                        subtitlesView?.visibility = if (rendered) View.VISIBLE else View.INVISIBLE
                    },
                    onVerticalDrag = { dy -> moveSubtitlesBy(dy) },
                    onCycleLang = { app.liveSessionController.cycleLangMode() },
                    onCycleFontSize = {
                        app.appSettingsStore.update { cur ->
                            val next = when (cur.subtitleFontSp) {
                                15 -> 18
                                18 -> 21
                                21 -> 24
                                else -> 15
                            }
                            cur.copy(subtitleFontSp = next)
                        }
                    },
                    onCycleOpacity = {
                        app.appSettingsStore.update { cur ->
                            val next = when {
                                cur.subtitleBgAlpha >= 0.85f -> 0.48f
                                cur.subtitleBgAlpha >= 0.65f -> 0.90f
                                cur.subtitleBgAlpha >= 0.25f -> 0.0f
                                else -> 0.74f
                            }
                            cur.copy(subtitleBgAlpha = next)
                        }
                    },
                    onCycleLines = {
                        app.appSettingsStore.update { cur ->
                            val next = when (cur.subtitleMaxLines) {
                                1 -> 2
                                2 -> 3
                                else -> 1
                            }
                            cur.copy(subtitleMaxLines = next)
                        }
                    },
                    onLockTouchThrough = {
                        app.appSettingsStore.update { cur -> cur.copy(subtitleTouchLocked = true) }
                    },
                    onHideSubtitles = {
                        app.liveSessionController.setSubtitlesVisible(false)
                    }
                )
            }
        }
        owner.attachTo(view)
        runCatching {
            windowManager.addView(view, params)
            subtitlesView = view
            subtitlesLifecycle = owner
        }.onFailure {
            owner.destroy()
        }
    }

    private fun syncSubtitlesWindow() {
        if (app.liveSessionController.state.value.subtitlesVisible) {
            ensureSubtitlesWindow()
        } else {
            removeSubtitlesWindow()
        }
    }

    private fun moveSubtitlesBy(dy: Float) {
        val view = subtitlesView ?: return
        val params = subtitlesParams ?: return
        val maxY = (screenHeightPx - dpToPx(140)).coerceAtLeast(dpToPx(48))
        params.y = (params.y - dy.roundToInt()).coerceIn(dpToPx(16), maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun clampSubtitlesToBounds() {
        val view = subtitlesView ?: return
        val params = subtitlesParams ?: return
        val maxY = (screenHeightPx - dpToPx(140)).coerceAtLeast(dpToPx(48))
        params.y = params.y.coerceIn(dpToPx(16), maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun updateSubtitlesTouchability() {
        val view = subtitlesView ?: return
        val params = subtitlesParams ?: return
        val passThrough = lastTouchLocked || !subtitlesHasVisibleContent
        val nextFlags = if (passThrough) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        val nextAlpha = if (passThrough) maxTouchThroughAlpha() else 1.0f
        if (nextFlags != params.flags || kotlin.math.abs(nextAlpha - params.alpha) > 0.001f) {
            params.flags = nextFlags
            params.alpha = nextAlpha
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun removeSubtitlesWindow() {
        subtitlesView?.let { runCatching { windowManager.removeView(it) } }
        subtitlesView = null
        subtitlesLifecycle?.destroy()
        subtitlesLifecycle = null
        subtitlesParams = null
        subtitlesHasVisibleContent = false
    }

    private fun showTrashZone() {
        if (trashView != null) return
        trashHovering.value = false
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dpToPx(44)
        }
        val owner = OverlayLifecycleOwner()
        val view = ComposeView(this).apply {
            setContent {
                TrashZoneOverlayContent(isHovering = trashHovering.value)
            }
        }
        owner.attachTo(view)
        runCatching {
            windowManager.addView(view, params)
            trashView = view
            trashLifecycle = owner
        }.onFailure {
            owner.destroy()
        }
    }

    private fun hideTrashZone() {
        trashHovering.value = false
        trashView?.let { runCatching { windowManager.removeView(it) } }
        trashView = null
        trashLifecycle?.destroy()
        trashLifecycle = null
    }

    private fun removeAllWindows() {
        hideTrashZone()
        removeSubtitlesWindow()
        bubbleView?.let {
            it.removeOnLayoutChangeListener(bubbleLayoutListener)
            runCatching { windowManager.removeView(it) }
        }
        bubbleView = null
        bubbleLifecycle?.destroy()
        bubbleLifecycle = null
        bubbleParams = null
    }

    private fun stopOverlayAndSelf() {
        app.liveSessionController.setOverlayRunning(false)
        removeAllWindows()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        app.liveSessionController.setOverlayRunning(false)
        removeAllWindows()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_overlay),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_overlay_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("VoxGlass · Плавающий режим")
            .setContentText("Плавающая кнопка и прозрачные субтитры активны")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_hide_overlay), stopIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "voxglass_overlay"
        private const val NOTIFICATION_ID = 4202

        const val ACTION_START = "com.voxglass.app.overlay.START"
        const val ACTION_START_WITH_SUBTITLES = "com.voxglass.app.overlay.START_WITH_SUBTITLES"
        const val ACTION_STOP = "com.voxglass.app.overlay.STOP"

        fun start(context: Context, openSubtitles: Boolean = true) {
            val intent = Intent(context, OverlayService::class.java).apply {
                action = if (openSubtitles) ACTION_START_WITH_SUBTITLES else ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, OverlayService::class.java).apply { action = ACTION_STOP })
            }.onFailure {
                runCatching { context.stopService(Intent(context, OverlayService::class.java)) }
            }
        }
    }
}
