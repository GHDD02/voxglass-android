package com.voxglass.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.ParagraphBlock
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.buildParagraphs
import com.voxglass.app.data.formatDuration
import com.voxglass.app.ui.theme.LocalGlassPalette

@Composable
fun ReadingToolbar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    matchCount: Int,
    activeMatchIndex: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    fontSizeSp: Int,
    onCycleFontSize: () -> Unit,
    showTimestamps: Boolean,
    onToggleTimestamps: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    var searchExpanded by remember { mutableStateOf(searchQuery.isNotEmpty()) }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (searchExpanded) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "Поиск",
                    tint = palette.inkMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text("Найти в тексте...", color = palette.inkMuted, fontSize = 12.sp)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = palette.ink, fontSize = 12.sp),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Text(
                        text = if (matchCount == 0) "0" else "${activeMatchIndex + 1}/$matchCount",
                        color = palette.accentText,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    IconButton(onClick = onPrevMatch, modifier = Modifier.size(26.dp)) {
                        Icon(
                            Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Предыдущее совпадение",
                            tint = palette.inkSoft,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = onNextMatch, modifier = Modifier.size(26.dp)) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Следующее совпадение",
                            tint = palette.inkSoft,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        onSearchQueryChange("")
                        searchExpanded = false
                    },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Закрыть поиск",
                        tint = palette.inkMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        } else {
            GlassPill(
                selected = false,
                onClick = { searchExpanded = true }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = "Поиск",
                        tint = palette.inkSoft,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("Поиск", color = palette.inkSoft, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.weight(1f))
        }

        GlassPill(
            selected = false,
            onClick = onCycleFontSize
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.FormatSize,
                    contentDescription = "Размер шрифта",
                    tint = palette.inkSoft,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text("${fontSizeSp}", color = palette.inkSoft, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        GlassPill(
            selected = showTimestamps,
            onClick = onToggleTimestamps
        ) {
            Icon(
                Icons.Rounded.Schedule,
                contentDescription = "Таймкоды абзацев",
                tint = if (showTimestamps) palette.accentText else palette.inkSoft,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
fun TranscriptList(
    words: List<TranscriptWord>,
    openPartial: List<TranscriptWord>,
    tailPartial: List<TranscriptWord>,
    bookmarks: List<Bookmark>,
    listState: LazyListState,
    fontSizeSp: Int,
    showTimestamps: Boolean,
    searchQuery: String,
    activeMatchWordIndex: Int?,
    activePlaybackWordIndex: Int?,
    selectedWordIndex: Int?,
    autoScrollToEnd: Boolean,
    onWordTap: (Int) -> Unit,
    onScrollToLatest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val paragraphs = remember(words) { buildParagraphs(words) }
    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase() }
    val bookmarkedIndices = remember(bookmarks) {
        bookmarks.mapNotNull { it.wordIndex.takeIf { idx -> idx >= 0 } }.toSet()
    }

    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 1
        }
    }

    LaunchedEffect(words.size, openPartial.size, autoScrollToEnd) {
        if (autoScrollToEnd && isAtBottom) {
            val count = paragraphs.size + if (openPartial.isNotEmpty() || tailPartial.isNotEmpty()) 1 else 0
            if (count > 0) {
                runCatching { listState.animateScrollToItem(count - 1) }
            }
        }
    }

    LaunchedEffect(activeMatchWordIndex, paragraphs) {
        val targetWord = activeMatchWordIndex ?: return@LaunchedEffect
        val paraIdx = paragraphs.indexOfFirst { block ->
            targetWord in block.startWordIndex..block.endWordIndex
        }
        if (paraIdx >= 0) {
            runCatching { listState.animateScrollToItem(paraIdx) }
        }
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(
                items = paragraphs,
                key = { idx, block -> "${idx}_${block.startWordIndex}" }
            ) { _, block ->
                ParagraphView(
                    block = block,
                    fontSizeSp = fontSizeSp,
                    showTimestamps = showTimestamps,
                    query = normalizedQuery,
                    activeMatchWordIndex = activeMatchWordIndex,
                    activePlaybackWordIndex = activePlaybackWordIndex,
                    selectedWordIndex = selectedWordIndex,
                    bookmarkedIndices = bookmarkedIndices,
                    onWordTap = onWordTap
                )
            }

            if (openPartial.isNotEmpty() || tailPartial.isNotEmpty()) {
                item(key = "live_partial_tail") {
                    val partialText = remember(openPartial, tailPartial, palette) {
                        buildAnnotatedString {
                            openPartial.forEachIndexed { idx, w ->
                                if (idx > 0 && !w.join) append(' ')
                                val start = length
                                append(w.text)
                                addStyle(SpanStyle(color = palette.inkSoft), start, length)
                            }
                            if (openPartial.isNotEmpty() && tailPartial.isNotEmpty() && !tailPartial.first().join) {
                                append(' ')
                            }
                            tailPartial.forEachIndexed { idx, w ->
                                if (idx > 0 && !w.join) append(' ')
                                val start = length
                                append(w.text)
                                addStyle(SpanStyle(color = palette.inkTail), start, length)
                            }
                        }
                    }
                    Text(
                        text = partialText,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.48f).sp,
                        color = palette.inkTail
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = autoScrollToEnd && !isAtBottom && paragraphs.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
        ) {
            GlassPill(
                selected = true,
                onClick = onScrollToLatest,
                selectedColor = palette.sheetBg
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.ArrowDownward,
                        contentDescription = null,
                        tint = palette.accentText,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("К новому", color = palette.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ParagraphView(
    block: ParagraphBlock,
    fontSizeSp: Int,
    showTimestamps: Boolean,
    query: String,
    activeMatchWordIndex: Int?,
    activePlaybackWordIndex: Int?,
    selectedWordIndex: Int?,
    bookmarkedIndices: Set<Int>,
    onWordTap: (Int) -> Unit
) {
    val palette = LocalGlassPalette.current
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val annotated: AnnotatedString = remember(
        block,
        query,
        activeMatchWordIndex,
        activePlaybackWordIndex,
        selectedWordIndex,
        bookmarkedIndices,
        palette
    ) {
        buildAnnotatedString {
            block.words.forEachIndexed { localIdx, iw ->
                if (localIdx > 0 && !iw.word.join) {
                    append(' ')
                }
                val start = length
                val txt = iw.word.text
                append(txt)
                val end = length

                val isSelected = selectedWordIndex == iw.index
                val isPlaying = activePlaybackWordIndex == iw.index
                val isActiveMatch = activeMatchWordIndex == iw.index
                val isMatch = query.isNotEmpty() && txt.lowercase().contains(query)
                val isBookmarked = iw.index in bookmarkedIndices

                val bg = when {
                    isSelected -> palette.accentSoft
                    isActiveMatch -> palette.amberSoft
                    isPlaying -> palette.wordHighlightBg
                    isMatch -> palette.accentSoft
                    else -> Color.Transparent
                }
                val fg = when {
                    isActiveMatch -> palette.amberText
                    isSelected || isPlaying -> palette.accentText
                    isBookmarked -> palette.starColor
                    else -> palette.ink
                }
                val weight = if (isSelected || isPlaying || isActiveMatch || isBookmarked) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                }
                addStyle(
                    SpanStyle(
                        color = fg,
                        background = bg,
                        fontWeight = weight
                    ),
                    start,
                    end
                )
                addStringAnnotation(
                    tag = "word",
                    annotation = iw.index.toString(),
                    start = start,
                    end = end
                )
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (showTimestamps) {
            Text(
                text = formatDuration(block.startSec),
                color = palette.accentText.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onWordTap(block.startWordIndex) }
                    .padding(bottom = 3.dp)
            )
        }
        Text(
            text = annotated,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.48f).sp,
            color = palette.ink,
            onTextLayout = { layoutResult = it },
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(annotated) {
                    detectTapGestures { offset ->
                        val layout = layoutResult ?: return@detectTapGestures
                        val pos = layout.getOffsetForPosition(offset)
                        annotated.getStringAnnotations("word", pos, pos)
                            .firstOrNull()
                            ?.item
                            ?.toIntOrNull()
                            ?.let(onWordTap)
                    }
                }
        )
    }
}

fun findMatchWordIndices(words: List<TranscriptWord>, query: String): List<Int> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    return words.mapIndexedNotNull { idx, w ->
        if (w.text != "\n" && w.text != "\n\n" && w.text.lowercase().contains(q)) idx else null
    }
}
