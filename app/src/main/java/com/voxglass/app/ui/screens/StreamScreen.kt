package com.voxglass.app.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.formatDuration
import com.voxglass.app.ui.RejectionBannerState
import com.voxglass.app.ui.components.GlassCard
import com.voxglass.app.ui.components.GlassPill
import com.voxglass.app.ui.components.ReadingToolbar
import com.voxglass.app.ui.components.RejectionNoticeCard
import com.voxglass.app.ui.components.TranscriptList
import com.voxglass.app.ui.components.WaveformCanvas
import com.voxglass.app.ui.components.findMatchWordIndices
import com.voxglass.app.ui.theme.LocalGlassPalette
import kotlinx.coroutines.launch

@Composable
fun StreamScreen(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    overlayRunning: Boolean,
    onToggleOverlay: () -> Unit,
    highQualityBeam: Boolean,
    dspEnabled: Boolean,
    onOpenQualitySettings: () -> Unit,
    hotwordsCount: Int,
    onOpenHotwords: () -> Unit,
    selectedSource: TranscriptSource,
    onSelectSource: (TranscriptSource) -> Unit,
    selectedLangMode: LanguageMode,
    onSelectLangMode: (LanguageMode) -> Unit,
    detectedLang: String,
    isRecording: Boolean,
    isPaused: Boolean,
    isDetectingLang: Boolean,
    elapsedSec: Float,
    waveform: List<Float>,
    words: List<TranscriptWord>,
    openPartial: List<TranscriptWord>,
    tailPartial: List<TranscriptWord>,
    bookmarks: List<Bookmark>,
    fontSizeSp: Int,
    onCycleFontSize: () -> Unit,
    showTimestamps: Boolean,
    onToggleTimestamps: () -> Unit,
    rejectionBanner: RejectionBannerState?,
    onDismissRejection: () -> Unit,
    onStartRecording: () -> Unit,
    onTogglePause: () -> Unit,
    onFinishRecording: () -> Unit,
    onDiscardRecording: () -> Unit,
    onAddBookmarkNow: () -> Unit,
    onBookmarkWord: (Int) -> Unit,
    onEditWord: (Int, String) -> Unit,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    var selectedWordIndex by remember { mutableStateOf<Int?>(null) }
    var editingText by remember { mutableStateOf("") }

    val matchIndices = remember(words, searchQuery) {
        findMatchWordIndices(words, searchQuery)
    }
    LaunchedEffect(matchIndices.size) {
        if (activeMatchIdx >= matchIndices.size) activeMatchIdx = 0
    }
    val activeMatchWordIdx = matchIndices.getOrNull(activeMatchIdx)
    val matchTimesSec = remember(matchIndices, words) {
        matchIndices.mapNotNull { words.getOrNull(it)?.start }
    }

    LaunchedEffect(selectedWordIndex, words) {
        val idx = selectedWordIndex
        editingText = if (idx != null) words.getOrNull(idx)?.text.orEmpty() else ""
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            selectedWordIndex = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isRecording) palette.coralSoft else palette.accentSoft)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (isRecording) palette.coralText else palette.accentText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "VoxGlass",
                        color = palette.ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusLabel = when {
                        isRecording && isPaused -> "Пауза · ${formatDuration(elapsedSec)}"
                        isRecording && isDetectingLang -> "Определяю язык…"
                        isRecording -> "Запись · ${detectedLang.uppercase().ifEmpty { "RU/EN" }} · ${formatDuration(elapsedSec)}"
                        detectedLang.isNotEmpty() -> "Офлайн · ${detectedLang.uppercase()}"
                        else -> "Офлайн · RU / EN"
                    }
                    Text(
                        text = statusLabel,
                        color = if (isRecording && !isPaused) palette.coralText else palette.inkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            HeaderIconCircle(
                selected = overlayRunning,
                accentBorder = overlayRunning,
                onClick = onToggleOverlay
            ) {
                Icon(
                    imageVector = Icons.Rounded.Subtitles,
                    contentDescription = "Плавающая кнопка и субтитры",
                    tint = if (overlayRunning) palette.accentText else palette.inkSoft,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            GlassPill(
                selected = hotwordsCount > 0,
                onClick = onOpenHotwords,
                modifier = Modifier.height(36.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Rounded.MenuBook,
                        contentDescription = "Контекст и автозамены",
                        tint = if (hotwordsCount > 0) palette.accentText else palette.inkSoft,
                        modifier = Modifier.size(16.dp)
                    )
                    if (hotwordsCount > 0) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "$hotwordsCount",
                            color = palette.accentText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            HeaderIconCircle(
                selected = highQualityBeam,
                onClick = onOpenQualitySettings
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Качество и настройки",
                    tint = if (highQualityBeam) palette.accentText else palette.inkSoft,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            HeaderIconCircle(
                selected = false,
                onClick = onToggleTheme
            ) {
                Icon(
                    imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "Сменить тему",
                    tint = palette.inkSoft,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Source + Language mode row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(50))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                SourceChip(
                    selected = selectedSource == TranscriptSource.MICROPHONE,
                    enabled = !isRecording,
                    icon = Icons.Rounded.Mic,
                    label = "Микрофон",
                    onClick = { onSelectSource(TranscriptSource.MICROPHONE) }
                )
                SourceChip(
                    selected = selectedSource == TranscriptSource.SYSTEM,
                    enabled = !isRecording && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    label = "Система",
                    onClick = { onSelectSource(TranscriptSource.SYSTEM) }
                )
            }
            Spacer(Modifier.weight(1f))
            GlassPill(
                selected = false,
                onClick = {
                    val next = when (selectedLangMode) {
                        LanguageMode.AUTO -> LanguageMode.RU
                        LanguageMode.RU -> LanguageMode.EN
                        LanguageMode.EN -> LanguageMode.AUTO
                    }
                    onSelectLangMode(next)
                }
            ) {
                Text(
                    text = selectedLangMode.label,
                    color = palette.accentText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        AnimatedVisibility(visible = selectedSource == TranscriptSource.SYSTEM && !isRecording) {
            Text(
                text = "Захватывает звук браузера, видео и приложений (Android 10+). Сотовые звонки и DRM-приложения ограничены самой ОС Android.",
                color = palette.inkMuted,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.glassInset)
                    .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }

        // Waveform card
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            contentPadding = 10.dp
        ) {
            Column {
                WaveformCanvas(
                    amplitudes = waveform,
                    progress = 0f,
                    durationSec = elapsedSec,
                    bookmarkTimesSec = bookmarks.map { it.timeSec },
                    matchTimesSec = matchTimesSec,
                    isRecording = isRecording,
                    isPaused = isPaused,
                    height = 46.dp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatDuration(elapsedSec),
                        color = palette.inkMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (bookmarks.isNotEmpty()) {
                        Text(
                            text = "★ ${bookmarks.size}",
                            color = palette.starColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (isRecording) {
                            "beam=${if (highQualityBeam) 8 else 4}${if (dspEnabled) " · DSP" else ""} · 16 кГц"
                        } else {
                            "Только RU и EN${if (highQualityBeam) " · beam=8" else ""}"
                        },
                        color = palette.inkMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Main Transcript Area
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(24.dp),
            contentPadding = 14.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                ReadingToolbar(
                    searchQuery = searchQuery,
                    onSearchQueryChange = {
                        searchQuery = it
                        activeMatchIdx = 0
                    },
                    matchCount = matchIndices.size,
                    activeMatchIndex = activeMatchIdx,
                    onPrevMatch = {
                        if (matchIndices.isNotEmpty()) {
                            activeMatchIdx = (activeMatchIdx - 1 + matchIndices.size) % matchIndices.size
                        }
                    },
                    onNextMatch = {
                        if (matchIndices.isNotEmpty()) {
                            activeMatchIdx = (activeMatchIdx + 1) % matchIndices.size
                        }
                    },
                    fontSizeSp = fontSizeSp,
                    onCycleFontSize = onCycleFontSize,
                    showTimestamps = showTimestamps,
                    onToggleTimestamps = onToggleTimestamps
                )

                // Word tap inline edit & bookmark bar
                AnimatedVisibility(visible = selectedWordIndex != null) {
                    val idx = selectedWordIndex
                    if (idx != null && idx in words.indices) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.glassInset)
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = formatDuration(words[idx].start),
                                color = palette.accentText,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            BasicTextField(
                                value = editingText,
                                onValueChange = { editingText = it },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.ink, fontSize = 13.sp),
                                cursorBrush = SolidColor(palette.accent),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    onEditWord(idx, editingText)
                                    selectedWordIndex = null
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Check, "Сохранить", tint = palette.accentText, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = {
                                    onBookmarkWord(idx)
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Star, "Метка", tint = palette.starColor, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = { selectedWordIndex = null },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(Icons.Rounded.Close, "Закрыть", tint = palette.inkMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                if (rejectionBanner != null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        RejectionNoticeCard(
                            isNoSpeech = rejectionBanner.isNoSpeech,
                            detectedLang = rejectionBanner.detectedLang,
                            onDismiss = onDismissRejection
                        )
                    }
                } else if (words.isEmpty() && openPartial.isEmpty() && tailPartial.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        ) {
                            Text(
                                text = when {
                                    isRecording && isDetectingLang -> "Проверяю язык речи…"
                                    isRecording -> "Говорите — текст появится здесь"
                                    else -> "Нажмите «Запись» для транскрибации"
                                },
                                color = palette.ink,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Распознаются только русский и английский. Речь на других языках безопасно отклоняется.",
                                color = palette.inkMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    TranscriptList(
                        words = words,
                        openPartial = openPartial,
                        tailPartial = tailPartial,
                        bookmarks = bookmarks,
                        listState = listState,
                        fontSizeSp = fontSizeSp,
                        showTimestamps = showTimestamps,
                        searchQuery = searchQuery,
                        activeMatchWordIndex = activeMatchWordIdx,
                        activePlaybackWordIndex = null,
                        selectedWordIndex = selectedWordIndex,
                        autoScrollToEnd = isRecording,
                        onWordTap = { idx -> selectedWordIndex = idx },
                        onScrollToLatest = {
                            scope.launch {
                                val target = listState.layoutInfo.totalItemsCount - 1
                                if (target >= 0) listState.animateScrollToItem(target)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // Expressive morphing recording dock
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            strong = true,
            contentPadding = 10.dp
        ) {
            AnimatedContent(
                targetState = isRecording,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "dockMorph"
            ) { recording ->
                if (!recording) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DockSecondaryButton(
                            icon = Icons.Rounded.ContentCopy,
                            label = "Копия",
                            enabled = words.isNotEmpty(),
                            onClick = onCopy
                        )
                        Box(
                            modifier = Modifier
                                .height(54.dp)
                                .clip(RoundedCornerShape(27.dp))
                                .background(palette.accent)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartRecording()
                                }
                                .padding(horizontal = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (selectedSource == TranscriptSource.SYSTEM) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.Mic,
                                    contentDescription = "Запись",
                                    tint = palette.accentInk,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Запись",
                                    color = palette.accentInk,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        DockSecondaryButton(
                            icon = Icons.Rounded.IosShare,
                            label = "Экспорт",
                            enabled = words.isNotEmpty(),
                            onClick = onExport
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DockSecondaryButton(
                            icon = Icons.Rounded.DeleteOutline,
                            label = "Сброс",
                            enabled = true,
                            tintOverride = palette.coralText,
                            onClick = onDiscardRecording
                        )
                        DockSecondaryButton(
                            icon = Icons.Rounded.BookmarkAdd,
                            label = "Метка",
                            enabled = true,
                            tintOverride = palette.starColor,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onAddBookmarkNow()
                            }
                        )
                        val pauseBg by animateColorAsState(
                            targetValue = if (isPaused) palette.accent else palette.amberSoft,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "pauseBg"
                        )
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(pauseBg)
                                .border(1.dp, palette.glassBorderStrong, CircleShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onTogglePause()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = if (isPaused) "Продолжить" else "Пауза",
                                tint = if (isPaused) palette.accentInk else palette.amberText,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(palette.coral)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onFinishRecording()
                                }
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Готово",
                                color = palette.coralInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceChip(
    selected: Boolean,
    enabled: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val bg by animateColorAsState(
        targetValue = if (selected) palette.accentSoft else androidx.compose.ui.graphics.Color.Transparent,
        label = "srcBg"
    )
    val fg = when {
        !enabled -> palette.inkMuted.copy(alpha = 0.45f)
        selected -> palette.accentText
        else -> palette.inkSoft
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = fg, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}

@Composable
private fun DockSecondaryButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tintOverride: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val tint = when {
        !enabled -> palette.inkMuted.copy(alpha = 0.4f)
        tintOverride != null -> tintOverride
        else -> palette.inkSoft
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun HeaderIconCircle(
    selected: Boolean,
    accentBorder: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (selected) palette.accentSoft else palette.glassInset)
            .border(
                1.dp,
                if (accentBorder) palette.accent else palette.glassBorder,
                CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
