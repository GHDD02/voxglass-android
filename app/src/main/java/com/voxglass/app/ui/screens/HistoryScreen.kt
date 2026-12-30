package com.voxglass.app.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.HistoryFilter
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.formatDuration
import com.voxglass.app.data.joinWordsPlain
import com.voxglass.app.ui.components.GlassCard
import com.voxglass.app.ui.components.GlassPill
import com.voxglass.app.ui.theme.LocalGlassPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    records: List<TranscriptRecord>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedFilter: HistoryFilter,
    onSelectFilter: (HistoryFilter) -> Unit,
    onOpenRecord: (TranscriptRecord) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRenameRecord: (String, String) -> Unit,
    onDeleteRecord: (String) -> Unit,
    keyboardActive: Boolean = false,
    onOpenKeyboardSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    var renamingRecord by remember { mutableStateOf<TranscriptRecord?>(null) }
    var renameText by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "История",
                color = palette.ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (keyboardActive) palette.accentSoft else palette.glassInset)
                    .border(
                        width = 1.dp,
                        color = if (keyboardActive) palette.accent else palette.glassBorder,
                        shape = CircleShape
                    )
                    .clickable(onClick = onOpenKeyboardSettings)
                    .semantics { contentDescription = "Настройки" },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Настройки клавиатуры",
                    tint = if (keyboardActive) palette.accentText else palette.inkSoft,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // Search input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.glassInset)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.inkMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text("Поиск по заголовкам, тексту и меткам...", color = palette.inkMuted, fontSize = 13.sp)
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = palette.ink, fontSize = 13.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (searchQuery.isNotEmpty()) {
                IconButton(onClick = { onSearchQueryChange("") }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Close, "Очистить", tint = palette.inkMuted, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HistoryFilter.entries.forEach { f ->
                GlassPill(
                    selected = selectedFilter == f,
                    onClick = { onSelectFilter(f) }
                ) {
                    val label = if (f == HistoryFilter.FAVORITES) "★ ${f.label}" else f.label
                    Text(
                        text = label,
                        color = if (selectedFilter == f) palette.accentText else palette.inkSoft,
                        fontSize = 12.sp,
                        fontWeight = if (selectedFilter == f) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }

        if (records.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isNotBlank()) "Ничего не найдено" else "Записей пока нет — всё сохраняется локально на устройстве.",
                    color = palette.inkMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items = records, key = { it.id }) { rec ->
                    HistoryRecordCard(
                        record = rec,
                        onOpen = { onOpenRecord(rec) },
                        onToggleFavorite = { onToggleFavorite(rec.id) },
                        onRename = {
                            renamingRecord = rec
                            renameText = rec.title
                        },
                        onDelete = { onDeleteRecord(rec.id) }
                    )
                }
            }
        }
    }

    renamingRecord?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingRecord = null },
            containerColor = palette.sheetBg,
            titleContentColor = palette.ink,
            textContentColor = palette.inkSoft,
            title = { Text("Переименовать запись") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.ink,
                        unfocusedTextColor = palette.ink,
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.glassBorder,
                        cursorColor = palette.accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        onRenameRecord(target.id, renameText)
                        renamingRecord = null
                    }
                ) {
                    Text(
                        "Сохранить",
                        color = if (renameText.isNotBlank()) palette.accentText else palette.inkMuted
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingRecord = null }) {
                    Text("Отмена", color = palette.inkMuted)
                }
            }
        )
    }
}

@Composable
private fun HistoryRecordCard(
    record: TranscriptRecord,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val preview = remember(record.words) {
        joinWordsPlain(record.words).replace(Regex("\\s+"), " ").trim().take(160)
    }
    val dateStr = remember(record.createdAtMillis) {
        SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("ru"))
            .format(Date(record.createdAtMillis))
            .replace(".", "")
    }

    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 14.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.title,
                        color = palette.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${record.source.label} · ${record.language.uppercase()} · ${formatDuration(record.durationSec)} · $dateStr",
                        color = palette.inkMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (record.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "Избранное",
                        tint = if (record.isFavorite) palette.starColor else palette.inkMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onRename, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Edit, "Переименовать", tint = palette.inkSoft, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, "Удалить", tint = palette.coralText, modifier = Modifier.size(18.dp))
                }
            }
            if (preview.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = preview,
                    color = palette.inkSoft,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (record.bookmarks.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "★ Меток: ${record.bookmarks.size}",
                    color = palette.starColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
