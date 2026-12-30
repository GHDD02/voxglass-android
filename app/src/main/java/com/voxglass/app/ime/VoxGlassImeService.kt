package com.voxglass.app.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.voxglass.app.MainActivity
import com.voxglass.app.VoxGlassApplication
import com.voxglass.app.engine.VoiceInputArbiter
import com.voxglass.app.ui.theme.VoxGlassTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Full-featured standalone VoxGlass Keyboard (RU/EN only, 100% offline, Style 1 Arctic Frosted Glass).
 * Combines a hardware-accelerated native Canvas keyboard with Compose glass toolbar, animated voice
 * stage (hold-spacebar or mic tap), Unicode 16.0 EmojiPickerView, clipboard history, and text D-pad.
 */
class VoxGlassImeService : InputMethodService(), KeyboardCanvasView.Listener {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var app: VoxGlassApplication
    private lateinit var lifecycleOwner: ImeLifecycleOwner
    private lateinit var clipboardManager: ClipboardManager

    private var rootFrame: FrameLayout? = null
    private var contentColumn: LinearLayout? = null
    private var toolbarView: ComposeView? = null
    private var bodyRow: LinearLayout? = null
    private var keysContainer: FrameLayout? = null
    private var keyboardCanvas: KeyboardCanvasView? = null
    private var popupOverlay: KeyPopupOverlayView? = null
    private var panelOverlayView: ComposeView? = null
    private var leftRailView: ComposeView? = null
    private var rightRailView: ComposeView? = null

    private val currentLanguage = mutableStateOf(KeyboardLanguage.RU)
    private val currentPage = mutableStateOf(KeyboardPage.LETTERS)
    private val shiftState = mutableStateOf(ShiftState.OFF)
    private val activePanel = mutableStateOf(ImeActivePanel.KEYS)
    private val enterAction = mutableStateOf(EnterAction.RETURN)
    private val suggestions = mutableStateOf<List<SuggestionItem>>(emptyList())
    private val undoDeletedWord = mutableStateOf<String?>(null)
    private val selectingMode = mutableStateOf(false)
    private val quickPasteClip = mutableStateOf<ClipboardEntry?>(null)
    private val isDarkState = mutableStateOf(true)
    private val geometryState = mutableStateOf(
        KeyboardGeometry.compute(true, KeyboardHeightPreset.STANDARD, false)
    )
    private val panelWidthDpState = mutableStateOf(411f)

