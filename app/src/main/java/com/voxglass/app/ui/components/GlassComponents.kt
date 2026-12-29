package com.voxglass.app.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxglass.app.ui.theme.LocalGlassPalette

enum class AppTab(val label: String, val icon: ImageVector) {
    STREAM("Поток", Icons.Rounded.GraphicEq),
    FILES("Файлы", Icons.Rounded.FolderOpen),
    HISTORY("История", Icons.Rounded.History)
}

@Composable
fun AuroraGlassBackground(
    isRecording: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalGlassPalette.current
    val orb3Color by animateColorAsState(
        targetValue = if (isRecording) palette.orbRec else palette.orb3,
        animationSpec = tween(durationMillis = 600),
        label = "orb3Color"
    )
    val recScale by animateFloatAsState(
        targetValue = if (isRecording) 1.15f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "recScale"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.bgTop, palette.bgMid, palette.bgBottom)
                )
            )
    ) {
        val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.fillMaxSize().blur(58.dp)
        } else {
            Modifier.fillMaxSize()
        }

        Canvas(modifier = blurModifier) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.orb1, Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.10f),
                    radius = w * 0.65f
                ),
                center = Offset(w * 0.14f, h * 0.10f),
                radius = w * 0.65f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.orb2, Color.Transparent),
                    center = Offset(w * 0.90f, h * 0.36f),
                    radius = w * 0.72f
                ),
                center = Offset(w * 0.90f, h * 0.36f),
                radius = w * 0.72f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb3Color, Color.Transparent),
                    center = Offset(w * 0.45f, h * 0.92f),
                    radius = w * 0.62f * recScale
                ),
                center = Offset(w * 0.45f, h * 0.92f),
                radius = w * 0.62f * recScale
            )
        }

        // Subtle Arctic dot texture
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 28.dp.toPx()
            var y = step / 2f
            while (y < size.height) {
                var x = step / 2f
                while (x < size.width) {
                    drawCircle(
                        color = palette.dotColor,
                        radius = 1.1.dp.toPx(),
                        center = Offset(x, y)
                    )
                    x += step
                }
                y += step
            }
        }

        content()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    strong: Boolean = false,
    contentPadding: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalGlassPalette.current
    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            if (strong) palette.glassBorderStrong else palette.glassSpecularTop,
            palette.glassBorder,
            palette.glassBorder.copy(alpha = palette.glassBorder.alpha * 0.55f)
        )
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (strong) palette.glassFillStrong else palette.glassFill)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun GlassPill(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectedColor: Color? = null,
    content: @Composable () -> Unit
) {
    val palette = LocalGlassPalette.current
    val bg by animateColorAsState(
        targetValue = when {
            selected && selectedColor != null -> selectedColor
            selected -> palette.accentSoft
            else -> palette.glassInset
        },
        animationSpec = tween(180),
        label = "pillBg"
    )
    val border = if (selected) palette.glassBorderStrong else palette.glassBorder
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun GlassBottomNav(
    selectedTab: AppTab,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        strong = false,
        contentPadding = 6.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppTab.entries.forEach { tab ->
                val isSelected = tab == selectedTab
                val bg by animateColorAsState(
                    targetValue = if (isSelected) palette.accentSoft else Color.Transparent,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "tabBg"
                )
                val tint by animateColorAsState(
                    targetValue = if (isSelected) palette.accentText else palette.inkMuted,
                    animationSpec = tween(180),
                    label = "tabTint"
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(bg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(tab) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.label,
                        color = tint,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun RejectionNoticeCard(
    isNoSpeech: Boolean,
    detectedLang: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = false,
        contentPadding = 16.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (isNoSpeech) palette.accentSoft else palette.amberSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isNoSpeech) Icons.Rounded.GraphicEq else Icons.Rounded.Translate,
                    contentDescription = null,
                    tint = if (isNoSpeech) palette.accentText else palette.amberText,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (isNoSpeech) "Речь не обнаружена" else "Не удалось распознать речь",
                color = palette.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = if (isNoSpeech) {
                    "В записи не найдено разборчивой речи — проверьте громкость или микрофон."
                } else {
                    buildString {
                        append("Поддерживаются только русский и английский языки.")
                        if (!detectedLang.isNullOrBlank() && detectedLang != "other") {
                            append(" Обнаружен другой язык (${detectedLang.uppercase()}).")
                        }
                    }
                },
                color = palette.inkSoft,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            GlassPill(selected = false, onClick = onDismiss) {
                Text("Понятно", color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun ModelInstallScreen(
    progress: Float,
    statusLabel: String,
    errorMessage: String?,
    onRetry: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            strong = true,
            contentPadding = 24.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            if (errorMessage != null) palette.coralSoft else palette.accentSoft
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (errorMessage != null) Icons.Rounded.WarningAmber else Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (errorMessage != null) palette.coralText else palette.accentText,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    text = "VoxGlass",
                    color = palette.ink,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Офлайн-распознавание русской и английской речи",
                    color = palette.inkSoft,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(22.dp))
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        color = palette.coralText,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.accentInk
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("Повторить")
                    }
                } else {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = palette.accent,
                        trackColor = palette.glassInset,
                        strokeCap = StrokeCap.Round
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = statusLabel,
                        color = palette.inkMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Подготовка выполняется один раз · далее 100% офлайн",
                        color = palette.inkMuted.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun SyncModalSheetSystemBars(isDarkTheme: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            ?: return@SideEffect
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !isDarkTheme
        controller.isAppearanceLightNavigationBars = !isDarkTheme
    }
}
