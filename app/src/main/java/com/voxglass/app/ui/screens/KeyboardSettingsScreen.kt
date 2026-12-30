package com.voxglass.app.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.voxglass.app.ime.KeyboardHeightPreset
import com.voxglass.app.ime.KeyboardSettings
import com.voxglass.app.ime.KeyboardThemeMode
import com.voxglass.app.ime.OneHandedMode
import com.voxglass.app.ime.SpacebarSwipeAction
import com.voxglass.app.ime.VoiceLangPref
import com.voxglass.app.ime.VoxGlassImeService
import com.voxglass.app.ui.components.GlassCard
import com.voxglass.app.ui.components.GlassPill
import com.voxglass.app.ui.theme.LocalGlassPalette

data class ImeSystemStatus(
    val isEnabled: Boolean = false,
    val isSelected: Boolean = false
)

fun readImeSystemStatus(context: Context): ImeSystemStatus {
    val pkg = context.packageName
    val serviceId = "$pkg/${VoxGlassImeService::class.java.name}"
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    val enabled = runCatching {
        imm?.enabledInputMethodList?.any { it.packageName == pkg } == true
    }.getOrDefault(false)
    val defaultIme = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
    }.getOrDefault("")
    val selected = defaultIme == serviceId || defaultIme.startsWith("$pkg/")
    return ImeSystemStatus(isEnabled = enabled, isSelected = selected)
}

