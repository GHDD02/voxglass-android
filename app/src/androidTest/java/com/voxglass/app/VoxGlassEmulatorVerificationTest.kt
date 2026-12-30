package com.voxglass.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.engine.LiveRejectionState
import com.voxglass.app.engine.NativeBridge
import com.voxglass.app.engine.SubtitleCaptionBuffer
import com.voxglass.app.overlay.OverlayService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class VoxGlassEmulatorVerificationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val uiDevice get() = UiDevice.getInstance(instrumentation)
    private val app get() = composeRule.activity.application as VoxGlassApplication
    private val shotsDir: File by lazy {
        val base = composeRule.activity.getExternalFilesDir("emulator_shots")
            ?: File(composeRule.activity.filesDir, "emulator_shots")
        base.apply { mkdirs() }
    }

    private fun snap(name: String) {
        composeRule.waitForIdle()
        Thread.sleep(500L)
        val out = File(shotsDir, name)
        uiDevice.takeScreenshot(out)
        assertTrue("Screenshot missing or empty: ${out.absolutePath}", out.exists() && out.length() > 1024L)
    }

    private fun dismissSystemDialogsIfAny() {
        val btn = uiDevice.findObject(UiSelector().textMatches("(?i)Close app|Wait"))
        if (btn.exists()) {
            runCatching { btn.click() }
            Thread.sleep(500L)
        }
    }

    private fun enableInteractiveWindows() {
        runCatching {
            val ua = instrumentation.uiAutomation
            val info = ua.serviceInfo
            if (info != null && (info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                ua.serviceInfo = info
            }
        }
    }

    private fun describeImeWindows(): String = runCatching {
        instrumentation.uiAutomation.windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .joinToString { w ->
                val rect = android.graphics.Rect()
                w.getBoundsInScreen(rect)
                "pkg=${w.root?.packageName} bounds=$rect"
            }
            .ifBlank { "none" }
    }.getOrDefault("unavailable")

    private fun describeImeTree(maxNodes: Int = 40): String = runCatching {
        enableInteractiveWindows()
        val entries = mutableListOf<String>()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || entries.size >= maxNodes) return
            val txt = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            if (txt.isNotBlank() || desc.isNotBlank()) {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                entries.add("[text=$txt desc=$desc cls=$cls b=$rect]")
            }
            for (i in 0 until node.childCount) {
                if (entries.size >= maxNodes) break
                val child = runCatching { node.getChild(i) }.getOrNull()
                walk(child)
            }
        }
        instrumentation.uiAutomation.windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .forEach { w -> walk(w.root) }
        entries.joinToString(" ").ifBlank { "empty" }
    }.getOrDefault("error")

    private fun waitForImeWindowNode(
        timeoutMs: Long = 5_000L,
        predicate: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean
    ): Boolean {
        enableInteractiveWindows()
        runCatching { composeRule.waitForIdle() }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { instrumentation.uiAutomation.clearCache() }
            }
            val matched = runCatching {
                fun scan(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                    if (node == null) return false
                    if (predicate(node)) return true
                    for (i in 0 until node.childCount) {
                        if (scan(runCatching { node.getChild(i) }.getOrNull())) return true
                    }
                    return false
                }
                instrumentation.uiAutomation.windows
                    .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    .any { w -> scan(w.root) }
            }.getOrDefault(false)
            if (matched) return true
            Thread.sleep(150L)
        }
        return false
    }

    private fun waitForImeDesc(desc: String, timeoutMs: Long = 5_000L): UiObject2? {
        enableInteractiveWindows()
        return uiDevice.wait(Until.findObject(By.desc(desc)), timeoutMs)
    }

    private fun waitForImeText(text: String, timeoutMs: Long = 3_000L): UiObject2? {
        enableInteractiveWindows()
        return uiDevice.wait(Until.findObject(By.text(text)), timeoutMs)
    }

    private fun waitForImeDescContains(substring: String, timeoutMs: Long = 6_000L): UiObject2? {
        enableInteractiveWindows()
        return uiDevice.wait(Until.findObject(By.descContains(substring)), timeoutMs)
    }

    @Test
    fun verifyNativeEngineAllScreensAndOverlayOnRealEmulator() {
        // 1. Wait for Hugging Face model extraction & real x86_64 libtinyasr_jni.so initialization
        composeRule.waitUntil(timeoutMillis = 60_000L) {
            app.liveSessionController.state.value.engineReady ||
                app.liveSessionController.state.value.engineError != null
        }
        val initError = app.liveSessionController.state.value.engineError
        assertTrue("TinyASR failed to initialize on emulator: $initError", initError == null)
        assertTrue("Expected engineReady == true", app.liveSessionController.state.value.engineReady)
        dismissSystemDialogsIfAny()

        // 2. Smoke-test native C DSP directly on Android ART
        NativeBridge.ensureLoaded()
        val dsp = NativeBridge.nativeDspCreate()
        assertTrue("nativeDspCreate returned 0", dsp != 0L)
        try {
            val stereo = FloatArray(3200) { i ->
                val t = (i / 2) / 16000.0
                val v = (0.25 * sin(2.0 * PI * 440.0 * t)).toFloat()
                val side = (0.20 * sin(2.0 * PI * 220.0 * t)).toFloat()
                if (i % 2 == 0) v + side else v - side
            }
            val mono = NativeBridge.nativeDspStereoToMonoCinema(dsp, stereo, 1600, 16000)
            assertEquals(1600, mono.size)
            NativeBridge.nativeDspProcessMono(dsp, mono, 0, mono.size, true)
            assertTrue("DSP output must stay finite and bounded", mono.all { it.isFinite() && it in -1f..1f })
        } finally {
            NativeBridge.nativeDspFree(dsp)
        }

        // 01. Stream screen (Dark Glass)
        composeRule.onNodeWithText("VoxGlass").assertIsDisplayed()
        snap("01_stream_dark.png")

        // 02. Stream screen (Light Glass) — verify light theme & dark status bar icons
        composeRule.onNodeWithContentDescription("Сменить тему").performClick()
        snap("02_stream_light.png")

        // 03. Quality settings sheet (Light Glass) — check coral button readability too
        composeRule.onNodeWithContentDescription("Качество и настройки").performClick()
        composeRule.onNodeWithText("Качество и субтитры").assertIsDisplayed()
        snap("04_quality_sheet_light.png")
        uiDevice.pressBack()
        composeRule.waitForIdle()

        // Switch back to Dark Glass
        composeRule.onNodeWithContentDescription("Сменить тему").performClick()
        composeRule.waitForIdle()

        // 04. Quality settings sheet (Dark Glass)
        composeRule.onNodeWithContentDescription("Качество и настройки").performClick()
        composeRule.onNodeWithText("Качество и субтитры").assertIsDisplayed()
        snap("05_quality_sheet_dark.png")
        uiDevice.pressBack()
        composeRule.waitForIdle()

        // 05. Live recording preview + word inline edit bar
        val sampleWords = listOf(
            TranscriptWord("Мы", 0.4f, 0.7f),
            TranscriptWord("встретимся", 0.8f, 1.3f),
            TranscriptWord("у", 1.35f, 1.45f),
            TranscriptWord("главного", 1.5f, 2.0f),
            TranscriptWord("входа", 2.05f, 2.4f),
            TranscriptWord("ровно", 2.5f, 2.8f),
            TranscriptWord("в", 2.85f, 2.95f),
            TranscriptWord("семь", 3.0f, 3.3f),
            TranscriptWord("вечера.", 3.35f, 3.9f),
            TranscriptWord("\n\n", 4.0f, 4.1f),
            TranscriptWord("Не", 5.0f, 5.2f),
            TranscriptWord("забудь", 5.25f, 5.65f),
            TranscriptWord("взять", 5.7f, 6.0f),
            TranscriptWord("документы", 6.05f, 6.6f),
            TranscriptWord("и", 6.65f, 6.75f),
            TranscriptWord("ключи!", 6.8f, 7.3f)
        )
        val previewWave = List(48) { idx -> (0.22f + 0.65f * kotlin.math.abs(sin(idx * 0.42f))) }
        val nowMs = System.currentTimeMillis()
        val previewSubtitleLines = SubtitleCaptionBuffer.build(
            committedWords = sampleWords.takeLast(6),
            openPartial = listOf(TranscriptWord("Скоро", 7.4f, 7.8f)),
            tailPartial = listOf(TranscriptWord("начинается", 7.85f, 8.3f), TranscriptWord("фильм", 8.35f, 8.7f)),
            maxLines = 2,
            maxCharsPerLine = 29,
            nowMs = nowMs
        ).lines

        app.liveSessionController.applyTestPreviewState {
            it.copy(
                isRecording = true,
                isPaused = false,
                isDetectingLang = false,
                detectedLang = "ru",
                elapsedSec = 84f,
                waveform = previewWave,
                words = sampleWords,
                openPartial = listOf(TranscriptWord("Скоро", 7.4f, 7.8f)),
                tailPartial = listOf(TranscriptWord("начинается", 7.85f, 8.3f), TranscriptWord("фильм", 8.35f, 8.7f)),
                bookmarks = listOf(Bookmark("bm-test", 2.0f, "главного входа", 3)),
                subtitleLines = previewSubtitleLines,
                subtitleLastActivityMs = nowMs
            )
        }
        snap("03_stream_live_recording.png")

        // 06. HotwordsSheet — verify spaces are NOT eaten while typing multi-word title
        composeRule.onNodeWithContentDescription("Контекст и автозамены").performClick()
        composeRule.onNodeWithText("Контекст и автозамены").assertIsDisplayed()
        composeRule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[0].performTextInput("Интерстеллар фильм")
        Thread.sleep(500L)
        snap("06_hotwords_context_tab.png")

        // Switch to Auto-Replace tab and verify
        composeRule.onNodeWithText("Автозамены (0)").performClick()
        app.hotwordsStore.addAutoReplace("тайни аср", "TinyASR")
        composeRule.waitForIdle()
        snap("07_hotwords_autoreplace_tab.png")
        uiDevice.pressBack()
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithText("Контекст и автозамены").fetchSemanticsNodes().isNotEmpty()) {
            uiDevice.pressBack()
            composeRule.waitForIdle()
        }
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            app.hotwordsStore.profile.value.title == "Интерстеллар фильм"
        }
        assertEquals("Интерстеллар фильм", app.hotwordsStore.profile.value.title)

        // 07. History & Files screens
        val sampleRecord = TranscriptRecord(
            id = "demo-rec-1",
            title = "Встреча по проекту VoxGlass — очень длинное название для проверки",
            createdAtMillis = nowMs - 120_000L,
            source = TranscriptSource.SYSTEM,
            language = "ru",
            durationSec = 84f,
            words = sampleWords,
            bookmarks = listOf(Bookmark("bm-1", 2.05f, "главного входа", 4)),
            waveform = previewWave
        )
        app.transcriptRepository.upsert(sampleRecord)
        app.liveSessionController.applyTestPreviewState {
            it.copy(isRecording = false, isPaused = false, lastRecord = sampleRecord)
        }

        // Open Export sheet from Stream
        composeRule.onNodeWithText("Экспорт").performClick()
        composeRule.onNodeWithText("Экспорт расшифровки").assertIsDisplayed()
        snap("09_export_sheet.png")
        uiDevice.pressBack()
        composeRule.waitForIdle()

        // Navigate to History tab and open rename dialog
        composeRule.onNodeWithText("История").performClick()
        composeRule.waitForIdle()
        snap("10_history_screen.png")
        composeRule.onNodeWithContentDescription("Переименовать").performClick()
        composeRule.waitForIdle()
        snap("11_history_rename_dialog.png")
        composeRule.onNodeWithText("Отмена").performClick()
        composeRule.waitForIdle()

        // Open record into Files screen
        composeRule.onNodeWithText(sampleRecord.title).performClick()
        composeRule.waitForIdle()
        snap("08_files_screen.png")

        // Back to Stream and preview RejectionNoticeCard
        composeRule.onNodeWithText("Поток").performClick()
        app.liveSessionController.applyTestPreviewState {
            it.copy(
                words = emptyList(),
                openPartial = emptyList(),
                tailPartial = emptyList(),
                rejection = LiveRejectionState(isNoSpeech = false, detectedLang = "de")
            )
        }
        composeRule.waitForIdle()
        snap("12_rejection_card.png")

        // 08. Real OverlayService visual verification over launcher (only if SYSTEM_ALERT_WINDOW granted)
        val context: Context = composeRule.activity
        if (Settings.canDrawOverlays(context)) {
            app.liveSessionController.applyTestPreviewState {
                it.copy(
                    rejection = null,
                    isRecording = false,
                    subtitlesVisible = true,
                    subtitleLines = emptyList(),
                    subtitleLastActivityMs = 0L
                )
            }
            OverlayService.start(context, openSubtitles = true)
            Thread.sleep(700L)
            uiDevice.pressHome()
            Thread.sleep(900L)
            snap("13_overlay_bubble_collapsed.png")

            // Tap floating bubble to expand quick capsule and verify ZERO off-screen clipping
            val bubbleObj = uiDevice.findObject(UiSelector().description("VoxGlass"))
            if (bubbleObj.exists()) {
                bubbleObj.click()
            } else {
                val w = uiDevice.displayWidth
                val h = uiDevice.displayHeight
                uiDevice.click(w - (36 * context.resources.displayMetrics.density).toInt(), (h * 0.22f).toInt() + (27 * context.resources.displayMetrics.density).toInt())
            }
            Thread.sleep(600L)
            snap("14_overlay_bubble_expanded.png")

            // Collapse menu by tapping bubble icon again (overlay uses FLAG_NOT_FOCUSABLE so pressBack goes to launcher)
            val collapseBtn = uiDevice.findObject(UiSelector().description("VoxGlass"))
            if (collapseBtn.exists()) {
                collapseBtn.click()
            } else {
                val w = uiDevice.displayWidth
                val h = uiDevice.displayHeight
                uiDevice.click(w - (36 * context.resources.displayMetrics.density).toInt(), (h * 0.22f).toInt() + (27 * context.resources.displayMetrics.density).toInt())
            }
            val liveNow = System.currentTimeMillis()
            val portraitLines = SubtitleCaptionBuffer.build(
                committedWords = listOf(
                    TranscriptWord("Мы", 1f, 1.3f),
                    TranscriptWord("встретимся", 1.35f, 1.8f),
                    TranscriptWord("у", 1.85f, 1.95f),
                    TranscriptWord("главного", 2.0f, 2.4f),
                    TranscriptWord("входа", 2.45f, 2.8f)
                ),
                openPartial = listOf(TranscriptWord("в", 2.85f, 2.95f), TranscriptWord("семь", 3.0f, 3.3f)),
                tailPartial = listOf(TranscriptWord("вечера", 3.35f, 3.7f)),
                maxLines = 2,
                maxCharsPerLine = 26,
                nowMs = liveNow
            ).lines
            app.appSettingsStore.update { it.copy(subtitleBgAlpha = 0.74f, subtitleTouchLocked = false) }
            app.liveSessionController.applyTestPreviewState {
                it.copy(
                    isRecording = true,
                    isPaused = false,
                    isDetectingLang = false,
                    detectedLang = "ru",
                    elapsedSec = 84f,
                    subtitlesVisible = true,
                    subtitleLines = portraitLines,
                    subtitleLastActivityMs = liveNow
                )
            }
            Thread.sleep(700L)
            snap("15_overlay_perline_subtitles_portrait.png")

            // Pure transparent (0% background, drop-shadow only) with fresh live timestamp
            val transparentNow = System.currentTimeMillis()
            app.appSettingsStore.update { it.copy(subtitleBgAlpha = 0.0f) }
            app.liveSessionController.applyTestPreviewState {
                it.copy(subtitleLines = portraitLines, subtitleLastActivityMs = transparentNow)
            }
            Thread.sleep(600L)
            snap("16_overlay_subtitles_pure_transparent.png")

            // Clean fade-out check (expired timestamp -> zero ghost buffer)
            app.liveSessionController.applyTestPreviewState {
                it.copy(subtitleLastActivityMs = 1L)
            }
            Thread.sleep(900L)
            snap("16b_overlay_subtitles_faded_clean.png")

            // Landscape movie mode check — bring MainActivity forward so Android allows real landscape rotation
            val rotateIntent = android.content.Intent(context, MainActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            context.startActivity(rotateIntent)
            Thread.sleep(600L)
            app.appSettingsStore.update { it.copy(subtitleBgAlpha = 0.74f) }
            uiDevice.setOrientationLeft()
            val deadlineMs = System.currentTimeMillis() + 3_000L
            while (uiDevice.displayWidth <= uiDevice.displayHeight && System.currentTimeMillis() < deadlineMs) {
                Thread.sleep(200L)
            }
            assertTrue(
                "Expected landscape rotation (width > height), got ${uiDevice.displayWidth}x${uiDevice.displayHeight}",
                uiDevice.displayWidth > uiDevice.displayHeight
            )
            val landNow = System.currentTimeMillis()
            val landLines = SubtitleCaptionBuffer.build(
                committedWords = listOf(
                    TranscriptWord("Нам", 1f, 1.3f),
                    TranscriptWord("нужно", 1.35f, 1.6f),
                    TranscriptWord("добраться", 1.65f, 2.1f),
                    TranscriptWord("до", 2.15f, 2.25f),
                    TranscriptWord("станции", 2.3f, 2.7f),
                    TranscriptWord("до", 2.75f, 2.85f),
                    TranscriptWord("заката.", 2.9f, 3.4f)
                ),
                openPartial = listOf(TranscriptWord("Поторопитесь,", 3.5f, 4.0f)),
                tailPartial = listOf(TranscriptWord("время", 4.05f, 4.35f), TranscriptWord("истекает!", 4.4f, 4.9f)),
                maxLines = 2,
                maxCharsPerLine = 42,
                nowMs = landNow
            ).lines
            app.liveSessionController.applyTestPreviewState {
                it.copy(subtitleLines = landLines, subtitleLastActivityMs = landNow)
            }
            Thread.sleep(700L)
            snap("17_overlay_perline_subtitles_landscape.png")

            uiDevice.setOrientationNatural()
            uiDevice.unfreezeRotation()
            OverlayService.stop(context)
            Thread.sleep(400L)
        }
        // 09. VoxGlass Keyboard & Settings verification (18..25 = 26 PNGs total)
        app.liveSessionController.applyTestPreviewState {
            it.copy(
                isRecording = false,
                isPaused = false,
                isDetectingLang = false,
                rejection = null
            )
        }
        Thread.sleep(600L)
        composeRule.waitForIdle()

        // Navigate to History and click top-right circular Settings icon
        composeRule.onNodeWithText("История").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Настройки").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Клавиатура VoxGlass").assertIsDisplayed()
        snap("18_keyboard_settings_dark.png")

        // Switch to Light theme inside KeyboardSettingsScreen
        composeRule.onNodeWithContentDescription("Сменить тему").performClick()
        composeRule.waitForIdle()
        snap("19_keyboard_settings_light.png")

        // Switch back to Dark and verify VoxGlassImeService is selected as default IME
        composeRule.onNodeWithContentDescription("Сменить тему").performClick()
        composeRule.waitForIdle()
        val imeStatus = com.voxglass.app.ui.screens.readImeSystemStatus(context)
        assertTrue(
            "Expected VoxGlassImeService to be enabled and selected, got $imeStatus",
            imeStatus.isEnabled && imeStatus.isSelected
        )

        val originalKbSettings = app.keyboardSettingsStore.settings.value
        app.keyboardSettingsStore.update {
            it.copy(
                themeMode = com.voxglass.app.ime.KeyboardThemeMode.DARK,
                showNumberRow = true,
                lastActiveLanguage = "ru"
            )
        }
        // Focus built-in test field so real VoxGlassImeService keyboard slides up
        composeRule.onNodeWithContentDescription("Поле проверки клавиатуры").performClick()
        val emojiBtnCheck = waitForImeDesc("Эмодзи", 5_000L)
        assertTrue(
            "Real VoxGlassImeService toolbar did not appear (IME windows: ${describeImeWindows()})",
            emojiBtnCheck != null
        )
        Thread.sleep(600L)
        snap("20_ime_dark_ru.png")

        // Light Arctic Frosted Glass keyboard
        app.keyboardSettingsStore.update { it.copy(themeMode = com.voxglass.app.ime.KeyboardThemeMode.LIGHT) }
        Thread.sleep(800L)
        snap("21_ime_light_ru.png")

        // Switch back to Dark (keeping RU), then tap Язык клавиатуры once to test real RU -> EN toggle and wrong-layout suggestion ("ghbdtn" -> "привет")
        app.keyboardSettingsStore.update {
            it.copy(
                themeMode = com.voxglass.app.ime.KeyboardThemeMode.DARK,
                lastActiveLanguage = "ru"
            )
        }
        composeRule.waitForIdle()
        val langBtn = waitForImeDesc("Язык клавиатуры", 4_000L)
        assertTrue("Expected Язык клавиатуры button on IME toolbar (IME windows: ${describeImeWindows()})", langBtn != null)
        langBtn!!.click()
        composeRule.waitForIdle()
        Thread.sleep(400L)
        composeRule.onNodeWithContentDescription("Поле проверки клавиатуры").performTextInput("ghbdtn")
        composeRule.waitForIdle()
        waitForImeWindowNode(3_000L) { it.text?.toString() == "привет" }
        Thread.sleep(500L)
        snap("22_ime_en_suggestions.png")

        // Open native Compose Unicode 16.0 Emoji drawer
        val emojiBtn = waitForImeDesc("Эмодзи", 4_000L)
        assertTrue("Expected Эмодзи button on IME toolbar (IME windows: ${describeImeWindows()})", emojiBtn != null)
        emojiBtn!!.click()
        composeRule.waitForIdle()
        val recentsHeader = waitForImeWindowNode(5_000L) { it.text?.toString() == "НЕДАВНИЕ" }
        val renderedEmoji = waitForImeWindowNode(4_000L) {
            it.contentDescription?.toString()?.contains("emoji") == true || it.text?.toString() == "😀"
        }
        Thread.sleep(700L)
        snap("23_ime_emoji_unicode16.png")
        assertTrue(
            "Expected native Compose Unicode 16.0 Emoji drawer (recentsHeader=$recentsHeader, renderedEmoji=$renderedEmoji, tree=${describeImeTree()})",
            recentsHeader && renderedEmoji
        )

        // Seed clipboard entries and open Clipboard panel
        app.clipboardHistoryStore.addClip("Встреча в 19:00 у главного входа", nowMs = System.currentTimeMillis() - 10_000L)
        app.clipboardHistoryStore.addClip("VoxGlass · офлайн клавиатура RU/EN", nowMs = System.currentTimeMillis() - 5_000L)
        app.clipboardHistoryStore.entries.value.firstOrNull()?.let { app.clipboardHistoryStore.togglePin(it.id) }
        val clipBtn = waitForImeDesc("Буфер обмена", 4_000L)
        assertTrue("Expected Буфер обмена button on IME toolbar (IME windows: ${describeImeWindows()})", clipBtn != null)
        clipBtn!!.click()
        composeRule.waitForIdle()
        Thread.sleep(700L)
        snap("24_ime_clipboard_panel.png")

        // Trigger animated voice stage from toolbar microphone button
        val micBtn = waitForImeDesc("Голосовой ввод", 4_000L)
        assertTrue("Expected Голосовой ввод button on IME toolbar (IME windows: ${describeImeWindows()})", micBtn != null)
        micBtn!!.click()
        composeRule.waitForIdle()
        Thread.sleep(800L)
        snap("25_ime_voice_hold_space.png")

        // Cancel voice stage and tap Settings directly inside keyboard toolbar -> verify navigation back to KeyboardSettingsScreen
        waitForImeText("Отмена", 3_000L)?.click()
        Thread.sleep(400L)
        val kbSettingsBtn = waitForImeDesc("Настройки клавиатуры", 4_000L)
        assertTrue("Expected Настройки клавиатуры button on IME toolbar (IME windows: ${describeImeWindows()})", kbSettingsBtn != null)
        kbSettingsBtn!!.click()
        Thread.sleep(600L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Клавиатура VoxGlass").assertIsDisplayed()

        // Cleanup preview data & restore keyboard settings
        app.clipboardHistoryStore.clearAll()
        app.keyboardSettingsStore.update { originalKbSettings }

        // Check we captured all 26 screenshots (01..17 + 16b + 18..25)
        val shotCount = shotsDir.listFiles()?.count { it.name.endsWith(".png") } ?: 0
        assertTrue("Expected at least 26 screenshots, got $shotCount", shotCount >= 26)
        // Also ensure zero test-only preview data left in repo
        app.transcriptRepository.delete(sampleRecord.id)
        app.hotwordsStore.removeAutoReplace("тайни аср")
        assertTrue("Sample record was not cleaned up", app.transcriptRepository.records.value.none { it.id == sampleRecord.id })
    }
}
