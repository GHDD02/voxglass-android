package com.voxglass.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxglass.app.data.ExportFormat
import com.voxglass.app.data.ExportFormatter
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.engine.ModelInstallState
import com.voxglass.app.ime.VoxGlassImeService
import com.voxglass.app.overlay.OverlayService
import com.voxglass.app.ui.MainViewModel
import com.voxglass.app.ui.components.AppTab
import com.voxglass.app.ui.components.AuroraGlassBackground
import com.voxglass.app.ui.components.GlassBottomNav
import com.voxglass.app.ui.components.ModelInstallScreen
import com.voxglass.app.ui.dialogs.ExportSheet
import com.voxglass.app.ui.dialogs.HotwordsSheet
import com.voxglass.app.ui.dialogs.QualitySettingsSheet
import com.voxglass.app.ui.screens.FilesScreen
import com.voxglass.app.ui.screens.HistoryScreen
import com.voxglass.app.ui.screens.KeyboardSettingsScreen
import com.voxglass.app.ui.screens.StreamScreen
import com.voxglass.app.ui.screens.readImeSystemStatus
import com.voxglass.app.ui.theme.VoxGlassTheme
import java.io.File

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        (application as VoxGlassApplication).liveSessionController.ensureModelsReady()
        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }
            var pendingExportContent by remember { mutableStateOf<Pair<String, ExportFormat>?>(null) }
            val imeStatus = remember(state.selectedTab, state.showKeyboardSettings) {
                readImeSystemStatus(this@MainActivity)
            }

            BackHandler(enabled = state.showKeyboardSettings) {
                viewModel.closeKeyboardSettings()
            }

            LaunchedEffect(state.isDarkTheme) {
                val style = if (state.isDarkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            val overlayPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    OverlayService.start(this@MainActivity, openSubtitles = true)
                    viewModel.showToast("Плавающий режим запущен")
                } else {
                    viewModel.showToast("Нужно разрешение «Поверх других окон»")
                }
            }

            fun toggleOverlayMode() {
                if (state.overlayRunning) {
                    OverlayService.stop(this@MainActivity)
                    viewModel.showToast("Плавающий режим скрыт")
                    return
                }
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    OverlayService.start(this@MainActivity, openSubtitles = true)
                    viewModel.showToast("Плавающий режим запущен")
                } else {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    overlayPermissionLauncher.launch(intent)
                }
            }

            val mediaProjectionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    viewModel.startSystemRecording(this@MainActivity, result.resultCode, result.data!!)
                } else {
                    viewModel.showToast("Захват системного звука отменён")
                }
            }

            fun requestSystemCapture() {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    viewModel.showToast("Захват системного звука требует Android 10+")
                    return
                }
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
            }

            val permissionsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { grants ->
                val audioOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (!audioOk) {
                    viewModel.showToast("Нужно разрешение на доступ к микрофону")
                } else if (state.selectedSource == TranscriptSource.SYSTEM) {
                    requestSystemCapture()
                } else {
                    viewModel.startMicRecording(this@MainActivity)
                }
            }

            fun triggerStartRecording() {
                val needed = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    needed.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (needed.isNotEmpty()) {
                    permissionsLauncher.launch(needed.toTypedArray())
                } else if (state.selectedSource == TranscriptSource.SYSTEM) {
                    requestSystemCapture()
                } else {
                    viewModel.startMicRecording(this@MainActivity)
                }
            }

            val openFileLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    viewModel.handleIncomingFile(uri)
                }
            }

            val saveDocumentLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                val payload = pendingExportContent ?: return@rememberLauncherForActivityResult
                pendingExportContent = null
                val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
                if (uri != null) {
                    runCatching {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.first.toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        viewModel.showToast("Файл сохранён (.${payload.second.extension})")
                    }.onFailure {
                        viewModel.showToast("Не удалось сохранить файл")
                    }
                }
            }

            LaunchedEffect(Unit) {
                viewModel.messages.collect { msg ->
                    val res = snackbarHostState.showSnackbar(
                        message = msg.message,
                        actionLabel = if (msg.undoRecord != null) "Вернуть" else null,
                        duration = SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed && msg.undoRecord != null) {
                        viewModel.restoreRecord(msg.undoRecord)
                    }
                }
            }

            VoxGlassTheme(darkTheme = state.isDarkTheme) {
                AuroraGlassBackground(isRecording = state.isRecording && !state.isPaused) {
                    if (!state.engineReady && !state.showKeyboardSettings) {
                        val installProgress = when (val m = state.modelState) {
                            is ModelInstallState.Installing -> m.progress
                            is ModelInstallState.Ready -> 0.96f
                            else -> 0.08f
                        }
                        val installLabel = when (val m = state.modelState) {
                            is ModelInstallState.Installing -> m.label
                            is ModelInstallState.Ready -> "Загрузка движка TinyASR…"
                            is ModelInstallState.Error -> m.message
                            ModelInstallState.Idle -> "Подготовка моделей RU / EN…"
                        }
                        ModelInstallScreen(
                            progress = installProgress,
                            statusLabel = installLabel,
                            errorMessage = state.engineError ?: (state.modelState as? ModelInstallState.Error)?.message,
                            onRetry = viewModel::bootstrapModels
                        )
                    } else {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) }
                        ) { innerPadding ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .navigationBarsPadding()
                                    .padding(innerPadding)
                            ) {
                                if (state.showKeyboardSettings) {
                                    KeyboardSettingsScreen(
                                        settings = state.keyboardSettings,
                                        clipboardCount = state.clipboardCount,
                                        hotwordsCount = state.contextProfile.activeRuleCount(),
                                        isDarkTheme = state.isDarkTheme,
                                        onToggleAppTheme = viewModel::toggleTheme,
                                        onUpdateSettings = viewModel::updateKeyboardSettings,
                                        onOpenHotwords = viewModel::openHotwordsSheet,
                                        onOpenQualitySettings = viewModel::openQualitySheet,
                                        onClearClipboard = viewModel::clearClipboardHistory,
                                        onClearUserDictionary = viewModel::clearUserDictionary,
                                        onBack = viewModel::closeKeyboardSettings
                                    )
                                } else {
                                    Box(modifier = Modifier.weight(1f)) {
                                        when (state.selectedTab) {
                                            AppTab.STREAM -> StreamScreen(
                                                isDarkTheme = state.isDarkTheme,
                                                onToggleTheme = viewModel::toggleTheme,
                                                overlayRunning = state.overlayRunning,
                                                onToggleOverlay = ::toggleOverlayMode,
                                                highQualityBeam = state.settings.highQualityBeam,
                                                dspEnabled = state.settings.dspEnabled,
                                                onOpenQualitySettings = viewModel::openQualitySheet,
                                                hotwordsCount = state.contextProfile.activeRuleCount(),
                                                onOpenHotwords = viewModel::openHotwordsSheet,
                                                selectedSource = state.selectedSource,
                                                onSelectSource = viewModel::selectSource,
                                                selectedLangMode = state.selectedLangMode,
                                                onSelectLangMode = viewModel::selectLangMode,
                                                detectedLang = state.liveDetectedLang,
                                                isRecording = state.isRecording,
                                                isPaused = state.isPaused,
                                                isDetectingLang = state.isDetectingLang,
                                                elapsedSec = state.liveElapsedSec,
                                                waveform = state.liveWaveform,
                                                words = state.liveWords,
                                                openPartial = state.liveOpenPartial,
                                                tailPartial = state.liveTailPartial,
                                                bookmarks = state.liveBookmarks,
                                                fontSizeSp = state.fontSizeSp,
                                                onCycleFontSize = viewModel::cycleFontSize,
                                                showTimestamps = state.showTimestamps,
                                                onToggleTimestamps = viewModel::toggleTimestamps,
                                                rejectionBanner = state.liveRejection,
                                                onDismissRejection = viewModel::dismissLiveRejection,
                                                onStartRecording = ::triggerStartRecording,
                                                onTogglePause = { viewModel.togglePauseRecording(this@MainActivity) },
                                                onFinishRecording = { viewModel.finishRecording(this@MainActivity) },
                                                onDiscardRecording = { viewModel.discardRecording(this@MainActivity) },
                                                onAddBookmarkNow = viewModel::addBookmarkNow,
                                                onBookmarkWord = viewModel::bookmarkLiveWord,
                                                onEditWord = viewModel::editLiveWord,
                                                onCopy = {
                                                    copyToClipboard(viewModel.getLivePlainText())
                                                    viewModel.showToast("Текст скопирован")
                                                },
                                                onExport = {
                                                    viewModel.openExportSheet(viewModel.buildLiveExportRecord())
                                                }
                                            )

                                            AppTab.FILES -> FilesScreen(
                                                selectedLangMode = state.selectedLangMode,
                                                onSelectLangMode = viewModel::selectLangMode,
                                                isProcessing = state.fileProcessing,
                                                processingProgress = state.fileProgress,
                                                processingStage = state.fileStage,
                                                activeRecord = state.activeFileRecord,
                                                activeAudioUri = state.activeFileUri,
                                                rejectionBanner = state.fileRejection,
                                                onDismissRejection = viewModel::dismissFileRejection,
                                                fontSizeSp = state.fontSizeSp,
                                                onCycleFontSize = viewModel::cycleFontSize,
                                                showTimestamps = state.showTimestamps,
                                                onToggleTimestamps = viewModel::toggleTimestamps,
                                                onPickFile = {
                                                    openFileLauncher.launch(
                                                        arrayOf("audio/*", "application/ogg", "video/mp4", "video/webm")
                                                    )
                                                },
                                                onCancelProcessing = viewModel::cancelFileProcessing,
                                                onCopy = {
                                                    copyToClipboard(viewModel.getActiveFilePlainText())
                                                    viewModel.showToast("Текст скопирован")
                                                },
                                                onExport = {
                                                    viewModel.openExportSheet(state.activeFileRecord)
                                                }
                                            )

                                            AppTab.HISTORY -> HistoryScreen(
                                                records = state.historyRecords,
                                                searchQuery = state.historyQuery,
                                                onSearchQueryChange = viewModel::setHistoryQuery,
                                                selectedFilter = state.historyFilter,
                                                onSelectFilter = viewModel::setHistoryFilter,
                                                onOpenRecord = viewModel::openHistoryRecord,
                                                onToggleFavorite = viewModel::toggleFavorite,
                                                onRenameRecord = viewModel::renameRecord,
                                                onDeleteRecord = viewModel::deleteRecord,
                                                keyboardActive = imeStatus.isSelected,
                                                onOpenKeyboardSettings = viewModel::openKeyboardSettings
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                        GlassBottomNav(
                                            selectedTab = state.selectedTab,
                                            onSelect = viewModel::selectTab
                                        )
                                    }
                                }
                            }
                        }

                        if (state.showHotwordsSheet) {
                            HotwordsSheet(
                                profile = state.contextProfile,
                                onUpdateTitle = viewModel::setContextTitle,
                                onUpdateDescription = viewModel::setContextDescription,
                                onAddHotword = viewModel::addHotword,
                                onRemoveHotword = viewModel::removeHotword,
                                onClearHotwords = viewModel::clearHotwords,
                                onAddAutoReplace = viewModel::addAutoReplace,
                                onRemoveAutoReplace = viewModel::removeAutoReplace,
                                onClearAutoReplaces = viewModel::clearAutoReplaces,
                                onDismiss = viewModel::closeHotwordsSheet
                            )
                        }

                        if (state.showQualitySheet) {
                            QualitySettingsSheet(
                                settings = state.settings,
                                overlayRunning = state.overlayRunning,
                                onUpdateSettings = viewModel::updateSettings,
                                onToggleOverlay = ::toggleOverlayMode,
                                onDismiss = viewModel::closeQualitySheet
                            )
                        }

                        state.exportRecord?.let { rec ->
                            ExportSheet(
                                record = rec,
                                onDismiss = viewModel::closeExportSheet,
                                onCopy = { content ->
                                    copyToClipboard(content)
                                    viewModel.closeExportSheet()
                                    viewModel.showToast("Экспорт скопирован")
                                },
                                onShare = { content, format ->
                                    shareExportFile(rec.title, content, format)
                                    viewModel.closeExportSheet()
                                },
                                onSave = { content, format ->
                                    pendingExportContent = content to format
                                    val name = ExportFormatter.buildSafeFileName(rec.title, format)
                                    viewModel.closeExportSheet()
                                    val createIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                        addCategory(Intent.CATEGORY_OPENABLE)
                                        type = format.mimeType
                                        putExtra(Intent.EXTRA_TITLE, name)
                                    }
                                    saveDocumentLauncher.launch(createIntent)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as VoxGlassApplication).liveSessionController.setMainActivityVisible(true)
    }

    override fun onStop() {
        (application as VoxGlassApplication).liveSessionController.setMainActivityVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            VoxGlassImeService.ACTION_OPEN_KEYBOARD_SETTINGS -> {
                viewModel.openKeyboardSettings()
            }
            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    viewModel.handleIncomingFile(uri)
                }
            }
        }
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("VoxGlass", text))
    }

    private fun shareExportFile(title: String, content: String, format: ExportFormat) {
        runCatching {
            val exportDir = File(cacheDir, "exports").apply { mkdirs() }
            val file = File(exportDir, ExportFormatter.buildSafeFileName(title, format))
            file.writeText(content, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Поделиться расшифровкой"))
        }.onFailure {
            viewModel.showToast("Не удалось подготовить файл для отправки")
        }
    }
}
