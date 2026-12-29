package com.voxglass.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.AppSettings
import com.voxglass.app.ui.theme.LocalGlassPalette
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySettingsSheet(
    settings: AppSettings,
    overlayRunning: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onToggleOverlay: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheetBg,
        contentColor = palette.ink
    ) {
        com.voxglass.app.ui.components.SyncModalSheetSystemBars(isDarkTheme = palette.isDark)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Качество и субтитры",
                color = palette.ink,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )

            // Section 1: Recognition quality without retraining
            SettingsSwitchRow(
                title = "Максимум качества (beam = 8)",
                subtitle = "Двойная ширина поиска декодера TinyASR. Точнее в сложных фразах, чуть выше нагрузка на CPU.",
                checked = settings.highQualityBeam,
                onCheckedChange = { checked -> onUpdateSettings { it.copy(highQualityBeam = checked) } }
            )
            SettingsSwitchRow(
                title = "Умный голос DSP (85 Гц · кино)",
                subtitle = "Срезает гул/басы, вытягивает шёпот, Mid-Side приглушает стерео-музыку в видео.",
                checked = settings.dspEnabled,
                onCheckedChange = { checked -> onUpdateSettings { it.copy(dspEnabled = checked) } }
            )
            SettingsSwitchRow(
                title = "Шумоподавление микрофона",
                subtitle = "Аппаратный Android NoiseSuppressor для записи голоса с микрофона.",
                checked = settings.micNoiseSuppressor,
                onCheckedChange = { checked -> onUpdateSettings { it.copy(micNoiseSuppressor = checked) } }
            )
            SettingsSwitchRow(
                title = "Режим кино и длинных пауз",
                subtitle = "Сохраняет больший буфер при музыкальных заставках и паузах между репликами.",
                checked = settings.cinemaMode,
                onCheckedChange = { checked -> onUpdateSettings { it.copy(cinemaMode = checked) } }
            )

            HorizontalDivider(color = palette.divider)

            Text(
                text = "Построчные плавающие субтитры",
                color = palette.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Каждая строка отображается в отдельном компактном блоке поверх полностью прозрачного поля.",
                color = palette.inkMuted,
                fontSize = 12.sp
            )

            OptionChipsRow(
                label = "Размер шрифта",
                options = listOf(15 to "15", 18 to "18", 21 to "21", 24 to "24"),
                selected = settings.subtitleFontSp,
                onSelect = { sp -> onUpdateSettings { it.copy(subtitleFontSp = sp) } }
            )

            OptionChipsRow(
                label = "Число строк",
                options = listOf(1 to "1", 2 to "2", 3 to "3"),
                selected = settings.subtitleMaxLines,
                onSelect = { lines -> onUpdateSettings { it.copy(subtitleMaxLines = lines) } }
            )

            OptionChipsRow(
                label = "Фон строк",
                options = listOf(
                    0.0f to "0%",
                    0.48f to "48%",
                    0.74f to "74%",
                    0.90f to "90%"
                ),
                selected = settings.subtitleBgAlpha,
                equalsFn = { a, b -> abs(a - b) < 0.05f },
                onSelect = { alpha -> onUpdateSettings { it.copy(subtitleBgAlpha = alpha) } }
            )

            if (settings.subtitleTouchLocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.amberSoft)
                        .border(1.dp, palette.amber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .clickable { onUpdateSettings { it.copy(subtitleTouchLocked = false) } }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.LockOpen, null, tint = palette.amberText, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Субтитры сейчас пропускают касания — нажмите для разблокировки",
                        color = palette.amberText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = {
                    onToggleOverlay()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (overlayRunning) palette.coral else palette.accent,
                    contentColor = if (overlayRunning) palette.coralInk else palette.accentInk
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Rounded.Subtitles, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (overlayRunning) "Скрыть плавающую кнопку и субтитры" else "Запустить плавающую кнопку и субтитры",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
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
            .clip(RoundedCornerShape(16.dp))
            .background(palette.glassInset)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = palette.inkMuted, fontSize = 11.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.accentInk,
                checkedTrackColor = palette.accent
            )
        )
    }
}

@Composable
private fun <T> OptionChipsRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    equalsFn: (T, T) -> Boolean = { a, b -> a == b },
    onSelect: (T) -> Unit
) {
    val palette = LocalGlassPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = palette.inkSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (value, text) ->
                val isSelected = equalsFn(value, selected)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) palette.accentSoft else palette.glassInset)
                        .border(
                            1.dp,
                            if (isSelected) palette.accent else palette.glassBorder,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onSelect(value) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = text,
                        color = if (isSelected) palette.accentText else palette.inkSoft,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
