package com.voxglass.app.ui.screens

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptRecord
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun FilesScreen(
    selectedLangMode: LanguageMode,
    onSelectLangMode: (LanguageMode) -> Unit,
    isProcessing: Boolean,
    processingProgress: Float,
    processingStage: String,
    activeRecord: TranscriptRecord?,
    activeAudioUri: String?,
    rejectionBanner: RejectionBannerState?,
    onDismissRejection: () -> Unit,
    fontSizeSp: Int,
    onCycleFontSize: () -> Unit,
    showTimestamps: Boolean,
    onToggleTimestamps: () -> Unit,
    onPickFile: () -> Unit,
    onCancelProcessing: () -> Unit,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playerReady by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var playbackPosSec by remember { mutableFloatStateOf(0f) }
    var playbackDurationSec by remember { mutableFloatStateOf(0f) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    val playableUri = activeAudioUri ?: activeRecord?.audioPath

    DisposableEffect(playableUri) {
        var disposed = false
        var mp: MediaPlayer? = null
        playerReady = false
        isPlaying = false
        playbackPosSec = 0f
        if (!playableUri.isNullOrBlank()) {
            mp = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    val uri = if (playableUri.startsWith("content://") || playableUri.startsWith("file://")) {
                        Uri.parse(playableUri)
                    } else {
                        Uri.fromFile(java.io.File(playableUri))
                    }
                    setDataSource(context, uri)
                    setOnPreparedListener { prepared ->
                        if (!disposed) {
                            playbackDurationSec = (prepared.duration / 1000f).coerceAtLeast(0f)
                            player = prepared
                            playerReady = true
                        }
                    }
                    setOnErrorListener { _, _, _ ->
                        if (!disposed) {
                            playerReady = false
                            isPlaying = false
                        }
                        true
                    }
                    setOnCompletionListener {
                        if (!disposed) {
                            isPlaying = false
                            playbackPosSec = 0f
                        }
                    }
                    prepareAsync()
                }
            }.getOrNull()
        }

        onDispose {
            disposed = true
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            player = null
            playerReady = false
            isPlaying = false
        }
    }

    LaunchedEffect(isPlaying, player, playerReady) {
        while (isPlaying && player != null && playerReady) {
            playbackPosSec = ((player?.currentPosition ?: 0) / 1000f).coerceAtLeast(0f)
            delay(80L)
        }
    }

    fun seekToSec(sec: Float) {
        val mp = player ?: return
        val clampedMs = (sec.coerceIn(0f, playbackDurationSec.coerceAtLeast(0.1f)) * 1000f).toLong()
        runCatching {
            mp.seekTo(clampedMs, MediaPlayer.SEEK_CLOSEST)
            playbackPosSec = clampedMs / 1000f
        }
    }

    fun applySpeed(next: Float) {
        playbackSpeed = next
        val mp = player ?: return
        runCatching {
            mp.playbackParams = PlaybackParams().setSpeed(next)
            if (!isPlaying) mp.pause()
        }
    }

    val words = activeRecord?.words.orEmpty()
    val matchIndices = remember(words, searchQuery) { findMatchWordIndices(words, searchQuery) }
    val activeMatchWordIdx = matchIndices.getOrNull(activeMatchIdx)
    val matchTimesSec = remember(matchIndices, words) {
        matchIndices.mapNotNull { words.getOrNull(it)?.start }
    }
    val activePlayingWordIdx = remember(words, playbackPosSec, isPlaying) {
        if (words.isEmpty() || (!isPlaying && playbackPosSec <= 0f)) null
        else words.indexOfFirst { it.text != "\n" && it.text != "\n\n" && playbackPosSec in it.start..it.end }
            .takeIf { it >= 0 }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Файлы",
                    color = palette.ink,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "MP3, WAV, OGG/Opus, M4A, FLAC, MP4, WebM",
                    color = palette.inkMuted,
                    fontSize = 11.sp
                )
            }
            GlassPill(
                selected = false,
                onClick = {
                    if (!isProcessing) {
                        val next = when (selectedLangMode) {
                            LanguageMode.AUTO -> LanguageMode.RU
                            LanguageMode.RU -> LanguageMode.EN
                            LanguageMode.EN -> LanguageMode.AUTO
                        }
                        onSelectLangMode(next)
                    }
                }
            ) {
                Text(selectedLangMode.label, color = palette.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Import & Progress Card
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            contentPadding = 14.dp
        ) {
            if (isProcessing) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(processingStage, color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        IconButton(onClick = onCancelProcessing, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, "Отменить", tint = palette.coralText, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { processingProgress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = palette.accent,
                        trackColor = palette.glassInset,
                        strokeCap = StrokeCap.Round
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${(processingProgress * 100).toInt()}% · MediaCodec + TinyASR",
                        color = palette.inkMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeRecord?.title ?: "Выберите аудио или видео",
                            color = palette.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (activeRecord != null) {
                                "${activeRecord.language.uppercase()} · ${formatDuration(activeRecord.durationSec)} · ${activeRecord.wordCount} сл."
                            } else {
                                "Также работает «Поделиться» из Telegram"
                            },
                            color = palette.inkMuted,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = onPickFile,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.accentInk
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Открыть", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Synchronized Player (when playable audio exists)
        if (player != null && !isProcessing) {
            val totalDur = maxOf(playbackDurationSec, activeRecord?.durationSec ?: 0f, 0.1f)
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = 12.dp
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WaveformCanvas(
                        amplitudes = activeRecord?.waveform.orEmpty(),
                        progress = (playbackPosSec / totalDur).coerceIn(0f, 1f),
                        durationSec = totalDur,
                        bookmarkTimesSec = activeRecord?.bookmarks?.map { it.timeSec }.orEmpty(),
                        matchTimesSec = matchTimesSec,
                        isRecording = false,
                        isPaused = false,
                        onSeek = ::seekToSec,
                        height = 42.dp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${formatDuration(playbackPosSec)} / ${formatDuration(totalDur)}",
                            color = palette.inkMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { seekToSec(playbackPosSec - 5f) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Replay5, "-5 сек", tint = palette.inkSoft)
                            }
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent)
                                    .clickable {
                                        val mp = player ?: return@clickable
                                        if (isPlaying) {
                                            mp.pause()
                                            isPlaying = false
                                        } else {
                                            runCatching {
                                                mp.playbackParams = PlaybackParams().setSpeed(playbackSpeed)
                                            }
                                            mp.start()
                                            isPlaying = true
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Пауза" else "Играть",
                                    tint = palette.accentInk
                                )
                            }
                            IconButton(onClick = { seekToSec(playbackPosSec + 5f) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Forward5, "+5 сек", tint = palette.inkSoft)
                            }
                        }
                        GlassPill(
                            selected = playbackSpeed > 1f,
                            onClick = {
                                val next = when (playbackSpeed) {
                                    1.0f -> 1.25f
                                    1.25f -> 1.5f
                                    1.5f -> 2.0f
                                    else -> 1.0f
                                }
                                applySpeed(next)
                            }
                        ) {
                            Text(
                                text = "${playbackSpeed}×".replace(".0×", "×"),
                                color = palette.accentText,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // Transcript Output Card
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(24.dp),
            contentPadding = 14.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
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
                    }
                }
                Spacer(Modifier.height(6.dp))

                when {
                    rejectionBanner != null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            RejectionNoticeCard(
                                isNoSpeech = rejectionBanner.isNoSpeech,
                                detectedLang = rejectionBanner.detectedLang,
                                onDismiss = onDismissRejection
                            )
                        }
                    }

                    words.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Импортируйте аудиофайл, чтобы получить расшифровку с кликабельными таймкодами слов.",
                                color = palette.inkMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }

                    else -> {
                        TranscriptList(
                            words = words,
                            openPartial = emptyList(),
                            tailPartial = emptyList(),
                            bookmarks = activeRecord?.bookmarks.orEmpty(),
                            listState = listState,
                            fontSizeSp = fontSizeSp,
                            showTimestamps = showTimestamps,
                            searchQuery = searchQuery,
                            activeMatchWordIndex = activeMatchWordIdx,
                            activePlaybackWordIndex = activePlayingWordIdx,
                            selectedWordIndex = null,
                            autoScrollToEnd = isProcessing,
                            onWordTap = { idx ->
                                words.getOrNull(idx)?.let { w -> seekToSec(w.start) }
                            },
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
        }

        // Bottom actions bar for active file
        if (words.isNotEmpty() && !isProcessing) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCopy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.glassFillStrong,
                        contentColor = palette.ink
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Копировать", fontSize = 13.sp)
                }
                Button(
                    onClick = onExport,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.accentInk
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.IosShare, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Экспорт", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
