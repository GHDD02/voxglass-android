package com.voxglass.app.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.AppSettings
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.formatDuration
import com.voxglass.app.engine.LiveSessionState
import kotlinx.coroutines.delay

private val OverlayGlassDark = Color(0xD9071420)
private val OverlayGlassBorder = Color(0x45FFFFFF)
private val OverlayAccent = Color(0xFF22D3EE)
private val OverlayAccentText = Color(0xFF8EF0FF)
private val OverlayAccentSoft = Color(0x3322D3EE)
private val OverlayCoral = Color(0xFFF43F5E)
private val OverlayCoralSoft = Color(0x40F43F5E)
private val OverlayAmber = Color(0xFFFCD34D)
private val OverlayIceWhite = Color(0xFFF4FAFF)
private val OverlayTailIce = Color(0xCC9CEEFF)
private val OverlayMuted = Color(0xFFB4C9D9)

private fun langShortLabel(mode: LanguageMode, detected: String): String = when (mode) {
    LanguageMode.RU -> "RU"
    LanguageMode.EN -> "EN"
    LanguageMode.AUTO -> if (detected.isNotEmpty()) "A:${detected.uppercase()}" else "RU/EN"
}

@Composable
fun BubbleOverlayContent(
    state: LiveSessionState,
    settings: AppSettings,
    expanded: Boolean,
    snappedRight: Boolean = true,
    onToggleExpanded: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit,
    onSelectSource: (TranscriptSource) -> Unit,
    onStartOrStop: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onCycleLang: () -> Unit,
    onUnlockSubtitles: () -> Unit,
    onOpenApp: () -> Unit,
    onCloseOverlay: () -> Unit
) {
    val isLive = state.isRecording && !state.isPaused
    val ringColor = when {
        state.isRecording && state.isPaused -> OverlayAmber
        isLive -> OverlayCoral
        else -> OverlayGlassBorder
    }

    val bubbleModifier = Modifier
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { onDragStart() },
                onDragEnd = { onDragEnd() },
                onDragCancel = { onDragEnd() },
                onDrag = { change, dragAmount ->
                    change.consume()
                    onDragDelta(dragAmount.x, dragAmount.y)
                }
            )
        }

    Column(
        horizontalAlignment = if (snappedRight) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(4.dp)
    ) {
        if (!expanded && state.isRecording && state.subtitlesVisible) {
            // Compact corner capsule when movie subtitles are live
            Row(
                modifier = bubbleModifier
                    .clip(RoundedCornerShape(50))
                    .background(OverlayGlassDark)
                    .border(1.2.dp, ringColor, RoundedCornerShape(50))
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (state.isPaused) OverlayAmber else OverlayCoral)
                )
                Text(
                    text = formatDuration(state.elapsedSec),
                    color = OverlayIceWhite,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = langShortLabel(state.selectedLangMode, state.detectedLang),
                    color = OverlayAccentText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                if (settings.subtitleTouchLocked) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Субтитры заблокированы",
                        tint = OverlayAmber,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        } else {
            // Arctic Acoustic Glass circular floating button
            Box(
                modifier = bubbleModifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xE60B2235), Color(0xD9050F19))
                        )
                    )
                    .border(if (isLive) 2.dp else 1.2.dp, ringColor, CircleShape)
                    .clickable(onClick = onToggleExpanded),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "VoxGlass",
                    tint = if (isLive) OverlayCoral else OverlayAccent,
                    modifier = Modifier.size(26.dp)
                )
                if (settings.subtitleTouchLocked) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0A1724))
                            .border(1.dp, OverlayAmber, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = OverlayAmber,
                            modifier = Modifier.size(9.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(OverlayGlassDark)
                    .border(1.dp, OverlayGlassBorder, RoundedCornerShape(20.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Row 1: Source switcher + Close / Open app
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OverlayMiniChip(
                        selected = state.selectedSource == TranscriptSource.MICROPHONE,
                        enabled = !state.isRecording,
                        label = "Мик",
                        icon = Icons.Rounded.Mic,
                        onClick = { onSelectSource(TranscriptSource.MICROPHONE) }
                    )
                    OverlayMiniChip(
                        selected = state.selectedSource == TranscriptSource.SYSTEM,
                        enabled = !state.isRecording,
                        label = "Сист",
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        onClick = { onSelectSource(TranscriptSource.SYSTEM) }
                    )
                    Spacer(Modifier.width(2.dp))
                    OverlayIconChip(
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Открыть VoxGlass",
                        tint = OverlayMuted,
                        onClick = onOpenApp
                    )
                    OverlayIconChip(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Скрыть",
                        tint = OverlayCoral,
                        bg = OverlayCoralSoft,
                        onClick = onCloseOverlay
                    )
                }

                // Row 2: Recording controls + CC + Lang
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (state.isRecording) OverlayCoral else OverlayAccent)
                            .clickable(onClick = onStartOrStop)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (state.isRecording) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isRecording) "Стоп" else "Старт",
                                tint = if (state.isRecording) OverlayIceWhite else Color(0xFF04131B),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (state.isRecording) formatDuration(state.elapsedSec) else "Старт",
                                color = if (state.isRecording) OverlayIceWhite else Color(0xFF04131B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = if (state.isRecording) FontFamily.Monospace else FontFamily.SansSerif
                            )
                        }
                    }

                    if (state.isRecording) {
                        OverlayIconChip(
                            icon = if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = if (state.isPaused) "Продолжить" else "Пауза",
                            tint = if (state.isPaused) OverlayAccentText else OverlayAmber,
                            onClick = onTogglePause
                        )
                    }

                    OverlayMiniChip(
                        selected = state.subtitlesVisible,
                        enabled = true,
                        label = "CC",
                        icon = Icons.Rounded.ClosedCaption,
                        onClick = onToggleSubtitles
                    )

                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x1FFFFFFF))
                            .border(1.dp, OverlayGlassBorder, RoundedCornerShape(50))
                            .clickable(onClick = onCycleLang)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = langShortLabel(state.selectedLangMode, state.detectedLang),
                            color = OverlayAccentText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Quick unlock pill if subtitles are locked to pass-through taps
                if (settings.subtitleTouchLocked) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x33F59E0B))
                            .border(1.dp, OverlayAmber.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                            .clickable(onClick = onUnlockSubtitles)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = OverlayAmber,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Разблокировать субтитры",
                            color = OverlayAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Per-line floating movie subtitles inside a 100% transparent outer field.
 * Each line renders inside its own tightly wrapped frosted-glass pill block stacked with a clear gap.
 * Empty/faded states shrink to zero bounds and report invisible so touches pass through underneath.
 */
@Composable
fun SubtitlesOverlayContent(
    state: LiveSessionState,
    settings: AppSettings,
    screenWidthDp: Int = 360,
    onHasVisibleContentChanged: (Boolean) -> Unit = {},
    onRenderedVisibleChanged: (Boolean) -> Unit = {},
    onVerticalDrag: (dy: Float) -> Unit,
    onCycleLang: () -> Unit,
    onCycleFontSize: () -> Unit,
    onCycleOpacity: () -> Unit,
    onCycleLines: () -> Unit,
    onLockTouchThrough: () -> Unit,
    onHideSubtitles: () -> Unit
) {
    var showToolbar by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var cachedLiveLines by remember { mutableStateOf(state.subtitleLines) }
    if (state.subtitleLines.isNotEmpty()) {
        cachedLiveLines = state.subtitleLines
    }
    val maxPillWidth = (screenWidthDp - 32).coerceAtLeast(220).dp

    LaunchedEffect(state.subtitleLastActivityMs, state.subtitleLines.isNotEmpty(), state.isRecording, state.isDetectingLang, state.rejection) {
        nowMs = System.currentTimeMillis()
        while (state.subtitleLines.isNotEmpty() || state.isRecording) {
            delay(400L)
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(showToolbar) {
        if (showToolbar) {
            delay(4_500L)
            showToolbar = false
        }
    }

    val ageMs = if (state.subtitleLastActivityMs > 0L) (nowMs - state.subtitleLastActivityMs).coerceAtLeast(0L) else Long.MAX_VALUE
    val timeoutMs = if (state.isRecording) 3_800L else 5_000L
    val hasLiveLines = state.subtitleLines.isNotEmpty() && ageMs < timeoutMs
    val showDetectingHint = state.isRecording && state.isDetectingLang && state.subtitleLines.isEmpty()
    val showRejectedHint = state.rejection != null && !state.isRecording && state.subtitleLines.isEmpty()
    val showIdleHint = !state.isRecording && !hasLiveLines && !showRejectedHint && showToolbar

    val hasVisibleContent = showToolbar || hasLiveLines || showDetectingHint || showRejectedHint
    LaunchedEffect(hasVisibleContent) {
        onHasVisibleContentChanged(hasVisibleContent)
    }

    val targetAlpha = if (hasVisibleContent) 1f else 0f
    val containerAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (targetAlpha > 0f) 160 else 360),
        label = "subFade"
    )
    val isRenderedVisible = hasVisibleContent || containerAlpha > 0.01f
    LaunchedEffect(isRenderedVisible) {
        onRenderedVisibleChanged(isRenderedVisible)
    }

    if (!isRenderedVisible) {
        Box(modifier = Modifier.size(1.dp).background(Color.Transparent))
        return
    }

    val bgAlpha = settings.subtitleBgAlpha.coerceIn(0f, 0.95f)
    val isPureTransparent = bgAlpha <= 0.01f
    val pillColor = if (isPureTransparent) Color.Transparent else Color(0xFF07111C).copy(alpha = bgAlpha)
    val borderColor = if (isPureTransparent) Color.Transparent else Color.White.copy(alpha = (bgAlpha * 0.28f).coerceIn(0.12f, 0.28f))
    val shadow = Shadow(
        color = Color(0xF0000000),
        offset = Offset(0f, 1.5f),
        blurRadius = if (isPureTransparent) 10f else 4f
    )

    // Outer field is STRICTLY 100% transparent & WRAP_CONTENT — zero box behind subtitles!
    Column(
        modifier = Modifier
            .wrapContentWidth()
            .background(Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .alpha(containerAlpha)
            .pointerInput(settings.subtitleTouchLocked) {
                if (!settings.subtitleTouchLocked) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onVerticalDrag(dragAmount.y)
                    }
                }
            }
            .clickable(
                enabled = !settings.subtitleTouchLocked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showToolbar = !showToolbar
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Optional auto-hiding micro-toolbar above the separate line pills
        AnimatedVisibility(
            visible = showToolbar && !settings.subtitleTouchLocked,
            enter = fadeIn(tween(130)),
            exit = fadeOut(tween(130))
        ) {
            Row(
                modifier = Modifier
                    .wrapContentWidth()
                    .clip(RoundedCornerShape(50))
                    .background(OverlayGlassDark)
                    .border(1.dp, OverlayGlassBorder, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ToolbarPillText(
                    label = langShortLabel(state.selectedLangMode, state.detectedLang),
                    color = OverlayAccentText,
                    onClick = { onCycleLang(); showToolbar = true }
                )
                ToolbarPillText(
                    label = "Aa ${settings.subtitleFontSp}",
                    color = OverlayIceWhite,
                    onClick = { onCycleFontSize(); showToolbar = true }
                )
                ToolbarPillText(
                    label = "${settings.subtitleMaxLines} стр.",
                    color = OverlayIceWhite,
                    onClick = { onCycleLines(); showToolbar = true }
                )
                Icon(
                    imageVector = Icons.Rounded.Opacity,
                    contentDescription = "Прозрачность",
                    tint = OverlayAccentText,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onCycleOpacity(); showToolbar = true }
                        .padding(6.dp)
                        .size(16.dp)
                )
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Сквозной режим",
                    tint = OverlayAmber,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            showToolbar = false
                            onLockTouchThrough()
                        }
                        .padding(6.dp)
                        .size(16.dp)
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Скрыть субтитры",
                    tint = OverlayCoral,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onHideSubtitles)
                        .padding(6.dp)
                        .size(16.dp)
                )
            }
        }

        // Individual per-line subtitle pills tightly wrapped to each line's own text width!
        when {
            hasLiveLines || (cachedLiveLines.isNotEmpty() && !showDetectingHint && !showRejectedHint && !showIdleHint) -> {
                val linesToRender = if (hasLiveLines) state.subtitleLines else cachedLiveLines
                linesToRender.forEach { line ->
                    val annotated = buildAnnotatedString {
                        if (line.stableText.isNotEmpty()) {
                            withStyle(SpanStyle(color = OverlayIceWhite)) {
                                append(line.stableText)
                            }
                        }
                        if (line.liveTailText.isNotEmpty()) {
                            withStyle(SpanStyle(color = OverlayTailIce)) {
                                append(line.liveTailText)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(max = maxPillWidth)
                            .wrapContentWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillColor)
                            .then(
                                if (!isPureTransparent) {
                                    Modifier.border(1.dp, borderColor, RoundedCornerShape(14.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .padding(
                                horizontal = if (isPureTransparent) 6.dp else 14.dp,
                                vertical = if (isPureTransparent) 2.dp else 6.dp
                            )
                    ) {
                        Text(
                            text = annotated,
                            style = TextStyle(
                                fontSize = settings.subtitleFontSp.sp,
                                lineHeight = (settings.subtitleFontSp + 5).sp,
                                fontWeight = FontWeight.Medium,
                                shadow = shadow,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 2,
                            softWrap = true,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            showDetectingHint -> {
                SingleStatusPill(
                    text = "Определяю язык (RU / EN)…",
                    color = OverlayAccentText,
                    pillColor = pillColor,
                    borderColor = borderColor,
                    isPureTransparent = isPureTransparent,
                    shadow = shadow,
                    maxPillWidth = maxPillWidth
                )
            }

            showRejectedHint -> {
                SingleStatusPill(
                    text = if (state.rejection?.isNoSpeech == true) {
                        "Речь не обнаружена"
                    } else {
                        "Не удалось распознать речь (только RU / EN)"
                    },
                    color = OverlayCoral,
                    pillColor = Color(0xCC240B14),
                    borderColor = OverlayCoral.copy(alpha = 0.5f),
                    isPureTransparent = false,
                    shadow = shadow,
                    maxPillWidth = maxPillWidth
                )
            }

            showIdleHint -> {
                SingleStatusPill(
                    text = "Нажмите «Старт» на плавающей кнопке",
                    color = OverlayMuted,
                    pillColor = pillColor,
                    borderColor = borderColor,
                    isPureTransparent = isPureTransparent,
                    shadow = shadow,
                    maxPillWidth = maxPillWidth
                )
            }
        }
    }
}

@Composable
private fun SingleStatusPill(
    text: String,
    color: Color,
    pillColor: Color,
    borderColor: Color,
    isPureTransparent: Boolean,
    shadow: Shadow,
    maxPillWidth: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .widthIn(max = maxPillWidth)
            .wrapContentWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(pillColor)
            .then(
                if (!isPureTransparent) {
                    Modifier.border(1.dp, borderColor, RoundedCornerShape(14.dp))
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = color,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                shadow = shadow,
                textAlign = TextAlign.Center
            ),
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TrashZoneOverlayContent(isHovering: Boolean) {
    val sizeDp = if (isHovering) 66.dp else 56.dp
    Box(
        modifier = Modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(if (isHovering) Color(0xE6F43F5E) else Color(0xCC180A12))
            .border(
                width = if (isHovering) 2.dp else 1.2.dp,
                color = if (isHovering) OverlayIceWhite else OverlayCoral,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Закрыть плавающую кнопку",
            tint = OverlayIceWhite,
            modifier = Modifier.size(if (isHovering) 30.dp else 24.dp)
        )
    }
}

@Composable
private fun OverlayMiniChip(
    selected: Boolean,
    enabled: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val bg = if (selected) OverlayAccentSoft else Color(0x14FFFFFF)
    val fg = when {
        !enabled && !selected -> OverlayMuted.copy(alpha = 0.45f)
        selected -> OverlayAccentText
        else -> OverlayIceWhite
    }
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (selected) OverlayAccent.copy(alpha = 0.65f) else OverlayGlassBorder, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OverlayIconChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    bg: Color = Color(0x1AFFFFFF),
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, OverlayGlassBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ToolbarPillText(
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x1AFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    )
}
