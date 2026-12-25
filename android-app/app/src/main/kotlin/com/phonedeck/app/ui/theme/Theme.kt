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
 * Nothing / Dot-Matrix Hardware Console tokens:
 * Pure OLED black canvas, stark cold-white monochrome surfaces, exposed structural grid hairlines,
 * and one surgical Nothing Red (#D71921) hardware accent.
 */
object DeckColors {
    val Canvas = Color(0xFF000000)          // true OLED pitch black
    val SurfaceRecessed = Color(0xFF09090B) // recessed hardware well
    val Surface = Color(0xFF111115)         // matte dark module body
    val SurfaceRaised = Color(0xFF18181D)   // elevated / hovered state
    val SurfacePressed = Color(0xFF0A0A0D)  // depressed socket
    val SurfaceInverted = Color(0xFFF4F4F6) // stark white hardware inversion

    val Hairline = Color(0xFF1A1A20)        // whisper-quiet graphite seam on OLED black
    val HairlineStrong = Color(0xFF282830)  // subtle elevated sheet / active focus edge
    val MachinedEdge = Color(0x0DFFFFFF)    // subtle 1px top bezel edge
    val DotDim = Color(0xFF15151A)          // quiet dot-matrix backdrop cell
    val DotMid = Color(0xFF282830)          // mid dot-matrix structural cell

    val InkPrimary = Color(0xFFF4F4F6)      // crisp neutral cold white
    val InkSecondary = Color(0xFF9C9CA6)    // instrument technical grey
    val InkMuted = Color(0xFF5D5D66)        // index codes & muted meta

    val SignalRed = Color(0xFFD71921)       // Nothing Red surgical accent
    val Ember = SignalRed                   // unified single accent across all views
    val SemanticPositive = Color(0xFF2DD483)
    val SemanticNegative = Color(0xFFD71921)
    val SemanticCaution = Color(0xFFE5A024)
}

object DeckMotion {
    val EaseOut = CubicBezierEasing(0.20f, 1f, 0.34f, 1f)
    const val FastMs = 110
    const val StandardMs = 190
    const val EnterMs = 280
}

object DeckFonts {
    val Interface = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_medium, FontWeight.Medium),
        Font(R.font.instrument_sans_semibold, FontWeight.SemiBold)
    )

    // No serif anywhere — headlines use crisp geometric grotesk to match industrial hardware.
    val Editorial = Interface

    val Mono = FontFamily(
        Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_medium, FontWeight.Medium)
    )
}

private val DeckColorScheme = darkColorScheme(
    primary = DeckColors.InkPrimary,
    onPrimary = DeckColors.Canvas,
    secondary = DeckColors.SignalRed,
    onSecondary = DeckColors.InkPrimary,
    tertiary = DeckColors.SemanticPositive,
    background = DeckColors.Canvas,
    onBackground = DeckColors.InkPrimary,
    surface = DeckColors.Surface,
    onSurface = DeckColors.InkPrimary,
    surfaceVariant = DeckColors.SurfaceRaised,
    onSurfaceVariant = DeckColors.InkSecondary,
    outline = DeckColors.HairlineStrong,
    error = DeckColors.SignalRed
)

private val DeckTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.3).sp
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
