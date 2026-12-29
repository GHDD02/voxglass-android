package com.voxglass.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.data.ExportFormat
import com.voxglass.app.data.ExportFormatter
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.ui.components.GlassPill
import com.voxglass.app.ui.theme.LocalGlassPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    record: TranscriptRecord,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String, ExportFormat) -> Unit,
    onSave: (String, ExportFormat) -> Unit
) {
    val palette = LocalGlassPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var format by remember { mutableStateOf(ExportFormat.MARKDOWN) }
    var includeTimestamps by remember { mutableStateOf(true) }
    var includeBookmarks by remember { mutableStateOf(true) }

    val preview = remember(record, format, includeTimestamps, includeBookmarks) {
        ExportFormatter.format(record, format, includeTimestamps, includeBookmarks)
    }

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
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            Text(
                text = "Экспорт расшифровки",
                color = palette.ink,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ExportFormat.entries.forEach { item ->
                    val shortLabel = if (item == ExportFormat.MARKDOWN) "MD" else item.label
                    GlassPill(
                        selected = format == item,
                        onClick = { format = item },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = shortLabel,
                            color = if (format == item) palette.accentText else palette.inkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            if (format == ExportFormat.TXT || format == ExportFormat.MARKDOWN) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Таймкоды абзацев", color = palette.inkSoft, fontSize = 13.sp)
                    Switch(
                        checked = includeTimestamps,
                        onCheckedChange = { includeTimestamps = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.accentInk,
                            checkedTrackColor = palette.accent
                        )
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Раздел ★ Закладки (${record.bookmarks.size})", color = palette.inkSoft, fontSize = 13.sp)
                    Switch(
                        checked = includeBookmarks,
                        onCheckedChange = { includeBookmarks = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.accentInk,
                            checkedTrackColor = palette.accent
                        )
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = when {
                    preview.isEmpty() -> "Текст пока пуст."
                    preview.length > 1400 -> preview.take(1400) + "\n…"
                    else -> preview
                },
                color = palette.inkSoft,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 90.dp, max = 180.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassInset)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            )

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onCopy(preview) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.glassFillStrong,
                        contentColor = palette.ink
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(5.dp))
                    Text("Копия", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onShare(preview, format) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.glassFillStrong,
                        contentColor = palette.ink
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null)
                    Spacer(Modifier.width(5.dp))
                    Text("Поделиться", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onSave(preview, format) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.accentInk
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Сохранить как .${format.extension}", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
