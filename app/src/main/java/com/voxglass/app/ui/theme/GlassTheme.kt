package com.voxglass.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkMuted: Color,
    val inkTail: Color,
    val glassFill: Color,
    val glassFillStrong: Color,
    val glassInset: Color,
    val glassBorder: Color,
    val glassBorderStrong: Color,
    val glassSpecularTop: Color,
    val accent: Color,
    val accentDeep: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val accentText: Color,
    val coral: Color,
    val coralInk: Color,
    val coralSoft: Color,
    val coralText: Color,
    val amber: Color,
    val amberSoft: Color,
    val amberText: Color,
    val orb1: Color,
    val orb2: Color,
    val orb3: Color,
    val orbRec: Color,
    val dotColor: Color,
    val divider: Color,
    val sheetBg: Color,
    val waveIdle: Color,
    val waveLive: Color,
    val waveLive2: Color,
    val wavePaused: Color,
    val wordHighlightBg: Color,
    val starColor: Color
)

val DarkGlassPalette = GlassPalette(
    isDark = true,
    bgTop = Color(0xFF050C14),
    bgMid = Color(0xFF081521),
    bgBottom = Color(0xFF0B1D2C),
    ink = Color(0xFFEEF6FC),
    inkSoft = Color(0xFFB4C9D9),
    inkMuted = Color(0xFF86A1B5),
    inkTail = Color(0xA3D4E8F6),
    glassFill = Color(0x16FFFFFF),
    glassFillStrong = Color(0x28FFFFFF),
    glassInset = Color(0x0EFFFFFF),
    glassBorder = Color(0x29FFFFFF),
    glassBorderStrong = Color(0x45FFFFFF),
    glassSpecularTop = Color(0x40FFFFFF),
    accent = Color(0xFF22D3EE),
    accentDeep = Color(0xFF0D9488),
    accentInk = Color(0xFF04131B),
    accentSoft = Color(0x2B22D3EE),
    accentText = Color(0xFF7AE8F7),
    coral = Color(0xFFF43F5E),
    coralInk = Color(0xFFFFFFFF),
    coralSoft = Color(0x33F43F5E),
    coralText = Color(0xFFFDA4AF),
    amber = Color(0xFFF59E0B),
    amberSoft = Color(0x3DF59E0B),
    amberText = Color(0xFFFCD34D),
    orb1 = Color(0x6622D3EE),
    orb2 = Color(0x590D9488),
    orb3 = Color(0x4238BDF8),
    orbRec = Color(0x75F43F5E),
    dotColor = Color(0x0AFFFFFF),
    divider = Color(0x1CFFFFFF),
    sheetBg = Color(0xFF0A1623),
    waveIdle = Color(0x70B4C9D9),
    waveLive = Color(0xFF22D3EE),
    waveLive2 = Color(0xFFF43F5E),
    wavePaused = Color(0x9EFCD34D),
    wordHighlightBg = Color(0x3D22D3EE),
    starColor = Color(0xFFFBBF24)
)

val LightGlassPalette = GlassPalette(
    isDark = false,
    bgTop = Color(0xFFDCEAF4),
    bgMid = Color(0xFFEAF2F8),
    bgBottom = Color(0xFFF3F8FC),
    ink = Color(0xFF0F172A),
    inkSoft = Color(0xFF2A3B52),
    inkMuted = Color(0xFF475A72),
    inkTail = Color(0x8F0F172A),
    glassFill = Color(0xA3FFFFFF),
    glassFillStrong = Color(0xEBFFFFFF),
    glassInset = Color(0x0E0F172A),
    glassBorder = Color(0xDBFFFFFF),
    glassBorderStrong = Color(0xFAFFFFFF),
    glassSpecularTop = Color(0xF2FFFFFF),
    accent = Color(0xFF0284C7),
    accentDeep = Color(0xFF0F766E),
    accentInk = Color(0xFFFFFFFF),
    accentSoft = Color(0x240284C7),
    accentText = Color(0xFF0369A1),
    coral = Color(0xFFE11D48),
    coralInk = Color(0xFFFFFFFF),
    coralSoft = Color(0x21E11D48),
    coralText = Color(0xFFBE123C),
    amber = Color(0xFFD97706),
    amberSoft = Color(0x38D97706),
    amberText = Color(0xFF92400E),
    orb1 = Color(0x8F5EEAD4),
    orb2 = Color(0x947DD3FC),
    orb3 = Color(0x8FFED7AA),
    orbRec = Color(0x57F43F5E),
    dotColor = Color(0x090F172A),
    divider = Color(0x1C0F172A),
    sheetBg = Color(0xFFF5FAFE),
    waveIdle = Color(0x5C2A3B52),
    waveLive = Color(0xFF0284C7),
    waveLive2 = Color(0xFFE11D48),
    wavePaused = Color(0xB8D97706),
    wordHighlightBg = Color(0x2E0284C7),
    starColor = Color(0xFFD97706)
)

val LocalGlassPalette = staticCompositionLocalOf { DarkGlassPalette }

private val VoxTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun VoxGlassTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkGlassPalette else LightGlassPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentInk,
            secondary = palette.accentDeep,
            background = palette.bgTop,
            surface = palette.sheetBg,
            onBackground = palette.ink,
            onSurface = palette.ink,
            error = palette.coral
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentInk,
            secondary = palette.accentDeep,
            background = palette.bgTop,
            surface = palette.sheetBg,
            onBackground = palette.ink,
            onSurface = palette.ink,
            error = palette.coral
        )
    }

    CompositionLocalProvider(LocalGlassPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VoxTypography,
            content = content
        )
    }
}
