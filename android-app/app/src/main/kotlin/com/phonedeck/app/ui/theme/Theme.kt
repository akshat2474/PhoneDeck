package com.phonedeck.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.phonedeck.app.R

/**
 * Atmospheric Craft × Unslop design tokens:
 * Warm obsidian neutrals, cream ink, 8% hairlines, and one surgical ember accent.
 */
object DeckColors {
    val Canvas = Color(0xFF0A0A0B)
    val SurfaceRecessed = Color(0xFF0E0E10)
    val Surface = Color(0xFF131316)
    val SurfaceRaised = Color(0xFF1B1B1F)
    val SurfacePressed = Color(0xFF0F0F12)

    val Hairline = Color(0x14EFE9DE)       // 8% warm cream
    val HairlineStrong = Color(0x29EFE9DE) // 16% warm cream
    val MachinedEdge = Color(0x14FFFFFF)   // subtle 1px top bezel catchlight

    val InkPrimary = Color(0xFFEFE9DE)     // warm cream ink
    val InkSecondary = Color(0xFF9F9990)   // secondary warm neutral
    val InkMuted = Color(0xFF6F6A63)       // quiet metadata & icons

    val Ember = Color(0xFFFF5A1F)          // single surgical hardware accent
    val SemanticPositive = Color(0xFF4CC38A)
    val SemanticNegative = Color(0xFFE5484D)
    val SemanticCaution = Color(0xFFD99B3C)
}

object DeckMotion {
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    const val FastMs = 140
    const val StandardMs = 220
    const val EnterMs = 320
}

object DeckFonts {
    val Editorial = FontFamily(
        Font(R.font.newsreader_regular, FontWeight.Normal),
        Font(R.font.newsreader_medium, FontWeight.Medium)
    )

    val Interface = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_medium, FontWeight.Medium),
        Font(R.font.instrument_sans_semibold, FontWeight.SemiBold)
    )

    val Mono = FontFamily(
        Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_medium, FontWeight.Medium)
    )
}

private val DeckColorScheme = darkColorScheme(
    primary = DeckColors.InkPrimary,
    onPrimary = DeckColors.Canvas,
    secondary = DeckColors.Ember,
    onSecondary = DeckColors.Canvas,
    tertiary = DeckColors.SemanticPositive,
    background = DeckColors.Canvas,
    onBackground = DeckColors.InkPrimary,
    surface = DeckColors.Surface,
    onSurface = DeckColors.InkPrimary,
    surfaceVariant = DeckColors.SurfaceRaised,
    onSurfaceVariant = DeckColors.InkSecondary,
    outline = DeckColors.HairlineStrong,
    error = DeckColors.SemanticNegative
)

private val DeckTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = DeckFonts.Editorial,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    labelMedium = TextStyle(
        fontFamily = DeckFonts.Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = DeckFonts.Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun PhoneDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DeckColorScheme,
        typography = DeckTypography,
        content = content
    )
}
