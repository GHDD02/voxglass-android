package com.voxglass.app.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Hardware-accelerated Arctic Frosted Glass keyboard canvas (Style 1).
 * Exact photo-matched dp geometry: 36dp number row, 45dp main rows, 11dp gaps, 4dp side margins, 9dp radius.
 */
class KeyboardCanvasView(context: Context) : View(context) {
    interface Listener {
        fun onKeyOutput(text: String)
        fun onShiftTap()
        fun onShiftDoubleTap()
        fun onBackspaceTap()
        fun onBackspaceDeleteWord()
        fun onEnterTap()
        fun onPageSwitch(page: KeyboardPage)
        fun onLangSwitch()
        fun onCursorStep(deltaSteps: Int)
        fun onSpaceHoldVoiceStart()
        fun onSpaceHoldVoiceLockHover(hovered: Boolean)
        fun onSpaceHoldVoiceRelease(locked: Boolean)
    }

    var listener: Listener? = null
    var popupOverlay: KeyPopupOverlayView? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val mainHandler = Handler(Looper.getMainLooper())
    private val vibrator = context.getSystemService(Vibrator::class.java)

    private var rows: List<List<KeyDef>> = emptyList()
    private var renderedKeys: List<RenderedKey> = emptyList()
    private var geometry = KeyboardGeometry.compute(
        showNumberRow = true,
        heightPreset = KeyboardHeightPreset.STANDARD,
        isLandscape = false
    )

    var isDarkTheme: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var shiftState: ShiftState = ShiftState.OFF
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var enterAction: EnterAction = EnterAction.RETURN
    var showKeyPopup: Boolean = true
    var hapticEnabled: Boolean = true
    var hapticStrength: Float = 0.7f
    var soundEnabled: Boolean = false
    var holdSpaceVoiceEnabled: Boolean = true
    var spacebarSwipeAction: SpacebarSwipeAction = SpacebarSwipeAction.CURSOR

    private data class RenderedKey(
        val def: KeyDef,
        val rect: RectF,
        val rowIndex: Int
    )

    private class PointerState(
        val pointerId: Int,
        var key: RenderedKey,
        val downX: Float,
        val downY: Float,
        var lastX: Float,
        var lastY: Float,
        var longPressHandled: Boolean = false,
        var spaceTrackpadActive: Boolean = false,
        var spaceVoiceActive: Boolean = false,
        var spaceLockHovered: Boolean = false,
        var spaceLangSwitched: Boolean = false,
        var spaceAccumX: Float = 0f,
        var backspaceSwipedWord: Boolean = false,
        var backspaceRepeatActive: Boolean = false
    )

