package com.voxglass.app.ime

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.formatDuration
import com.voxglass.app.ui.theme.LocalGlassPalette
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ImeActivePanel {
    KEYS,
    EMOJI,
    CLIPBOARD,
    TEXT_EDIT,
    VOICE
}

enum class EmojiDrawerTab(val label: String) {
    EMOJI("Эмодзи"),
    KAOMOJI("Каомодзи"),
    SYMBOLS("Символы")
}

@Composable
fun ImeTopToolbar(
    language: KeyboardLanguage,
    activePanel: ImeActivePanel,
    suggestions: List<SuggestionItem>,
    showSuggestionsBar: Boolean,
    undoWordLabel: String?,
    quickPasteEntry: ClipboardEntry?,
    heightDp: Float,
    onOpenEmoji: () -> Unit,
    onOpenClipboard: () -> Unit,
    onToggleLanguage: () -> Unit,
    onOpenTextEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartVoiceTap: () -> Unit,
    onPickSuggestion: (SuggestionItem) -> Unit,
    onUndoWordDelete: () -> Unit,
    onQuickPaste: (ClipboardEntry) -> Unit,
    onClosePanelToKeys: () -> Unit
) {
    val palette = LocalGlassPalette.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .background(
                Brush.horizontalGradient(
                    colors = if (palette.isDark) {
                        listOf(Color(0xE60B1826), Color(0xEC0E2030), Color(0xE60B1826))
                    } else {
                        listOf(Color(0xE8EBF4FA), Color(0xF0F4F9FD), Color(0xE8EBF4FA))
                    }
                )
            )
            .border(width = 0.6.dp, color = palette.divider)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when {
            undoWordLabel != null -> {
                ToolbarIconChip(
                    icon = Icons.Rounded.SentimentSatisfiedAlt,
                    desc = "Эмодзи",
                    active = activePanel == ImeActivePanel.EMOJI,
                    onClick = onOpenEmoji
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(31.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.accentSoft)
                        .border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .clickable(onClick = onUndoWordDelete)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = palette.accentText, modifier = Modifier.size(15.dp))
                        Text(
                            text = "Отменить «${undoWordLabel.take(18)}»",
                            color = palette.accentText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                ToolbarIconChip(
                    icon = Icons.Rounded.Settings,
                    desc = "Настройки клавиатуры",
                    active = false,
                    onClick = onOpenSettings
                )
            }

            activePanel == ImeActivePanel.KEYS && showSuggestionsBar && suggestions.isNotEmpty() -> {
                ToolbarIconChip(
                    icon = Icons.Rounded.SentimentSatisfiedAlt,
                    desc = "Эмодзи",
                    active = false,
                    onClick = onOpenEmoji
                )
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    suggestions.take(3).forEachIndexed { idx, item ->
                        val isWrongLayout = item.kind == SuggestionItem.Kind.WRONG_LAYOUT
                        val isCenter = idx == 0 && suggestions.size == 1 || (idx == 0 && isWrongLayout)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(31.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        isWrongLayout -> palette.accentSoft
                                        isCenter -> palette.glassFillStrong
                                        else -> Color.Transparent
                                    }
                                )
                                .border(
                                    width = if (isWrongLayout) 1.dp else 0.dp,
                                    color = if (isWrongLayout) palette.accent.copy(alpha = 0.65f) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { onPickSuggestion(item) }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = item.text,
                                color = if (isWrongLayout) palette.accentText else palette.ink,
                                fontSize = 13.sp,
                                fontWeight = if (isWrongLayout || idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                ToolbarIconChip(
                    icon = Icons.Rounded.Settings,
                    desc = "Настройки клавиатуры",
                    active = false,
                    onClick = onOpenSettings
                )
                ToolbarMicButton(active = false, onClick = onStartVoiceTap)
            }

            else -> {
                ToolbarIconChip(
                    icon = Icons.Rounded.SentimentSatisfiedAlt,
                    desc = "Эмодзи",
                    active = activePanel == ImeActivePanel.EMOJI,
                    onClick = { if (activePanel == ImeActivePanel.EMOJI) onClosePanelToKeys() else onOpenEmoji() }
                )
                ToolbarIconChip(
                    icon = Icons.Rounded.ContentPaste,
                    desc = "Буфер обмена",
                    active = activePanel == ImeActivePanel.CLIPBOARD,
                    onClick = { if (activePanel == ImeActivePanel.CLIPBOARD) onClosePanelToKeys() else onOpenClipboard() }
                )

                if (quickPasteEntry != null && activePanel == ImeActivePanel.KEYS) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(palette.glassFillStrong)
                            .border(0.8.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(15.dp))
                            .clickable { onQuickPaste(quickPasteEntry) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = quickPasteEntry.text.replace('\n', ' ').trim(),
                            color = palette.ink,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.accentSoft)
                            .border(0.8.dp, palette.glassBorderStrong, RoundedCornerShape(14.dp))
                            .semantics(mergeDescendants = true) { contentDescription = "Язык клавиатуры" }
                            .clickable(onClick = onToggleLanguage)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = language.badge,
                            color = palette.accentText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }

                ToolbarIconChip(
                    icon = Icons.Rounded.OpenWith,
                    desc = "Правка текста",
                    active = activePanel == ImeActivePanel.TEXT_EDIT,
                    onClick = { if (activePanel == ImeActivePanel.TEXT_EDIT) onClosePanelToKeys() else onOpenTextEdit() }
                )
                ToolbarIconChip(
                    icon = Icons.Rounded.Settings,
                    desc = "Настройки клавиатуры",
                    active = false,
                    onClick = onOpenSettings
                )
                ToolbarMicButton(
                    active = activePanel == ImeActivePanel.VOICE,
                    onClick = onStartVoiceTap
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconChip(
    icon: ImageVector,
    desc: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) palette.accentSoft else Color.Transparent)
            .border(
                width = if (active) 0.9.dp else 0.dp,
                color = if (active) palette.accent else Color.Transparent,
                shape = CircleShape
            )
            .semantics(mergeDescendants = true) { contentDescription = desc }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) palette.accentText else palette.inkSoft,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun ToolbarMicButton(
    active: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) palette.coralSoft else palette.accentSoft)
            .border(0.9.dp, if (active) palette.coral else palette.accent.copy(alpha = 0.55f), CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = "Голосовой ввод" }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = null,
            tint = if (active) palette.coralText else palette.accentText,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
fun ImeVoiceStage(
    state: VoiceStageState,
    heightDp: Float,
    onPunct: (String) -> Unit,
    onBackspace: () -> Unit,
    onCancel: () -> Unit,
    onStopAndInsert: () -> Unit,
    onSend: () -> Unit,
    onRequestPermission: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val infinite = rememberInfiniteTransition(label = "voiceWave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val rms = when (state) {
        is VoiceStageState.Listening -> state.rmsLevel.coerceIn(0.10f, 1f)
        is VoiceStageState.Loading -> 0.24f
        is VoiceStageState.Processing -> 0.16f
        else -> 0.08f
    }

    val statusTitle = when (state) {
        is VoiceStageState.Loading -> state.label
        is VoiceStageState.Listening -> if (state.isLocked) {
            "Слушаю · ${state.langLabel} · ${formatDuration(state.elapsedSec)}"
        } else {
            "Говорите · ${state.langLabel} · ↑ 🔒"
        }
        is VoiceStageState.Processing -> "Финальная обработка…"
        is VoiceStageState.Error -> state.message
        VoiceStageState.Idle -> "Голосовой ввод"
    }

    val transcriptPreview = when (state) {
        is VoiceStageState.Listening -> listOf(state.committedText, state.partialText)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "Скажите фразу по-русски или по-английски…" }
        is VoiceStageState.Processing -> state.text.ifBlank { "Обрабатываю речь…" }
        is VoiceStageState.Loading -> "Подготовка офлайн-модели TinyASR…"
        is VoiceStageState.Error -> if (state.needsPermission) "Нажмите «Разрешить», чтобы включить микрофон" else "Попробуйте ещё раз"
        VoiceStageState.Idle -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Status + quick punctuation row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (state is VoiceStageState.Error) palette.coralSoft else palette.accentSoft
                    )
                    .border(
                        1.dp,
                        if (state is VoiceStageState.Error) palette.coral.copy(alpha = 0.6f) else palette.accent.copy(alpha = 0.55f),
                        RoundedCornerShape(50)
                    )
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = statusTitle,
                    color = if (state is VoiceStageState.Error) palette.coralText else palette.accentText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (state is VoiceStageState.Listening && state.isLocked) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.glassFillStrong)
                        .border(0.8.dp, palette.glassBorder, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Lock, null, tint = palette.accentText, modifier = Modifier.size(13.dp))
                    Text("Закреплено", color = palette.inkSoft, fontSize = 10.5.sp)
                }
            }
        }

        // Frosted live transcript preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.glassFillStrong)
                .border(1.dp, palette.glassBorderStrong, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = transcriptPreview,
                color = if (state is VoiceStageState.Listening && (state.committedText.isNotBlank() || state.partialText.isNotBlank())) {
                    palette.ink
                } else {
                    palette.inkSoft
                },
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 60 fps Arctic Aurora 3D soundwave canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val cy = h / 2f
                val orbR = (minOf(w, h) * 0.45f) * (0.88f + rms * 0.35f) * pulse
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (state is VoiceStageState.Error) palette.coral else palette.accent).copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        center = Offset(w / 2f, cy),
                        radius = orbR * 2.1f
                    ),
                    center = Offset(w / 2f, cy),
                    radius = orbR * 2.1f
                )

                val ribbonColors = listOf(
                    palette.accent.copy(alpha = 0.92f),
                    Color(0xFF38BDF8).copy(alpha = 0.72f),
                    palette.accentDeep.copy(alpha = 0.65f)
                )
                val ampBase = (h * 0.36f) * rms.coerceIn(0.18f, 1f)
                ribbonColors.forEachIndexed { idx, col ->
                    val path = Path()
                    val freq = 2.1f + idx * 0.65f
                    val phaseShift = phase + idx * 1.15f
                    val amp = ampBase * (1f - idx * 0.20f)
                    val steps = 56
                    for (i in 0..steps) {
                        val t = i.toFloat() / steps
                        val x = t * w
                        val envelope = sin(t * PI).toFloat()
                        val y = cy + sin(t * freq * 2 * PI + phaseShift).toFloat() * amp * envelope
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = col,
                        style = Stroke(width = (3.4f - idx * 0.7f).dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }

        // Quick punctuation strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(",", ".", "?", "!").forEach { p ->
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.glassFill)
                        .border(0.8.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                        .clickable { onPunct(p) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(p, color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.glassFill)
                    .border(0.8.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                    .clickable(onClick = onBackspace),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, "Удалить", tint = palette.inkSoft, modifier = Modifier.size(17.dp))
            }
        }

        // Bottom controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(palette.glassFill)
                    .border(0.9.dp, palette.glassBorder, RoundedCornerShape(21.dp))
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.Close, null, tint = palette.inkSoft, modifier = Modifier.size(17.dp))
                    Text("Отмена", color = palette.inkSoft, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }

            if (state is VoiceStageState.Error && state.needsPermission) {
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Brush.horizontalGradient(listOf(palette.accent, palette.accentDeep)))
                        .clickable(onClick = onRequestPermission),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Разрешить микрофон", color = palette.accentInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Brush.horizontalGradient(listOf(palette.accent, palette.accentDeep)))
                        .clickable(onClick = onStopAndInsert),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Check, null, tint = palette.accentInk, modifier = Modifier.size(18.dp))
                        Text("Вставить", color = palette.accentInk, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(palette.accentSoft)
                    .border(1.dp, palette.accent.copy(alpha = 0.65f), CircleShape)
                    .clickable(onClick = onSend)
                    .semantics { contentDescription = "Отправить" },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, "Отправить", tint = palette.accentText, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun EmojiSectionHeader(title: String) {
    val palette = LocalGlassPalette.current
    Text(
        text = title,
        color = palette.inkMuted,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ImeEmojiDrawer(
    emojiCatalog: EmojiCatalog,
    heightDp: Float,
    onInsert: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackToKeys: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val categories by emojiCatalog.categories.collectAsState()
    val recents by emojiCatalog.recents.collectAsState()
    val stickyVariants by emojiCatalog.stickyVariants.collectAsState()

    var activeTab by remember { mutableStateOf(EmojiDrawerTab.EMOJI) }
    var searchTag by remember { mutableStateOf("") }
    var variantPopupItem by remember { mutableStateOf<EmojiItem?>(null) }

    LaunchedEffect(Unit) {
        if (!emojiCatalog.isLoaded) {
            withContext(Dispatchers.IO) {
                emojiCatalog.loadFromAssets(context)
            }
        }
    }

    val quickTags = remember {
        listOf("улыбка", "любовь", "огонь", "работа", "еда", "спорт", "музыка", "кот", "флаг")
    }
    val searchResults = remember(searchTag) {
        if (searchTag.isBlank()) emptyList() else emojiCatalog.search(searchTag, limit = 40)
    }

    val gridState = rememberLazyGridState()
    val sectionStarts = remember(recents.size, categories) {
        val list = ArrayList<Pair<String, Int>>(categories.size + 1)
        var cursor = 0
        list.add("🕒" to cursor)
        cursor += 1 + recents.size
        for (cat in categories) {
            list.add(cat.icon to cursor)
            cursor += 1 + cat.items.size
        }
        list
    }
    val activeCategoryIndex by remember(sectionStarts) {
        derivedStateOf {
            val first = gridState.firstVisibleItemIndex
            sectionStarts.indexOfLast { it.second <= first }.coerceAtLeast(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
    ) {
        // Tab strip + back & backspace
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.glassFillStrong)
                    .border(0.8.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                    .clickable(onClick = onBackToKeys)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("АБВ", color = palette.ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }

            EmojiDrawerTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) palette.accentSoft else Color.Transparent)
                        .border(
                            width = if (selected) 0.9.dp else 0.dp,
                            color = if (selected) palette.accent.copy(alpha = 0.6f) else Color.Transparent,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable {
                            variantPopupItem = null
                            activeTab = tab
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        color = if (selected) palette.accentText else palette.inkMuted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.glassFill)
                    .clickable(onClick = onBackspace),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, "Удалить", tint = palette.inkSoft, modifier = Modifier.size(16.dp))
            }
        }

        when (activeTab) {
            EmojiDrawerTab.EMOJI -> {
                // Offline RU/EN quick tag search chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickTags.forEach { tag ->
                        val active = searchTag == tag
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) palette.accentSoft else palette.glassFill)
                                .border(0.8.dp, if (active) palette.accent else palette.glassBorder, RoundedCornerShape(50))
                                .clickable {
                                    variantPopupItem = null
                                    searchTag = if (active) "" else tag
                                }
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = tag,
                                color = if (active) palette.accentText else palette.inkSoft,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (searchResults.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                searchResults.forEach { em ->
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .semantics(mergeDescendants = true) { contentDescription = "$em emoji" }
                                            .clickable {
                                                emojiCatalog.recordSelection(em, em)
                                                onInsert(em)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(text = em, fontSize = 23.sp)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // 10-icon Arctic Frosted Glass category bar (Recent + 9 Unicode 16.0 categories)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        sectionStarts.forEachIndexed { idx, (icon, startIdx) ->
                            val selected = activeCategoryIndex == idx
                            val label = if (idx == 0) "Недавние" else categories.getOrNull(idx - 1)?.titleRu.orEmpty()
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 1.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) palette.accentSoft else Color.Transparent)
                                    .semantics(mergeDescendants = true) { contentDescription = label }
                                    .clickable {
                                        variantPopupItem = null
                                        coroutineScope.launch {
                                            gridState.scrollToItem(startIdx)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = icon, fontSize = 15.5.sp)
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .width(18.dp)
                                            .height(2.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(palette.accent)
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(9),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            item(
                                key = "hdr_recent",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "header"
                            ) {
                                EmojiSectionHeader(title = "НЕДАВНИЕ")
                            }
                            itemsIndexed(
                                items = recents,
                                key = { idx, em -> "rec_${idx}_$em" },
                                contentType = { _, _ -> "emoji" }
                            ) { _, em ->
                                Box(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .semantics(mergeDescendants = true) { contentDescription = "$em emoji" }
                                        .clickable {
                                            emojiCatalog.recordSelection(em, em)
                                            onInsert(em)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = em, fontSize = 23.sp)
                                }
                            }

                            for (cat in categories) {
                                item(
                                    key = "hdr_${cat.id}",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "header"
                                ) {
                                    EmojiSectionHeader(title = cat.titleRu.uppercase())
                                }
                                items(
                                    items = cat.items,
                                    key = { item -> "${cat.id}_${item.primary}" },
                                    contentType = { "emoji" }
                                ) { item ->
                                    val displayEmoji = stickyVariants[item.primary] ?: item.primary
                                    val hasVariants = item.variants.size > 1
                                    Box(
                                        modifier = Modifier
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .semantics(mergeDescendants = true) { contentDescription = "$displayEmoji emoji" }
                                            .combinedClickable(
                                                onClick = {
                                                    emojiCatalog.recordSelection(item.primary, displayEmoji)
                                                    onInsert(displayEmoji)
                                                },
                                                onLongClick = if (hasVariants) {
                                                    { variantPopupItem = item }
                                                } else {
                                                    null
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(text = displayEmoji, fontSize = 23.sp)
                                        if (hasVariants) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(3.dp)
                                                    .size(4.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accent.copy(alpha = 0.55f))
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Inline Arctic Frosted Glass skin-tone / gender variant picker bar
                        variantPopupItem?.let { item ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = if (palette.isDark) 0.42f else 0.18f))
                                    .clickable { variantPopupItem = null }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 8.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (palette.isDark) Color(0xF20D2235) else Color(0xF8F2F8FD))
                                        .border(1.dp, palette.accent.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    item.variants.forEach { variant ->
                                        val isCurrent = (stickyVariants[item.primary] ?: item.primary) == variant
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isCurrent) palette.accentSoft else Color.Transparent)
                                                .semantics(mergeDescendants = true) { contentDescription = "$variant emoji" }
                                                .clickable {
                                                    emojiCatalog.recordSelection(item.primary, variant)
                                                    onInsert(variant)
                                                    variantPopupItem = null
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(text = variant, fontSize = 24.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            EmojiDrawerTab.KAOMOJI -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(EmojiCatalog.kaomojiCategories) { (category, list) ->
                        Text(category, color = palette.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            list.forEach { k ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.glassFillStrong)
                                        .border(0.7.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                                        .clickable { onInsert(k) }
                                        .padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(k, color = palette.ink, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            EmojiDrawerTab.SYMBOLS -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(EmojiCatalog.symbolCategories) { (category, list) ->
                        Text(category, color = palette.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            list.forEach { sym ->
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.glassFillStrong)
                                        .border(0.7.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                                        .clickable { onInsert(sym) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(sym, color = palette.ink, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImeClipboardPanel(
    entries: List<ClipboardEntry>,
    enabled: Boolean,
    heightDp: Float,
    onInsert: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearUnpinned: () -> Unit,
    onBackToKeys: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.glassFillStrong)
                        .border(0.8.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                        .clickable(onClick = onBackToKeys)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("АБВ", color = palette.ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Text("Буфер обмена", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
            if (entries.any { !it.pinned }) {
                Text(
                    text = "Очистить",
                    color = palette.coralText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClearUnpinned)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (!enabled) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("История буфера отключена в настройках", color = palette.inkMuted, fontSize = 12.5.sp)
            }
        } else if (entries.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Скопированный текст появится здесь", color = palette.inkMuted, fontSize = 12.5.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(entries, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (item.pinned) palette.accentSoft else palette.glassFillStrong)
                            .border(
                                0.8.dp,
                                if (item.pinned) palette.accent.copy(alpha = 0.55f) else palette.glassBorder,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onInsert(item.text) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.text,
                            color = palette.ink,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { onTogglePin(item.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Закрепить",
                                tint = if (item.pinned) palette.accentText else palette.inkMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { onDelete(item.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Удалить",
                                tint = palette.coralText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = "Пароли и скрытые поля не сохраняются · хранится только локально",
            color = palette.inkMuted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ImeTextEditPanel(
    selecting: Boolean,
    heightDp: Float,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onHome: () -> Unit,
    onEnd: () -> Unit,
    onToggleSelect: () -> Unit,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onCut: () -> Unit,
    onBackToKeys: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.glassFillStrong)
                    .border(0.8.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                    .clickable(onClick = onBackToKeys)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("АБВ", color = palette.ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Управление курсором", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(44.dp))
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // D-pad area
            Column(
                modifier = Modifier.weight(1.45f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EditActionTile(Icons.Rounded.KeyboardArrowUp, "Вверх", Modifier.weight(1f).fillMaxWidth(), onClick = onMoveUp)
                Row(modifier = Modifier.weight(1.1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EditActionTile(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Влево", Modifier.weight(1f).fillMaxHeight(), onClick = onMoveLeft)
                    EditActionTile(
                        icon = null,
                        label = if (selecting) "Выкл" else "Выбор",
                        modifier = Modifier.weight(1.1f).fillMaxHeight(),
                        active = selecting,
                        onClick = onToggleSelect
                    )
                    EditActionTile(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Вправо", Modifier.weight(1f).fillMaxHeight(), onClick = onMoveRight)
                }
                EditActionTile(Icons.Rounded.KeyboardArrowDown, "Вниз", Modifier.weight(1f).fillMaxWidth(), onClick = onMoveDown)
            }

            // Clipboard & jumps column
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EditActionTile(null, "Начало", Modifier.weight(1f).fillMaxHeight(), onClick = onHome)
                    EditActionTile(null, "Конец", Modifier.weight(1f).fillMaxHeight(), onClick = onEnd)
                }
                EditActionTile(Icons.Rounded.SelectAll, "Выбрать всё", Modifier.weight(1f).fillMaxWidth(), onClick = onSelectAll)
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EditActionTile(Icons.Rounded.ContentCopy, "Копир.", Modifier.weight(1f).fillMaxHeight(), onClick = onCopy)
                    EditActionTile(Icons.Rounded.ContentCut, "Вырез.", Modifier.weight(1f).fillMaxHeight(), onClick = onCut)
                }
                EditActionTile(Icons.Rounded.ContentPaste, "Вставить", Modifier.weight(1f).fillMaxWidth(), onClick = onPaste)
            }
        }
    }
}

@Composable
private fun EditActionTile(
    icon: ImageVector?,
    label: String,
    modifier: Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) palette.accentSoft else palette.glassFillStrong)
            .border(0.8.dp, if (active) palette.accent else palette.glassBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null && (label == "Вверх" || label == "Вниз" || label == "Влево" || label == "Вправо")) {
            Icon(icon, label, tint = palette.ink, modifier = Modifier.size(24.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (icon != null) {
                    Icon(icon, null, tint = if (active) palette.accentText else palette.inkSoft, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = label,
                    color = if (active) palette.accentText else palette.ink,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun OneHandedSideRail(
    isOnLeft: Boolean,
    heightDp: Float,
    onFlipSide: () -> Unit,
    onExpandFull: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Column(
        modifier = Modifier
            .width(38.dp)
            .height(heightDp.dp)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(palette.glassFillStrong)
                .border(0.8.dp, palette.glassBorder, CircleShape)
                .clickable(onClick = onExpandFull),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.OpenInFull, "На всю ширину", tint = palette.inkSoft, modifier = Modifier.size(16.dp))
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(palette.glassFillStrong)
                .border(0.8.dp, palette.glassBorder, CircleShape)
                .clickable(onClick = onFlipSide),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (isOnLeft) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                "Сменить сторону",
                tint = palette.accentText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
