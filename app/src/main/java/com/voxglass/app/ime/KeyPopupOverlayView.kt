package com.voxglass.app.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/**
 * Draws elevated Arctic Frosted Glass key previews, long-press alt-character strips,
 * and the spacebar-hold voice lock indicator inside the IME view hierarchy (no PopupWindow crashes).
 */
class KeyPopupOverlayView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val cellHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(65, 0, 0, 0)
    }
    private val rect = RectF()

    var isDarkTheme: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var overlayHeightPx: Int = 0
        set(value) {
            val clamped = value.coerceAtLeast(0)
            if (field != clamped) {
                field = clamped
                requestLayout()
            }
        }

    private var previewLabel: String? = null
    private var previewAnchor = RectF()

    private var altChars: List<String> = emptyList()
    private var altAnchor = RectF()
    private var altStripRect = RectF()
    private var altSelectedIndex: Int = 0
    private var altCellWidth: Float = dp(38f)

    private var showLockHint: Boolean = false
    private var lockHovered: Boolean = false
    private var lockCenterX: Float = 0f
    private var lockCenterY: Float = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            overlayHeightPx.coerceAtLeast(0)
        )
    }

    fun showKeyPreview(label: String, keyRect: RectF) {
        altChars = emptyList()
        previewLabel = label
        previewAnchor.set(keyRect)
        invalidate()
    }

    fun showAltPopup(chars: List<String>, keyRect: RectF): RectF {
        previewLabel = null
        altChars = chars
        altAnchor.set(keyRect)
        altSelectedIndex = 0
        altCellWidth = dp(if (chars.any { it.length > 2 }) 62f else 38f)
        val totalW = (chars.size * altCellWidth + dp(8f)).coerceAtMost(width - dp(12f))
        if (chars.isNotEmpty() && totalW > 0f) {
            altCellWidth = (totalW - dp(8f)) / chars.size
        }
        val stripH = dp(44f)
        var left = keyRect.centerX() - totalW / 2f
        left = left.coerceIn(dp(6f), (width - totalW - dp(6f)).coerceAtLeast(dp(6f)))
        val bottom = (keyRect.top - dp(8f)).coerceAtLeast(stripH + dp(4f))
        val top = bottom - stripH
        altStripRect.set(left, top, left + totalW, bottom)
        invalidate()
        return RectF(altStripRect)
    }

    fun updateAltSelection(x: Float): String? {
        if (altChars.isEmpty()) return null
        val relX = (x - (altStripRect.left + dp(4f)))
        val idx = (relX / altCellWidth).toInt().coerceIn(0, altChars.lastIndex)
        if (idx != altSelectedIndex) {
            altSelectedIndex = idx
            invalidate()
        }
        return altChars[idx]
    }

    fun selectedAltChar(): String? = altChars.getOrNull(altSelectedIndex)

    fun showSpaceLockHint(anchor: RectF, hovered: Boolean) {
        showLockHint = true
        lockHovered = hovered
        lockCenterX = anchor.centerX()
        lockCenterY = (anchor.top - dp(36f)).coerceAtLeast(dp(26f))
        invalidate()
    }

    fun clearAll() {
        if (previewLabel == null && altChars.isEmpty() && !showLockHint) return
        previewLabel = null
        altChars = emptyList()
        showLockHint = false
        lockHovered = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val fillColor = if (isDarkTheme) Color.argb(238, 16, 35, 53) else Color.argb(246, 252, 254, 255)
        val strokeColor = if (isDarkTheme) Color.argb(140, 34, 211, 238) else Color.argb(165, 2, 132, 199)
        val textColor = if (isDarkTheme) Color.rgb(238, 246, 252) else Color.rgb(15, 23, 42)
        val activeCell = if (isDarkTheme) Color.argb(200, 34, 211, 238) else Color.argb(220, 2, 132, 199)
        val activeText = if (isDarkTheme) Color.rgb(4, 19, 27) else Color.WHITE

        bgPaint.color = fillColor
        borderPaint.color = strokeColor

        previewLabel?.let { label ->
            val bubbleW = maxOf(previewAnchor.width() * 1.18f, dp(44f))
            val bubbleH = dp(48f)
            val left = (previewAnchor.centerX() - bubbleW / 2f)
                .coerceIn(dp(4f), (width - bubbleW - dp(4f)).coerceAtLeast(dp(4f)))
            val bottom = (previewAnchor.top - dp(4f)).coerceAtLeast(bubbleH + dp(2f))
            val top = bottom - bubbleH

            rect.set(left, top + dp(2f), left + bubbleW, bottom + dp(2f))
            canvas.drawRoundRect(rect, dp(11f), dp(11f), shadowPaint)

            rect.set(left, top, left + bubbleW, bottom)
            canvas.drawRoundRect(rect, dp(11f), dp(11f), bgPaint)
            canvas.drawRoundRect(rect, dp(11f), dp(11f), borderPaint)

            textPaint.color = textColor
            textPaint.textSize = dp(24f)
            val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, rect.centerX(), baseline, textPaint)
        }

        if (altChars.isNotEmpty()) {
            rect.set(altStripRect.left, altStripRect.top + dp(2f), altStripRect.right, altStripRect.bottom + dp(2f))
            canvas.drawRoundRect(rect, dp(12f), dp(12f), shadowPaint)
            canvas.drawRoundRect(altStripRect, dp(12f), dp(12f), bgPaint)
            canvas.drawRoundRect(altStripRect, dp(12f), dp(12f), borderPaint)

            textPaint.textSize = dp(if (altChars.any { it.length > 2 }) 12.5f else 19f)
            altChars.forEachIndexed { idx, ch ->
                val cl = altStripRect.left + dp(4f) + idx * altCellWidth
                val cr = cl + altCellWidth
                val ct = altStripRect.top + dp(4f)
                val cb = altStripRect.bottom - dp(4f)
                rect.set(cl, ct, cr, cb)
                if (idx == altSelectedIndex) {
                    cellHighlightPaint.color = activeCell
                    canvas.drawRoundRect(rect, dp(8f), dp(8f), cellHighlightPaint)
                    textPaint.color = activeText
                } else {
                    textPaint.color = textColor
                }
                val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(ch, rect.centerX(), baseline, textPaint)
            }
        }

        if (showLockHint) {
            val r = dp(if (lockHovered) 22f else 18f)
            bgPaint.color = if (lockHovered) activeCell else fillColor
            borderPaint.color = strokeColor
            canvas.drawCircle(lockCenterX, lockCenterY + dp(2f), r, shadowPaint)
            canvas.drawCircle(lockCenterX, lockCenterY, r, bgPaint)
            canvas.drawCircle(lockCenterX, lockCenterY, r, borderPaint)

            val iconColor = if (lockHovered) activeText else textColor
            val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = iconColor
                style = Paint.Style.STROKE
                strokeWidth = dp(1.8f)
            }
            val bw = dp(11f)
            val bh = dp(8.5f)
            rect.set(lockCenterX - bw / 2f, lockCenterY - dp(1f), lockCenterX + bw / 2f, lockCenterY - dp(1f) + bh)
            canvas.drawRoundRect(rect, dp(2f), dp(2f), lp)
            canvas.drawArc(
                lockCenterX - dp(3.5f),
                lockCenterY - dp(7.5f),
                lockCenterX + dp(3.5f),
                lockCenterY + dp(0.5f),
                180f,
                180f,
                false,
                lp
            )
        }
    }
}