    private val pointers = HashMap<Int, PointerState>()
    private val longPressRunnables = HashMap<Int, Runnable>()
    private var lastShiftTapMs: Long = 0L

    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val keyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
    }
    private val keySpecularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.0f)
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tmpRect = RectF()
    private val tmpPath = Path()

    fun updateState(
        newRows: List<List<KeyDef>>,
        newGeometry: KeyboardGeometry,
        newShiftState: ShiftState,
        newEnterAction: EnterAction,
        newDarkTheme: Boolean
    ) {
        val geomChanged = newGeometry != geometry
        rows = newRows
        geometry = newGeometry
        shiftState = newShiftState
        enterAction = newEnterAction
        isDarkTheme = newDarkTheme
        if (geomChanged) requestLayout()
        recomputeKeyBounds(width, height)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = dp(geometry.keysAreaHeightDp).roundToInt()
        setMeasuredDimension(w, desiredH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeKeyBounds(w, h)
    }

    private fun recomputeKeyBounds(w: Int, h: Int) {
        if (w <= 0 || rows.isEmpty()) {
            renderedKeys = emptyList()
            return
        }
        val sidePad = dp(geometry.sideMarginDp)
        val gapX = dp(geometry.keyGapDp)
        val gapY = dp(geometry.rowGapDp)
        val availW = (w - sidePad * 2f).coerceAtLeast(1f)
        var y = dp(geometry.topPadDp)

        val out = ArrayList<RenderedKey>(48)
        rows.forEachIndexed { rowIdx, row ->
            val isNumberRow = geometry.showNumberRow && rowIdx == 0
            val rowH = dp(if (isNumberRow) geometry.numberRowHeightDp else geometry.mainRowHeightDp)
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1f)
            val nonSpacerCount = row.size
            val totalGapW = gapX * (nonSpacerCount - 1).coerceAtLeast(0)
            val usableW = (availW - totalGapW).coerceAtLeast(1f)

            var x = sidePad
            for (def in row) {
                val kw = usableW * (def.weight / totalWeight)
                if (def.type != KeyType.SPACER) {
                    out.add(RenderedKey(def, RectF(x, y, x + kw, y + rowH), rowIdx))
                }
                x += kw + gapX
            }
            y += rowH + gapY
        }
        renderedKeys = out
    }

    private fun hitTestKey(x: Float, y: Float): RenderedKey? {
        renderedKeys.firstOrNull { it.rect.contains(x, y) }?.let { return it }
        // Generous gap-tolerant fallback: nearest key center within reasonable radius
        var best: RenderedKey? = null
        var bestDist = Float.MAX_VALUE
        for (rk in renderedKeys) {
            val clampedX = x.coerceIn(rk.rect.left, rk.rect.right)
            val clampedY = y.coerceIn(rk.rect.top, rk.rect.bottom)
            val d = hypot((x - clampedX).toDouble(), (y - clampedY).toDouble()).toFloat()
            if (d < bestDist && d <= dp(24f)) {
                bestDist = d
                best = rk
            }
        }
        return best
    }

    private fun performKeyFeedback() {
        if (hapticEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && vibrator?.hasVibrator() == true) {
                val amp = (hapticStrength * 180f).roundToInt().coerceIn(25, 255)
                runCatching { vibrator.vibrate(VibrationEffect.createOneShot(10L, amp)) }
            } else {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
        if (soundEnabled) {
            playSoundEffect(SoundEffectConstants.CLICK)
        }
    }

    private val selfLoc = IntArray(2)
    private val popupLoc = IntArray(2)
    private val mappedRect = RectF()

    private fun mapRectToPopup(src: RectF): RectF {
        val overlay = popupOverlay ?: return src
        getLocationInWindow(selfLoc)
        overlay.getLocationInWindow(popupLoc)
        val dx = (selfLoc[0] - popupLoc[0]).toFloat()
        val dy = (selfLoc[1] - popupLoc[1]).toFloat()
        mappedRect.set(src.left + dx, src.top + dy, src.right + dx, src.bottom + dy)
        return mappedRect
    }

    private fun mapXToPopup(x: Float): Float {
        val overlay = popupOverlay ?: return x
        getLocationInWindow(selfLoc)
        overlay.getLocationInWindow(popupLoc)
        return x + (selfLoc[0] - popupLoc[0]).toFloat()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val actionIdx = event.actionIndex

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val pId = event.getPointerId(actionIdx)
                val x = event.getX(actionIdx)
                val y = event.getY(actionIdx)
                val key = hitTestKey(x, y) ?: return true

                // Rollover: if another quick character pointer is down, keep both active smoothly
                val state = PointerState(pId, key, x, y, x, y)
                pointers[pId] = state
                performKeyFeedback()
                invalidate()

                when (key.def.type) {
                    KeyType.CHAR, KeyType.COMMA, KeyType.PERIOD -> {
                        if (showKeyPopup) {
                            popupOverlay?.showKeyPreview(key.def.label, mapRectToPopup(key.rect))
                        }
                        if (key.def.altChars.isNotEmpty()) {
                            scheduleLongPress(pId, LONG_PRESS_ALT_MS) {
                                val st = pointers[pId] ?: return@scheduleLongPress
                                st.longPressHandled = true
                                popupOverlay?.showAltPopup(st.key.def.altChars, mapRectToPopup(st.key.rect))
                                performKeyFeedback()
                            }
                        }
                    }

                    KeyType.SPACE -> {
                        if (holdSpaceVoiceEnabled) {
                            scheduleLongPress(pId, LONG_PRESS_SPACE_VOICE_MS) {
                                val st = pointers[pId] ?: return@scheduleLongPress
                                if (st.spaceTrackpadActive || st.spaceLangSwitched) return@scheduleLongPress
                                st.spaceVoiceActive = true
                                st.longPressHandled = true
                                popupOverlay?.showSpaceLockHint(mapRectToPopup(st.key.rect), false)
                                performKeyFeedback()
                                listener?.onSpaceHoldVoiceStart()
                            }
                        }
                    }

                    KeyType.BACKSPACE -> {
                        listener?.onBackspaceTap()
                        scheduleBackspaceRepeat(pId, BACKSPACE_INITIAL_DELAY_MS)
                    }

                    else -> Unit
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pId = event.getPointerId(i)
                    val st = pointers[pId] ?: continue
                    val x = event.getX(i)
                    val y = event.getY(i)
                    val dx = x - st.lastX
                    st.lastX = x
                    st.lastY = y

                    when (st.key.def.type) {
                        KeyType.SPACE -> {
                            if (st.spaceVoiceActive) {
                                val slideUp = st.downY - y
                                val hoverLock = slideUp >= dp(42f)
                                if (hoverLock != st.spaceLockHovered) {
                                    st.spaceLockHovered = hoverLock
                                    popupOverlay?.showSpaceLockHint(mapRectToPopup(st.key.rect), hoverLock)
                                    listener?.onSpaceHoldVoiceLockHover(hoverLock)
                                    if (hoverLock) performKeyFeedback()
                                }
                            } else {
                                val totalDx = x - st.downX
                                if (abs(totalDx) >= dp(12f)) {
                                    cancelLongPress(pId)
                                    if (spacebarSwipeAction == SpacebarSwipeAction.CURSOR) {
                                        st.spaceTrackpadActive = true
                                        st.spaceAccumX += dx
                                        val stepPx = dp(14f)
                                        val steps = (st.spaceAccumX / stepPx).toInt()
                                        if (steps != 0) {
                                            st.spaceAccumX -= steps * stepPx
                                            listener?.onCursorStep(steps)
                                        }
                                    } else if (!st.spaceLangSwitched && abs(totalDx) >= dp(28f)) {
                                        st.spaceLangSwitched = true
                                        performKeyFeedback()
                                        listener?.onLangSwitch()
                                    }
                                }
                            }
                        }

                        KeyType.BACKSPACE -> {
                            if (!st.backspaceSwipedWord && st.downX - x >= dp(32f)) {
                                cancelLongPress(pId)
                                st.backspaceSwipedWord = true
                                performKeyFeedback()
                                listener?.onBackspaceDeleteWord()
                            }
                        }

                        KeyType.CHAR, KeyType.COMMA, KeyType.PERIOD -> {
                            if (st.longPressHandled && st.key.def.altChars.isNotEmpty()) {
                                popupOverlay?.updateAltSelection(mapXToPopup(x))
                            }
                        }

                        else -> Unit
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pId = event.getPointerId(actionIdx)
                cancelLongPress(pId)
                val st = pointers.remove(pId) ?: return true
                invalidate()

                when (st.key.def.type) {
                    KeyType.CHAR, KeyType.COMMA, KeyType.PERIOD -> {
                        if (st.longPressHandled && st.key.def.altChars.isNotEmpty()) {
                            val alt = popupOverlay?.selectedAltChar()
                            popupOverlay?.clearAll()
                            if (alt != null) listener?.onKeyOutput(alt)
                        } else {
                            popupOverlay?.clearAll()
                            listener?.onKeyOutput(st.key.def.output)
                        }
                    }

                    KeyType.SPACE -> {
                        popupOverlay?.clearAll()
                        when {
                            st.spaceVoiceActive -> listener?.onSpaceHoldVoiceRelease(st.spaceLockHovered)
                            st.spaceTrackpadActive || st.spaceLangSwitched -> Unit
                            else -> listener?.onKeyOutput(" ")
                        }
                    }

                    KeyType.SHIFT -> {
                        val now = System.currentTimeMillis()
                        if (now - lastShiftTapMs <= 340L) {
                            lastShiftTapMs = 0L
                            listener?.onShiftDoubleTap()
                        } else {
                            lastShiftTapMs = now
                            listener?.onShiftTap()
                        }
                    }

                    KeyType.ENTER -> listener?.onEnterTap()
                    KeyType.SYMBOLS_1 -> listener?.onPageSwitch(KeyboardPage.SYMBOLS_1)
                    KeyType.SYMBOLS_2 -> listener?.onPageSwitch(KeyboardPage.SYMBOLS_2)
                    KeyType.LETTERS -> listener?.onPageSwitch(KeyboardPage.LETTERS)
                    KeyType.LANG_SWITCH -> listener?.onLangSwitch()
                    KeyType.BACKSPACE, KeyType.SPACER -> Unit
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pointers.keys.toList().forEach { cancelLongPress(it) }
                val hadVoice = pointers.values.any { it.spaceVoiceActive }
                pointers.clear()
                popupOverlay?.clearAll()
                invalidate()
                if (hadVoice) listener?.onSpaceHoldVoiceRelease(locked = false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun scheduleLongPress(pointerId: Int, delayMs: Long, block: () -> Unit) {
        cancelLongPress(pointerId)
        val r = Runnable { block() }
        longPressRunnables[pointerId] = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun scheduleBackspaceRepeat(pointerId: Int, delayMs: Long) {
        cancelLongPress(pointerId)
        val r = object : Runnable {
            var count = 0
            override fun run() {
                val st = pointers[pointerId] ?: return
                if (st.backspaceSwipedWord) return
                st.backspaceRepeatActive = true
                listener?.onBackspaceTap()
                count++
                val nextDelay = when {
                    count > 12 -> 35L
                    count > 5 -> 52L
                    else -> 78L
                }
                mainHandler.postDelayed(this, nextDelay)
            }
        }
        longPressRunnables[pointerId] = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelLongPress(pointerId: Int) {
        longPressRunnables.remove(pointerId)?.let { mainHandler.removeCallbacks(it) }
    }

    override fun onDetachedFromWindow() {
        longPressRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        longPressRunnables.clear()
        pointers.clear()
        popupOverlay?.clearAll()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = dp(geometry.keyCornerRadiusDp)
        val pressedIds = pointers.values.map { it.key.def.id }.toHashSet()

        val keyBg = if (isDarkTheme) Color.argb(38, 255, 255, 255) else Color.argb(226, 255, 255, 255)
        val keyBgPressed = if (isDarkTheme) Color.argb(82, 34, 211, 238) else Color.argb(255, 224, 242, 254)
        val fnBg = if (isDarkTheme) Color.argb(28, 134, 178, 212) else Color.argb(185, 207, 226, 240)
        val fnBgPressed = if (isDarkTheme) Color.argb(72, 34, 211, 238) else Color.argb(230, 186, 230, 253)
        val shiftActiveBg = if (isDarkTheme) Color.argb(66, 34, 211, 238) else Color.argb(70, 2, 132, 199)
        val borderColor = if (isDarkTheme) Color.argb(46, 255, 255, 255) else Color.argb(210, 255, 255, 255)
        val specularColor = if (isDarkTheme) Color.argb(88, 255, 255, 255) else Color.argb(245, 255, 255, 255)
        val shadowColor = if (isDarkTheme) Color.argb(75, 0, 0, 0) else Color.argb(34, 15, 23, 42)
        val inkColor = if (isDarkTheme) Color.rgb(238, 246, 252) else Color.rgb(15, 23, 42)
        val fnInkColor = if (isDarkTheme) Color.rgb(190, 215, 232) else Color.rgb(30, 48, 70)
        val hintColor = if (isDarkTheme) Color.argb(150, 180, 206, 225) else Color.argb(155, 51, 72, 96)
        val accentStart = if (isDarkTheme) Color.rgb(34, 211, 238) else Color.rgb(2, 132, 199)
        val accentEnd = if (isDarkTheme) Color.rgb(13, 148, 136) else Color.rgb(15, 118, 110)
        val accentInk = if (isDarkTheme) Color.rgb(4, 19, 27) else Color.WHITE

        keyShadowPaint.color = shadowColor
        keyBorderPaint.color = borderColor
        keySpecularPaint.color = specularColor
        hintPaint.color = hintColor
        hintPaint.textSize = dp(9.5f)

        for (rk in renderedKeys) {
            val def = rk.def
            val r = rk.rect
            val isPressed = def.id in pressedIds

            // Soft bottom drop shadow
            tmpRect.set(r.left, r.top + dp(1.2f), r.right, r.bottom + dp(1.5f))
            canvas.drawRoundRect(tmpRect, radius, radius, keyShadowPaint)

            if (def.isAccent) {
                accentPaint.shader = LinearGradient(
                    r.left, r.top, r.right, r.bottom,
                    accentStart, accentEnd, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(r, radius, radius, accentPaint)
                accentPaint.shader = null
                keyBorderPaint.color = Color.argb(if (isPressed) 200 else 110, 255, 255, 255)
                canvas.drawRoundRect(r, radius, radius, keyBorderPaint)
                keyBorderPaint.color = borderColor
            } else {
                keyFillPaint.color = when {
                    def.type == KeyType.SHIFT && shiftState != ShiftState.OFF -> shiftActiveBg
                    def.isFunctional -> if (isPressed) fnBgPressed else fnBg
                    else -> if (isPressed) keyBgPressed else keyBg
                }
                canvas.drawRoundRect(r, radius, radius, keyFillPaint)
                canvas.drawRoundRect(r, radius, radius, keyBorderPaint)

                // Top specular glass gleam
                canvas.drawLine(r.left + radius * 0.7f, r.top + dp(0.8f), r.right - radius * 0.7f, r.top + dp(0.8f), keySpecularPaint)
            }

            // Icon or label
            when (def.type) {
                KeyType.SHIFT -> drawShiftIcon(canvas, r, if (shiftState != ShiftState.OFF) accentStart else fnInkColor, shiftState)
                KeyType.BACKSPACE -> drawBackspaceIcon(canvas, r, fnInkColor)
                KeyType.LANG_SWITCH -> drawGlobeIcon(canvas, r, fnInkColor)
                KeyType.ENTER -> drawEnterIcon(canvas, r, accentInk, enterAction)
                KeyType.SPACE -> {
                    textPaint.color = if (isDarkTheme) Color.argb(195, 214, 232, 246) else Color.argb(185, 30, 48, 70)
                    textPaint.textSize = dp(13.5f)
                    val base = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                    canvas.drawText(def.label, r.centerX(), base, textPaint)
                }

                else -> {
                    val isNumberRow = geometry.showNumberRow && rk.rowIndex == 0
                    textPaint.color = if (def.isFunctional) fnInkColor else inkColor
                    textPaint.textSize = dp(
                        when {
                            isNumberRow -> 17.5f
                            def.label.length >= 3 -> 13.5f
                            else -> 21.5f
                        }
                    )
                    val base = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                    canvas.drawText(def.label, r.centerX(), base, textPaint)

                    def.hint?.let { h ->
                        canvas.drawText(h, r.right - dp(4.5f), r.top + dp(11.5f), hintPaint)
                    }
                }
            }
        }
    }

    private fun drawShiftIcon(canvas: Canvas, r: RectF, color: Int, state: ShiftState) {
        val cx = r.centerX()
        val cy = r.centerY() - if (state == ShiftState.CAPS_LOCK) dp(1.5f) else 0f
        val s = dp(8.5f)
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - s)
        tmpPath.lineTo(cx + s, cy + dp(0.5f))
        tmpPath.lineTo(cx + s * 0.42f, cy + dp(0.5f))
        tmpPath.lineTo(cx + s * 0.42f, cy + s * 0.78f)
        tmpPath.lineTo(cx - s * 0.42f, cy + s * 0.78f)
        tmpPath.lineTo(cx - s * 0.42f, cy + dp(0.5f))
        tmpPath.lineTo(cx - s, cy + dp(0.5f))
        tmpPath.close()

        if (state == ShiftState.OFF) {
            iconPaint.color = color
            iconPaint.strokeWidth = dp(1.75f)
            canvas.drawPath(tmpPath, iconPaint)
        } else {
            iconFillPaint.color = color
            canvas.drawPath(tmpPath, iconFillPaint)
            if (state == ShiftState.CAPS_LOCK) {
                canvas.drawLine(cx - s * 0.55f, cy + s * 1.15f, cx + s * 0.55f, cy + s * 1.15f, iconPaint.apply {
                    this.color = color
                    strokeWidth = dp(2.0f)
                })
            }
        }
    }

    private fun drawBackspaceIcon(canvas: Canvas, r: RectF, color: Int) {
        val cx = r.centerX()
        val cy = r.centerY()
        val w = dp(18f)
        val h = dp(12.5f)
        tmpPath.reset()
        tmpPath.moveTo(cx - w * 0.55f, cy)
        tmpPath.lineTo(cx - w * 0.15f, cy - h * 0.5f)
        tmpPath.lineTo(cx + w * 0.5f, cy - h * 0.5f)
        tmpPath.lineTo(cx + w * 0.5f, cy + h * 0.5f)
        tmpPath.lineTo(cx - w * 0.15f, cy + h * 0.5f)
        tmpPath.close()

        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.7f)
        canvas.drawPath(tmpPath, iconPaint)

        val xOff = cx + w * 0.16f
        val xs = dp(2.8f)
        canvas.drawLine(xOff - xs, cy - xs, xOff + xs, cy + xs, iconPaint)
        canvas.drawLine(xOff + xs, cy - xs, xOff - xs, cy + xs, iconPaint)
    }

    private fun drawGlobeIcon(canvas: Canvas, r: RectF, color: Int) {
        val cx = r.centerX()
        val cy = r.centerY()
        val rad = dp(8.8f)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.5f)
        canvas.drawCircle(cx, cy, rad, iconPaint)
        canvas.drawOval(cx - rad * 0.45f, cy - rad, cx + rad * 0.45f, cy + rad, iconPaint)
        canvas.drawLine(cx - rad, cy, cx + rad, cy, iconPaint)
    }

    private fun drawEnterIcon(canvas: Canvas, r: RectF, color: Int, action: EnterAction) {
        val cx = r.centerX()
        val cy = r.centerY()
        iconPaint.color = color
        iconPaint.strokeWidth = dp(2.1f)
        when (action) {
            EnterAction.SEARCH -> {
                val cr = dp(5.5f)
                canvas.drawCircle(cx - dp(1.5f), cy - dp(1.5f), cr, iconPaint)
                canvas.drawLine(cx + dp(2.5f), cy + dp(2.5f), cx + dp(7.5f), cy + dp(7.5f), iconPaint)
            }
            EnterAction.DONE -> {
                tmpPath.reset()
                tmpPath.moveTo(cx - dp(7f), cy)
                tmpPath.lineTo(cx - dp(2f), cy + dp(5f))
                tmpPath.lineTo(cx + dp(7.5f), cy - dp(5f))
                canvas.drawPath(tmpPath, iconPaint)
            }
            EnterAction.NEXT, EnterAction.GO -> {
                canvas.drawLine(cx - dp(7f), cy, cx + dp(6.5f), cy, iconPaint)
                canvas.drawLine(cx + dp(1.5f), cy - dp(5f), cx + dp(6.5f), cy, iconPaint)
                canvas.drawLine(cx + dp(1.5f), cy + dp(5f), cx + dp(6.5f), cy, iconPaint)
            }
            EnterAction.PREVIOUS -> {
                canvas.drawLine(cx + dp(7f), cy, cx - dp(6.5f), cy, iconPaint)
                canvas.drawLine(cx - dp(1.5f), cy - dp(5f), cx - dp(6.5f), cy, iconPaint)
                canvas.drawLine(cx - dp(1.5f), cy + dp(5f), cx - dp(6.5f), cy, iconPaint)
            }
            EnterAction.SEND -> {
                tmpPath.reset()
                tmpPath.moveTo(cx - dp(7f), cy - dp(6f))
                tmpPath.lineTo(cx + dp(8f), cy)
                tmpPath.lineTo(cx - dp(7f), cy + dp(6f))
                tmpPath.lineTo(cx - dp(4f), cy)
                tmpPath.close()
                iconFillPaint.color = color
                canvas.drawPath(tmpPath, iconFillPaint)
            }
            EnterAction.RETURN -> {
                tmpPath.reset()
                tmpPath.moveTo(cx + dp(7f), cy - dp(5f))
                tmpPath.lineTo(cx + dp(7f), cy + dp(1.5f))
                tmpPath.lineTo(cx - dp(6.5f), cy + dp(1.5f))
                canvas.drawPath(tmpPath, iconPaint)
                canvas.drawLine(cx - dp(2f), cy - dp(2.5f), cx - dp(6.5f), cy + dp(1.5f), iconPaint)
                canvas.drawLine(cx - dp(2f), cy + dp(5.5f), cx - dp(6.5f), cy + dp(1.5f), iconPaint)
            }
        }
    }

    companion object {
        private const val LONG_PRESS_ALT_MS = 320L
        private const val LONG_PRESS_SPACE_VOICE_MS = 380L
        private const val BACKSPACE_INITIAL_DELAY_MS = 420L
    }
}
