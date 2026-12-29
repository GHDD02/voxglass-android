package com.voxglass.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.ContextProfile
import com.voxglass.app.ui.theme.LocalGlassPalette
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HotwordsSheet(
    profile: ContextProfile,
    onUpdateTitle: (String) -> Unit,
    onUpdateDescription: (String) -> Unit,
    onAddHotword: (String) -> Unit,
    onRemoveHotword: (String) -> Unit,
    onClearHotwords: () -> Unit,
    onAddAutoReplace: (String, String) -> Unit,
    onRemoveAutoReplace: (String) -> Unit,
    onClearAutoReplaces: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var titleDraft by remember { mutableStateOf(profile.title) }
    var descDraft by remember { mutableStateOf(profile.description) }
    var wordInput by remember { mutableStateOf("") }
    var replaceFrom by remember { mutableStateOf("") }
    var replaceTo by remember { mutableStateOf("") }

    LaunchedEffect(titleDraft) {
        delay(350L)
        if (titleDraft.trim() != profile.title) {
            onUpdateTitle(titleDraft)
        }
    }
    LaunchedEffect(descDraft) {
        delay(350L)
        if (descDraft.trim() != profile.description) {
            onUpdateDescription(descDraft)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onUpdateTitle(titleDraft)
            onUpdateDescription(descDraft)
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onUpdateTitle(titleDraft)
            onUpdateDescription(descDraft)
            onDismiss()
        },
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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Контекст и автозамены",
                color = palette.ink,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            // Segmented tab bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SheetSegmentTab(
                    label = "Контекст (AI)",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                SheetSegmentTab(
                    label = "Автозамены (${profile.autoReplaces.size})",
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            if (selectedTab == 0) {
                Text(
                    text = "3 уровня подсказок TinyASR (set_context): тема усиливается сильнее всего (2.0×), словарь — 1.3×, заметки — 1.0×.",
                    color = palette.inkSoft,
                    fontSize = 12.sp
                )

                Text("Тема / Фильм / Встреча", color = palette.inkSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                GlassInputBox(
                    value = titleDraft,
                    onValueChange = { titleDraft = it },
                    placeholder = "Например: Интерстеллар, встреча по Kotlin API",
                    singleLine = true
                )

                Text("Имена персонажей и заметки", color = palette.inkSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                GlassInputBox(
                    value = descDraft,
                    onValueChange = { descDraft = it },
                    placeholder = "Например: Купер, Гаргантюа, Kubernetes, gRPC",
                    singleLine = false,
                    minHeightDp = 64
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Словарь подсказок (${profile.hotwords.size})", color = palette.inkSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (profile.hotwords.isNotEmpty()) {
                        TextButton(onClick = onClearHotwords) {
                            Text("Очистить", color = palette.coralText, fontSize = 12.sp)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassInputBox(
                        value = wordInput,
                        onValueChange = { wordInput = it },
                        placeholder = "TinyASR, Худжанд, OpenAI",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (wordInput.isNotBlank()) {
                                onAddHotword(wordInput)
                                wordInput = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.accentInk
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Добавить слово")
                    }
                }

                if (profile.hotwords.isEmpty()) {
                    Text(
                        text = "Список пока пуст — добавьте редкие слова, термины или имена.",
                        color = palette.inkMuted,
                        fontSize = 12.sp
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        profile.hotwords.forEach { word ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.accentSoft)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(50))
                                    .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = word,
                                    color = palette.accentText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Удалить $word",
                                    tint = palette.accentText.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onRemoveHotword(word) }
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Мгновенная автокоррекция слов и фраз в живых субтитрах, файлах и экспорте.",
                        color = palette.inkSoft,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (profile.autoReplaces.isNotEmpty()) {
                        TextButton(onClick = onClearAutoReplaces) {
                            Text("Очистить", color = palette.coralText, fontSize = 12.sp)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GlassInputBox(
                        value = replaceFrom,
                        onValueChange = { replaceFrom = it },
                        placeholder = "Было (тайни аср)",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = palette.inkMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    GlassInputBox(
                        value = replaceTo,
                        onValueChange = { replaceTo = it },
                        placeholder = "Стало (TinyASR)",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Button(
                    onClick = {
                        if (replaceFrom.isNotBlank() && replaceTo.isNotBlank()) {
                            onAddAutoReplace(replaceFrom, replaceTo)
                            replaceFrom = ""
                            replaceTo = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.accentInk
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                ) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Добавить правило", fontWeight = FontWeight.SemiBold)
                }

                if (profile.autoReplaces.isEmpty()) {
                    Text(
                        text = "Правил пока нет. Умная чистка повторов-запинок и пунктуации работает всегда автоматически.",
                        color = palette.inkMuted,
                        fontSize = 12.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        profile.autoReplaces.forEach { rule ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.glassInset)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(rule.from, color = palette.inkSoft, fontSize = 13.sp)
                                Text("  →  ", color = palette.accentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    rule.to,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Удалить правило",
                                    tint = palette.coralText,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable { onRemoveAutoReplace(rule.from) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetSegmentTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) palette.accentText else palette.inkSoft,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun GlassInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean,
    modifier: Modifier = Modifier,
    minHeightDp: Int = 44
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (singleLine) Modifier.height(minHeightDp.dp)
                else Modifier.heightIn(min = minHeightDp.dp)
            )
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassInset)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = if (singleLine) 0.dp else 10.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = palette.inkMuted, fontSize = 13.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = palette.ink, fontSize = 14.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