    private var isPasswordField = false
    private var isUrlField = false
    private var isEmailField = false
    private var isSpecialNoCapField = false
    private var currentWord = ""
    private var voiceStartedByHold = false
    private var pendingSendAfterVoice = false

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureLatestClipIfAllowed()
    }

    private fun attachLifecycleOwners(rootView: View? = rootFrame) {
        window?.window?.decorView?.let { decor ->
            lifecycleOwner.attachTo(decor)
            decor.findViewById<View>(android.R.id.content)?.let { content ->
                lifecycleOwner.attachTo(content)
            }
        }
        rootView?.let { lifecycleOwner.attachTo(it) }
    }

    override fun onCreate() {
        super.onCreate()
        app = application as VoxGlassApplication
        lifecycleOwner = ImeLifecycleOwner()
        attachLifecycleOwners()
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(clipListener)

        currentLanguage.value = KeyboardLanguage.fromCode(app.keyboardSettingsStore.settings.value.lastActiveLanguage)
        serviceScope.launch(Dispatchers.IO) {
            app.imeDictionaryEngine.loadFromAssets(this@VoxGlassImeService)
            app.emojiCatalog.loadFromAssets(this@VoxGlassImeService)
        }
        serviceScope.launch {
            app.keyboardSettingsStore.settings.collect { s ->
                val targetLang = KeyboardLanguage.fromCode(s.lastActiveLanguage)
                if (currentLanguage.value != targetLang) {
                    currentLanguage.value = targetLang
                }
                syncThemeAndCanvas()
            }
        }
    }

    override fun onCreateInputView(): View {
        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        attachLifecycleOwners(root)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val toolbar = ComposeView(this).apply {
            setContent {
                val dark by isDarkState
                val lang by currentLanguage
                val panel by activePanel
                val suggs by suggestions
                val kbSettings by app.keyboardSettingsStore.settings.collectAsState()
                val undo by undoDeletedWord
                val paste by quickPasteClip
                val geom by geometryState
                VoxGlassTheme(darkTheme = dark) {
                    ImeTopToolbar(
                        language = lang,
                        activePanel = panel,
                        suggestions = suggs,
                        showSuggestionsBar = kbSettings.showSuggestions && !isPasswordField && suggs.isNotEmpty(),
                        undoWordLabel = undo,
                        quickPasteEntry = paste,
                        heightDp = geom.toolbarHeightDp,
                        onOpenEmoji = {
                            undoDeletedWord.value = null
                            activePanel.value = ImeActivePanel.EMOJI
                            syncBodyVisibility()
                        },
                        onOpenClipboard = {
                            undoDeletedWord.value = null
                            activePanel.value = ImeActivePanel.CLIPBOARD
                            syncBodyVisibility()
                        },
                        onToggleLanguage = { onLangSwitch() },
                        onOpenTextEdit = {
                            undoDeletedWord.value = null
                            activePanel.value = ImeActivePanel.TEXT_EDIT
                            syncBodyVisibility()
                        },
                        onOpenSettings = { openKeyboardSettingsInApp() },
                        onStartVoiceTap = { startVoiceDictation(isLocked = true, fromHold = false) },
                        onPickSuggestion = { item -> applySuggestion(item) },
                        onUndoWordDelete = { undoLastDeletedWord() },
                        onQuickPaste = { entry ->
                            commitTextSafely(entry.text)
                            quickPasteClip.value = null
                            refreshWordAndSuggestions()
                        },
                        onClosePanelToKeys = {
                            activePanel.value = ImeActivePanel.KEYS
                            syncBodyVisibility()
                        }
                    )
                }
            }
        }
        col.addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val bRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val leftRail = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                val dark by isDarkState
                val geom by geometryState
                VoxGlassTheme(darkTheme = dark) {
                    OneHandedSideRail(
                        isOnLeft = true,
                        heightDp = geom.keysAreaHeightDp,
                        onFlipSide = { app.keyboardSettingsStore.update { it.copy(oneHandedMode = OneHandedMode.RIGHT) } },
                        onExpandFull = { app.keyboardSettingsStore.update { it.copy(oneHandedMode = OneHandedMode.OFF) } }
                    )
                }
            }
        }
        val rightRail = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                val dark by isDarkState
                val geom by geometryState
                VoxGlassTheme(darkTheme = dark) {
                    OneHandedSideRail(
                        isOnLeft = false,
                        heightDp = geom.keysAreaHeightDp,
                        onFlipSide = { app.keyboardSettingsStore.update { it.copy(oneHandedMode = OneHandedMode.LEFT) } },
                        onExpandFull = { app.keyboardSettingsStore.update { it.copy(oneHandedMode = OneHandedMode.OFF) } }
                    )
                }
            }
        }

        val keysFrame = FrameLayout(this)
        val canvas = KeyboardCanvasView(this).apply { listener = this@VoxGlassImeService }
        keysFrame.addView(
            canvas,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )

        val panelCompose = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                val dark by isDarkState
                val panel by activePanel
                val geom by geometryState
                val voiceState by app.imeVoiceController.state.collectAsState()
                val clips by app.clipboardHistoryStore.entries.collectAsState()
                val kbSettings by app.keyboardSettingsStore.settings.collectAsState()
                val selecting by selectingMode
                val panelW by panelWidthDpState
                VoxGlassTheme(darkTheme = dark) {
                    Box(modifier = Modifier.width(panelW.dp)) {
                        when (panel) {
                            ImeActivePanel.VOICE -> ImeVoiceStage(
                                state = voiceState,
                                heightDp = geom.keysAreaHeightDp,
                                onPunct = { p -> commitTextSafely(p) },
                                onBackspace = { onBackspaceTap() },
                                onCancel = {
                                    pendingSendAfterVoice = false
                                    app.imeVoiceController.cancel()
                                    activePanel.value = ImeActivePanel.KEYS
                                    syncBodyVisibility()
                                },
                                onStopAndInsert = {
                                    pendingSendAfterVoice = false
                                    app.imeVoiceController.stopAndCommit()
                                },
                                onSend = {
                                    pendingSendAfterVoice = true
                                    app.imeVoiceController.stopAndCommit()
                                },
                                onRequestPermission = { launchMicPermissionRequest() }
                            )

                            ImeActivePanel.EMOJI -> ImeEmojiDrawer(
                                emojiCatalog = app.emojiCatalog,
                                heightDp = geom.keysAreaHeightDp,
                                onInsert = { em -> commitTextSafely(em) },
                                onBackspace = { onBackspaceTap() },
                                onBackToKeys = {
                                    activePanel.value = ImeActivePanel.KEYS
                                    syncBodyVisibility()
                                }
                            )

                            ImeActivePanel.CLIPBOARD -> ImeClipboardPanel(
                                entries = clips,
                                enabled = kbSettings.clipboardEnabled,
                                heightDp = geom.keysAreaHeightDp,
                                onInsert = { text ->
                                    commitTextSafely(text)
                                    activePanel.value = ImeActivePanel.KEYS
                                    syncBodyVisibility()
                                },
                                onTogglePin = { id -> app.clipboardHistoryStore.togglePin(id) },
                                onDelete = { id -> app.clipboardHistoryStore.delete(id) },
                                onClearUnpinned = { app.clipboardHistoryStore.clearUnpinned() },
                                onBackToKeys = {
                                    activePanel.value = ImeActivePanel.KEYS
                                    syncBodyVisibility()
                                }
                            )

                            ImeActivePanel.TEXT_EDIT -> ImeTextEditPanel(
                                selecting = selecting,
                                heightDp = geom.keysAreaHeightDp,
                                onMoveLeft = { sendNavKey(KeyEvent.KEYCODE_DPAD_LEFT) },
                                onMoveRight = { sendNavKey(KeyEvent.KEYCODE_DPAD_RIGHT) },
                                onMoveUp = { sendNavKey(KeyEvent.KEYCODE_DPAD_UP) },
                                onMoveDown = { sendNavKey(KeyEvent.KEYCODE_DPAD_DOWN) },
                                onHome = { sendNavKey(KeyEvent.KEYCODE_MOVE_HOME) },
                                onEnd = { sendNavKey(KeyEvent.KEYCODE_MOVE_END) },
                                onToggleSelect = { selectingMode.value = !selectingMode.value },
                                onSelectAll = { currentInputConnection?.performContextMenuAction(android.R.id.selectAll) },
                                onCopy = { currentInputConnection?.performContextMenuAction(android.R.id.copy) },
                                onPaste = { currentInputConnection?.performContextMenuAction(android.R.id.paste) },
                                onCut = { currentInputConnection?.performContextMenuAction(android.R.id.cut) },
                                onBackToKeys = {
                                    selectingMode.value = false
                                    activePanel.value = ImeActivePanel.KEYS
                                    syncBodyVisibility()
                                }
                            )

                            ImeActivePanel.KEYS -> Unit
                        }
                    }
                }
            }
        }
        keysFrame.addView(
            panelCompose,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )

        bRow.addView(leftRail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bRow.addView(keysFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bRow.addView(rightRail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(bRow)

        val popup = KeyPopupOverlayView(this)
        canvas.popupOverlay = popup

        root.addView(col)
        root.addView(
            popup,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        rootFrame = root
        contentColumn = col
        toolbarView = toolbar
        bodyRow = bRow
        keysContainer = keysFrame
        keyboardCanvas = canvas
        popupOverlay = popup
        panelOverlayView = panelCompose
        leftRailView = leftRail
        rightRailView = rightRail

        syncThemeAndCanvas()
        syncBodyVisibility()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        attachLifecycleOwners()
        lifecycleOwner.onShow()
        inspectEditorInfo(info)
        activePanel.value = ImeActivePanel.KEYS
        undoDeletedWord.value = null
        selectingMode.value = false
        quickPasteClip.value = if (app.keyboardSettingsStore.settings.value.clipboardEnabled && !isPasswordField) {
            app.clipboardHistoryStore.latestQuickPaste()
        } else {
            null
        }
        syncThemeAndCanvas()
        syncBodyVisibility()
        updateAutoCap()
        refreshWordAndSuggestions()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        attachLifecycleOwners()
        lifecycleOwner.onShow()
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (activePanel.value == ImeActivePanel.KEYS) {
            updateAutoCap()
            refreshWordAndSuggestions()
        }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        pendingSendAfterVoice = false
        popupOverlay?.clearAll()
        if (app.imeVoiceController.isActive()) {
            app.imeVoiceController.cancel()
        }
        lifecycleOwner.onHide()
        app.liveSessionController.scheduleIdleModelUnloadIfEligible()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncThemeAndCanvas()
    }

    override fun onDestroy() {
        runCatching { clipboardManager.removePrimaryClipChangedListener(clipListener) }
        app.imeVoiceController.cancel()
        lifecycleOwner.destroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun inspectEditorInfo(info: EditorInfo?) {
        val type = info?.inputType ?: InputType.TYPE_CLASS_TEXT
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION

        isPasswordField = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) || (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        isUrlField = cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI
        isEmailField = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
        isSpecialNoCapField = isPasswordField || isUrlField || isEmailField

        currentPage.value = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> KeyboardPage.NUMPAD
            else -> KeyboardPage.LETTERS
        }

        val imeAction = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        enterAction.value = when (imeAction) {
            EditorInfo.IME_ACTION_SEARCH -> EnterAction.SEARCH
            EditorInfo.IME_ACTION_SEND -> EnterAction.SEND
            EditorInfo.IME_ACTION_DONE -> EnterAction.DONE
            EditorInfo.IME_ACTION_GO -> EnterAction.GO
            EditorInfo.IME_ACTION_NEXT -> EnterAction.NEXT
            EditorInfo.IME_ACTION_PREVIOUS -> EnterAction.PREVIOUS
            else -> EnterAction.RETURN
        }
    }

    private fun resolveDarkTheme(settings: KeyboardSettings): Boolean = when (settings.themeMode) {
        KeyboardThemeMode.DARK -> true
        KeyboardThemeMode.LIGHT -> false
        KeyboardThemeMode.AUTO -> {
            val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            night == Configuration.UI_MODE_NIGHT_YES
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private fun syncThemeAndCanvas() {
        val settings = app.keyboardSettingsStore.settings.value
        val dark = resolveDarkTheme(settings)
        isDarkState.value = dark

        runCatching {
            window?.window?.let { win ->
                @Suppress("DEPRECATION")
                win.navigationBarColor = if (dark) 0xFF06111C.toInt() else 0xFFF3F8FC.toInt()
                WindowCompat.getInsetsController(win, win.decorView).isAppearanceLightNavigationBars = !dark
            }
        }

        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val page = currentPage.value
        val effectiveShowNumbers = settings.showNumberRow && page != KeyboardPage.NUMPAD
        val geom = KeyboardGeometry.compute(
            showNumberRow = effectiveShowNumbers,
            heightPreset = settings.heightPreset,
            isLandscape = isLandscape,
            mainRowCount = 4
        )
        geometryState.value = geom

        rootFrame?.background = null
        contentColumn?.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (dark) {
                intArrayOf(0xF507121E.toInt(), 0xF8091A2B.toInt(), 0xFA06111C.toInt())
            } else {
                intArrayOf(0xF2E2EEF7.toInt(), 0xF6EDF5FC.toInt(), 0xFAF3F8FC.toInt())
            }
        )

        val curShift = shiftState.value
        val curEnter = enterAction.value
        val rows = KeyboardLayouts.buildRows(
            language = currentLanguage.value,
            page = page,
            showNumberRow = effectiveShowNumbers,
            separateYoKey = settings.separateYoKey,
            shiftState = curShift,
            enterAction = curEnter,
            isUrlField = isUrlField,
            isEmailField = isEmailField
        )
        keyboardCanvas?.apply {
            showKeyPopup = settings.showKeyPopup
            hapticEnabled = settings.hapticEnabled
            hapticStrength = settings.hapticStrength
            soundEnabled = settings.soundEnabled
            holdSpaceVoiceEnabled = settings.holdSpaceVoiceEnabled
            spacebarSwipeAction = settings.spacebarSwipeAction
            updateState(rows, geom, curShift, curEnter, dark)
        }
        popupOverlay?.isDarkTheme = dark
        popupOverlay?.overlayHeightPx = (geom.totalHeightDp * resources.displayMetrics.density).roundToInt()

        val screenWdp = resources.configuration.screenWidthDp.coerceAtLeast(280).toFloat()
        val oh = if (isLandscape) OneHandedMode.OFF else settings.oneHandedMode
        val railWdp = if (oh != OneHandedMode.OFF) 38f else 0f
        val panelWdp = (screenWdp - railWdp).coerceAtLeast(240f)
        panelWidthDpState.value = panelWdp
        val panelWpx = (panelWdp * resources.displayMetrics.density).roundToInt()
        keysContainer?.layoutParams = LinearLayout.LayoutParams(panelWpx, LinearLayout.LayoutParams.WRAP_CONTENT)

        leftRailView?.visibility = if (oh == OneHandedMode.RIGHT) View.VISIBLE else View.GONE
        rightRailView?.visibility = if (oh == OneHandedMode.LEFT) View.VISIBLE else View.GONE
    }

    private fun syncBodyVisibility() {
        val showKeys = activePanel.value == ImeActivePanel.KEYS
        val keepTouchAlive = voiceStartedByHold && activePanel.value == ImeActivePanel.VOICE
        keyboardCanvas?.visibility = if (showKeys || keepTouchAlive) View.VISIBLE else View.INVISIBLE
        keyboardCanvas?.alpha = if (showKeys) 1f else 0f
        panelOverlayView?.visibility = if (showKeys) View.GONE else View.VISIBLE
        if (!showKeys) popupOverlay?.clearAll()
    }

    // --- KeyboardCanvasView.Listener ---

    override fun onKeyOutput(text: String) {
        val ic = currentInputConnection ?: return
        val settings = app.keyboardSettingsStore.settings.value
        undoDeletedWord.value = null
        quickPasteClip.value = null

        if (text == " ") {
            val before = ic.getTextBeforeCursor(80, 0) ?: ""
            // Double-space -> period + space
            if (ImeTextSpacing.shouldConvertDoubleSpaceToPeriod(before, settings.doubleSpacePeriod, isSpecialNoCapField)) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                currentWord = ""
                suggestions.value = emptyList()
                updateAutoCap()
                return
            }

            // Conservative auto-correct on word boundary
            if (settings.autoCorrect && !isPasswordField && !isUrlField && !isEmailField && currentWord.length >= 3) {
                val fixed = app.imeDictionaryEngine.autoCorrectCandidate(
                    rawWord = currentWord,
                    language = currentLanguage.value,
                    hotwords = app.hotwordsStore.profile.value.hotwords,
                    userWords = settings.userDictionary,
                    enableWrongLayoutFix = settings.wrongLayoutFix
                )
                if (fixed != null && fixed != currentWord) {
                    ic.deleteSurroundingText(currentWord.length, 0)
                    ic.commitText("$fixed ", 1)
                    currentWord = ""
                    suggestions.value = emptyList()
                    updateAutoCap()
                    return
                }
            }
            if (!isPasswordField && currentWord.length >= 3) {
                app.keyboardSettingsStore.learnUserWord(currentWord)
            }
            ic.commitText(" ", 1)
            currentWord = ""
            suggestions.value = emptyList()
            updateAutoCap()
            return
        }

        // Tighten space before trailing punctuation like , . ! ?
        if (text.length == 1 && ImeTextSpacing.isTightenPunct(text[0])) {
            val before = ic.getTextBeforeCursor(2, 0) ?: ""
            if (before.endsWith(" ")) {
                ic.deleteSurroundingText(1, 0)
            }
        }

        ic.commitText(text, 1)
        if (shiftState.value == ShiftState.ONCE && text.any { it.isLetter() }) {
            shiftState.value = ShiftState.OFF
            syncThemeAndCanvas()
        }
        if (text.length == 1 && ImeTextSpacing.isTightenPunct(text[0])) {
            updateAutoCap()
        }
        refreshWordAndSuggestions()
    }

    override fun onShiftTap() {
        shiftState.value = when (shiftState.value) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE, ShiftState.CAPS_LOCK -> ShiftState.OFF
        }
        syncThemeAndCanvas()
    }

    override fun onShiftDoubleTap() {
        shiftState.value = ShiftState.CAPS_LOCK
        syncThemeAndCanvas()
    }

    override fun onBackspaceTap() {
        val ic = currentInputConnection ?: return
        undoDeletedWord.value = null
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        updateAutoCap()
        refreshWordAndSuggestions()
    }

    override fun onBackspaceDeleteWord() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(64, 0) ?: return
        val len = ImeTextSpacing.wordDeleteLength(before)
        if (len <= 0) return
        val removed = before.subSequence(before.length - len, before.length).toString()
        ic.deleteSurroundingText(len, 0)
        undoDeletedWord.value = removed
        refreshWordAndSuggestions()
    }

    private fun undoLastDeletedWord() {
        val word = undoDeletedWord.value ?: return
        undoDeletedWord.value = null
        currentInputConnection?.commitText(word, 1)
        refreshWordAndSuggestions()
    }

    override fun onEnterTap() {
        val ic = currentInputConnection ?: return
        val action = enterAction.value
        val handled = when (action) {
            EnterAction.SEARCH -> ic.performEditorAction(EditorInfo.IME_ACTION_SEARCH)
            EnterAction.SEND -> ic.performEditorAction(EditorInfo.IME_ACTION_SEND)
            EnterAction.DONE -> ic.performEditorAction(EditorInfo.IME_ACTION_DONE)
            EnterAction.GO -> ic.performEditorAction(EditorInfo.IME_ACTION_GO)
            EnterAction.NEXT -> ic.performEditorAction(EditorInfo.IME_ACTION_NEXT)
            EnterAction.PREVIOUS -> ic.performEditorAction(EditorInfo.IME_ACTION_PREVIOUS)
            EnterAction.RETURN -> false
        }
        if (!handled) {
            ic.commitText("\n", 1)
            updateAutoCap()
        }
        currentWord = ""
        suggestions.value = emptyList()
    }

    override fun onPageSwitch(page: KeyboardPage) {
        currentPage.value = page
        syncThemeAndCanvas()
    }

    override fun onLangSwitch() {
        val next = currentLanguage.value.toggled()
        currentLanguage.value = next
        currentPage.value = KeyboardPage.LETTERS
        app.keyboardSettingsStore.setLastActiveLanguage(next.code)
        syncThemeAndCanvas()
        refreshWordAndSuggestions()
    }

    override fun onCursorStep(deltaSteps: Int) {
        val keyCode = if (deltaSteps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(deltaSteps).coerceAtMost(8)) {
            sendNavKey(keyCode)
        }
    }

    override fun onSpaceHoldVoiceStart() {
        voiceStartedByHold = true
        startVoiceDictation(isLocked = false, fromHold = true)
    }

    override fun onSpaceHoldVoiceLockHover(hovered: Boolean) {
        // Lock visual is rendered by KeyPopupOverlayView
    }

    override fun onSpaceHoldVoiceRelease(locked: Boolean) {
        if (!voiceStartedByHold) return
        voiceStartedByHold = false
        if (locked) {
            app.imeVoiceController.setLocked(true)
            syncBodyVisibility()
        } else {
            app.imeVoiceController.stopAndCommit()
        }
    }

    private fun startVoiceDictation(isLocked: Boolean, fromHold: Boolean) {
        val settings = app.keyboardSettingsStore.settings.value
        undoDeletedWord.value = null
        pendingSendAfterVoice = false
        activePanel.value = ImeActivePanel.VOICE
        syncBodyVisibility()

        val started = app.imeVoiceController.start(
            owner = VoiceInputArbiter.Owner.IME_VOICE,
            langPref = settings.voiceLangPref,
            activeKeyboardLang = currentLanguage.value,
            isLocked = isLocked,
            onFinal = { text ->
                serviceScope.launch(Dispatchers.Main.immediate) {
                    val shouldSend = pendingSendAfterVoice
                    pendingSendAfterVoice = false
                    if (text.isNotBlank()) {
                        val ic = currentInputConnection
                        val before = ic?.getTextBeforeCursor(40, 0) ?: ""
                        val after = ic?.getTextAfterCursor(10, 0) ?: ""
                        val formatted = ImeTextSpacing.formatVoiceInsert(text, before, after, settings.autoCapitalize)
                        ic?.commitText(formatted, 1)
                    }
                    activePanel.value = ImeActivePanel.KEYS
                    syncBodyVisibility()
                    updateAutoCap()
                    refreshWordAndSuggestions()
                    if (shouldSend) {
                        onEnterTap()
                    }
                }
            }
        )
        if (!started && fromHold) {
            voiceStartedByHold = false
        }
    }

    private fun applySuggestion(item: SuggestionItem) {
        val ic = currentInputConnection ?: return
        if (currentWord.isNotEmpty()) {
            ic.deleteSurroundingText(currentWord.length, 0)
        }
        ic.commitText("${item.text} ", 1)
        if (item.kind == SuggestionItem.Kind.WRONG_LAYOUT) {
            onLangSwitch()
        }
        currentWord = ""
        suggestions.value = emptyList()
        updateAutoCap()
    }

    private fun refreshWordAndSuggestions() {
        val ic = currentInputConnection
        val settings = app.keyboardSettingsStore.settings.value
        if (ic == null || isPasswordField || !settings.showSuggestions) {
            currentWord = ""
            suggestions.value = emptyList()
            return
        }
        val before = ic.getTextBeforeCursor(48, 0) ?: ""
        currentWord = ImeTextSpacing.extractCurrentWord(before)
        if (currentWord.isEmpty()) {
            suggestions.value = emptyList()
        } else {
            suggestions.value = app.imeDictionaryEngine.suggest(
                rawPrefix = currentWord,
                language = currentLanguage.value,
                hotwords = app.hotwordsStore.profile.value.hotwords,
                userWords = settings.userDictionary,
                enableAutocorrect = settings.autoCorrect,
                enableWrongLayoutFix = settings.wrongLayoutFix,
                limit = 3
            )
        }
    }

    private fun updateAutoCap() {
        if (shiftState.value == ShiftState.CAPS_LOCK) return
        val ic = currentInputConnection ?: return
        val settings = app.keyboardSettingsStore.settings.value
        val before = ic.getTextBeforeCursor(24, 0) ?: ""
        val needCap = ImeTextSpacing.shouldAutoCapitalize(before, settings.autoCapitalize, isSpecialNoCapField)
        val next = if (needCap) ShiftState.ONCE else ShiftState.OFF
        if (shiftState.value != next) {
            shiftState.value = next
            syncThemeAndCanvas()
        }
    }

    private fun sendNavKey(keyCode: Int) {
        val ic: InputConnection = currentInputConnection ?: return
        val meta = if (selectingMode.value) KeyEvent.META_SHIFT_ON else 0
        ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, keyCode, 0, meta))
    }

    private fun commitTextSafely(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    private fun captureLatestClipIfAllowed() {
        if (!app.keyboardSettingsStore.settings.value.clipboardEnabled) return
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull() ?: return
        if (ClipboardHistoryStore.isClipSensitive(clip)) return
        val text = clip.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (app.clipboardHistoryStore.addClip(text, isSensitive = false)) {
            quickPasteClip.value = app.clipboardHistoryStore.latestQuickPaste()
        }
    }

    private fun openKeyboardSettingsInApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_KEYBOARD_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    private fun launchMicPermissionRequest() {
        val intent = Intent(this, ImePermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    companion object {
        const val ACTION_OPEN_KEYBOARD_SETTINGS = "com.voxglass.app.action.OPEN_KEYBOARD_SETTINGS"
    }
}