@Composable
fun KeyboardSettingsScreen(
    settings: KeyboardSettings,
    clipboardCount: Int,
    hotwordsCount: Int,
    isDarkTheme: Boolean,
    onToggleAppTheme: () -> Unit,
    onUpdateSettings: ((KeyboardSettings) -> KeyboardSettings) -> Unit,
    onOpenHotwords: () -> Unit,
    onOpenQualitySettings: () -> Unit,
    onClearClipboard: () -> Unit,
    onClearUserDictionary: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    var imeStatus by remember { mutableStateOf(readImeSystemStatus(context)) }
    var testInput by remember { mutableStateOf("") }

    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused) {
            imeStatus = readImeSystemStatus(context)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                imeStatus = readImeSystemStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp)
    ) {
        // Header row with 36dp circular glass back button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, CircleShape)
                    .clickable(onClick = onBack)
                    .semantics { contentDescription = "Назад" },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Назад",
                    tint = palette.ink,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Клавиатура VoxGlass",
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Arctic Frosted Glass · 100% офлайн · RU / EN",
                    color = palette.inkMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, CircleShape)
                    .clickable(onClick = onToggleAppTheme)
                    .semantics { contentDescription = "Сменить тему" },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "Сменить тему",
                    tint = palette.accentText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 26.dp)
        ) {
            // Section 1: Setup & live test
            item {
                GlassCard(shape = RoundedCornerShape(22.dp), strong = true, contentPadding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(Icons.Rounded.Keyboard, "Подключение")
                        SetupStepRow(
                            title = "1. Включить VoxGlass Клавиатуру",
                            subtitle = if (imeStatus.isEnabled) "Клавиатура разрешена в системе" else "Откроются системные настройки",
                            done = imeStatus.isEnabled,
                            actionLabel = if (imeStatus.isEnabled) "Готово" else "Включить",
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                                }
                            }
                        )
                        SetupStepRow(
                            title = "2. Выбрать как основную",
                            subtitle = if (imeStatus.isSelected) "Активна по умолчанию" else "Нажмите и выберите VoxGlass",
                            done = imeStatus.isSelected,
                            actionLabel = if (imeStatus.isSelected) "Активна" else "Выбрать",
                            onClick = {
                                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.showInputMethodPicker()
                            }
                        )

                        Spacer(Modifier.height(2.dp))
                        // Built-in test field
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.glassInset)
                                .border(1.dp, palette.glassBorderStrong, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 11.dp)
                        ) {
                            if (testInput.isEmpty()) {
                                Text(
                                    text = "Поле проверки: нажмите и удерживайте пробел для голоса…",
                                    color = palette.inkMuted,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = testInput,
                                onValueChange = { testInput = it },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.ink, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(palette.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { contentDescription = "Поле проверки клавиатуры" }
                            )
                        }
                    }
                }
            }

            // Section 2: Appearance & Layout
            item {
                GlassCard(shape = RoundedCornerShape(22.dp), contentPadding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(Icons.Rounded.Palette, "Внешний вид и размер")

                        ChipGroupRow("Тема клавиатуры") {
                            KeyboardThemeMode.entries.forEach { mode ->
                                GlassPill(
                                    selected = settings.themeMode == mode,
                                    onClick = { onUpdateSettings { it.copy(themeMode = mode) } }
                                ) {
                                    Text(
                                        text = mode.label,
                                        color = if (settings.themeMode == mode) palette.accentText else palette.inkSoft,
                                        fontSize = 12.sp,
                                        fontWeight = if (settings.themeMode == mode) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        ChipGroupRow("Высота клавиатуры (эталон: 321 dp)") {
                            KeyboardHeightPreset.entries.forEach { preset ->
                                GlassPill(
                                    selected = settings.heightPreset == preset,
                                    onClick = { onUpdateSettings { it.copy(heightPreset = preset) } }
                                ) {
                                    Text(
                                        text = preset.label,
                                        color = if (settings.heightPreset == preset) palette.accentText else palette.inkSoft,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (settings.heightPreset == preset) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        ChipGroupRow("Режим одной руки") {
                            OneHandedMode.entries.forEach { oh ->
                                GlassPill(
                                    selected = settings.oneHandedMode == oh,
                                    onClick = { onUpdateSettings { it.copy(oneHandedMode = oh) } }
                                ) {
                                    Text(
                                        text = oh.label,
                                        color = if (settings.oneHandedMode == oh) palette.accentText else palette.inkSoft,
                                        fontSize = 12.sp,
                                        fontWeight = if (settings.oneHandedMode == oh) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        SettingsSwitchRow(
                            title = "Цифровой ряд (1–0)",
                            subtitle = "Отдельная строка цифр 36 dp над буквами",
                            checked = settings.showNumberRow,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(showNumberRow = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Отдельная клавиша «Ё»",
                            subtitle = if (settings.separateYoKey) "12 клавиш в верхнем ряду" else "По умолчанию: удержание «Е»",
                            checked = settings.separateYoKey,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(separateYoKey = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Всплывающее превью клавиш",
                            subtitle = "Увеличенная буква над пальцем при нажатии",
                            checked = settings.showKeyPopup,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(showKeyPopup = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Виброотклик",
                            subtitle = "Короткий тактильный щелчок клавиш",
                            checked = settings.hapticEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(hapticEnabled = v) } }
                        )
                        if (settings.hapticEnabled) {
                            Slider(
                                value = settings.hapticStrength,
                                onValueChange = { v -> onUpdateSettings { it.copy(hapticStrength = v) } },
                                valueRange = 0.2f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = palette.glassInset
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        SettingsSwitchRow(
                            title = "Звук нажатий",
                            subtitle = "Тихий системный клик",
                            checked = settings.soundEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(soundEnabled = v) } }
                        )
                    }
                }
            }

            // Section 3: Voice input (TinyASR)
            item {
                GlassCard(shape = RoundedCornerShape(22.dp), contentPadding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(Icons.Rounded.Mic, "Голосовой ввод TinyASR")
                        SettingsSwitchRow(
                            title = "Удержание пробела для голоса",
                            subtitle = "380 мс → анимация волны, свайп вверх закрепляет 🔒",
                            checked = settings.holdSpaceVoiceEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(holdSpaceVoiceEnabled = v) } }
                        )
                        ChipGroupRow("Язык диктовки") {
                            VoiceLangPref.entries.forEach { vp ->
                                GlassPill(
                                    selected = settings.voiceLangPref == vp,
                                    onClick = { onUpdateSettings { it.copy(voiceLangPref = vp) } }
                                ) {
                                    Text(
                                        text = vp.label,
                                        color = if (settings.voiceLangPref == vp) palette.accentText else palette.inkSoft,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (settings.voiceLangPref == vp) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                        ChipGroupRow("Свайп по пробелу") {
                            SpacebarSwipeAction.entries.forEach { act ->
                                GlassPill(
                                    selected = settings.spacebarSwipeAction == act,
                                    onClick = { onUpdateSettings { it.copy(spacebarSwipeAction = act) } }
                                ) {
                                    Text(
                                        text = act.label,
                                        color = if (settings.spacebarSwipeAction == act) palette.accentText else palette.inkSoft,
                                        fontSize = 12.sp,
                                        fontWeight = if (settings.spacebarSwipeAction == act) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        ActionLinkRow(
                            icon = Icons.AutoMirrored.Rounded.MenuBook,
                            title = "Словарь и автозамена",
                            subtitle = if (hotwordsCount > 0) "Активных правил: $hotwordsCount" else "Общий словарь для речи и клавиатуры",
                            onClick = onOpenHotwords
                        )
                        ActionLinkRow(
                            icon = Icons.Rounded.Tune,
                            title = "Качество TinyASR и DSP",
                            subtitle = "Точность декодера, шумоподавление микрофона",
                            onClick = onOpenQualitySettings
                        )
                    }
                }
            }

            // Section 4: Smart Typing & Text
            item {
                GlassCard(shape = RoundedCornerShape(22.dp), contentPadding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(Icons.Rounded.TextFields, "Умный ввод (RU / EN)")
                        ChipGroupRow("Язык по умолчанию") {
                            listOf("ru" to "Русский", "en" to "English").forEach { (code, label) ->
                                val selected = settings.defaultLanguage == code
                                GlassPill(
                                    selected = selected,
                                    onClick = { onUpdateSettings { it.copy(defaultLanguage = code, lastActiveLanguage = code) } }
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) palette.accentText else palette.inkSoft,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                        SettingsSwitchRow(
                            title = "Подсказки слов",
                            subtitle = "Офлайн-словарь RU/EN прямо над клавишами",
                            checked = settings.showSuggestions,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(showSuggestions = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Автоисправление опечаток",
                            subtitle = "Бережная коррекция без правки аббревиатур",
                            checked = settings.autoCorrect,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(autoCorrect = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Исправление раскладки",
                            subtitle = "ghbdtn → привет, руддщ → hello",
                            checked = settings.wrongLayoutFix,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(wrongLayoutFix = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Заглавная буква в начале",
                            subtitle = "После точки, вопроса и новой строки",
                            checked = settings.autoCapitalize,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(autoCapitalize = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Двойной пробел → «. »",
                            subtitle = "Отключено в полях пароля, URL и почты",
                            checked = settings.doubleSpacePeriod,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(doubleSpacePeriod = v) } }
                        )
                        SettingsSwitchRow(
                            title = "Запоминать новые слова",
                            subtitle = "Только локально; пароли игнорируются",
                            checked = settings.learnWords,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(learnWords = v) } }
                        )
                        if (settings.userDictionary.isNotEmpty()) {
                            ActionLinkRow(
                                icon = Icons.Rounded.DeleteOutline,
                                title = "Очистить изученные слова",
                                subtitle = "Сохранено локально: ${settings.userDictionary.size}",
                                destructive = true,
                                onClick = onClearUserDictionary
                            )
                        }
                    }
                }
            }

            // Section 5: Clipboard & Privacy
            item {
                GlassCard(shape = RoundedCornerShape(22.dp), contentPadding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(Icons.Rounded.ContentPaste, "Буфер обмена и приватность")
                        SettingsSwitchRow(
                            title = "История буфера обмена",
                            subtitle = "До 30 записей с закреплением",
                            checked = settings.clipboardEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(clipboardEnabled = v) } }
                        )
                        ActionLinkRow(
                            icon = Icons.Rounded.DeleteOutline,
                            title = "Очистить историю буфера",
                            subtitle = "Сейчас сохранено записей: $clipboardCount",
                            destructive = clipboardCount > 0,
                            onClick = onClearClipboard
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.accentSoft)
                                .border(0.8.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Lock, null, tint = palette.accentText, modifier = Modifier.size(16.dp))
                            Text(
                                text = "100% офлайн: нет разрешения INTERNET. Пароли и скрытые копии не сохраняются.",
                                color = palette.accentText,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(icon: ImageVector, title: String) {
    val palette = LocalGlassPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(18.dp))
        Text(text = title, color = palette.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SetupStepRow(
    title: String,
    subtitle: String,
    done: Boolean,
    actionLabel: String,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (done) palette.accentSoft else palette.glassInset)
            .border(0.8.dp, if (done) palette.accent.copy(alpha = 0.55f) else palette.glassBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = palette.inkMuted, fontSize = 11.5.sp)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(
                    if (done) Brush.horizontalGradient(listOf(palette.accent, palette.accentDeep))
                    else Brush.horizontalGradient(listOf(palette.glassFillStrong, palette.glassFillStrong))
                )
                .border(0.8.dp, if (done) Color.Transparent else palette.glassBorderStrong, RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (done) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = palette.accentInk, modifier = Modifier.size(14.dp))
                }
                Text(
                    text = actionLabel,
                    color = if (done) palette.accentInk else palette.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ChipGroupRow(label: String, content: @Composable () -> Unit) {
    val palette = LocalGlassPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = palette.inkSoft, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = palette.inkMuted, fontSize = 11.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.accentInk,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.inkSoft,
                uncheckedTrackColor = palette.glassInset,
                uncheckedBorderColor = palette.glassBorder
            )
        )
    }
}

@Composable
private fun ActionLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassInset)
            .border(0.8.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) palette.coralText else palette.accentText,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (destructive) palette.coralText else palette.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(subtitle, color = palette.inkMuted, fontSize = 11.sp)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = palette.inkMuted, modifier = Modifier.size(18.dp))
    }
}
