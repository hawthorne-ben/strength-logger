package com.strengthlogger.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.strengthlogger.app.R

// A training logbook. What matters shows in ink, size or inversion:
//   pencil (grey)  planned, secondary
//   ink            done, primary
//   inverted       happening now, or a record
//   red            resting past the target, and nothing else
//   ochre          something that has needed attention for a while
// Structure comes from thin rules and space rather than boxes.

private val Serif = FontFamily(Font(R.font.stix_regular), Font(R.font.stix_medium, FontWeight.Medium))
private val Sans = FontFamily(
    Font(R.font.geist_regular), Font(R.font.geist_medium, FontWeight.Medium), Font(R.font.geist_semibold, FontWeight.SemiBold),
)

/** Space between the edge of the screen and everything on it. */
val MARGIN = 20.dp
val BoxShape = RoundedCornerShape(3.dp)

/** The bars that lie over the bottom of the page. */
val FloatShape = RoundedCornerShape(28.dp)

private fun scheme(dark: Boolean, ground: Color, raised: Color, ink: Color, pencil: Color, rule: Color) =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = ink, onPrimary = ground, background = ground, onBackground = ink,
        surface = ground, onSurface = ink, onSurfaceVariant = pencil,
        surfaceContainer = raised, surfaceContainerHigh = raised, surfaceTint = ground,
        outline = pencil, outlineVariant = rule,
    )

private val Light = scheme(false, Color(0xFFF8F8F7), Color(0xFFFFFFFF), Color(0xFF121212), Color(0xFF6B6B69), Color(0xFFDCDCDA))
private val Dark = scheme(true, Color(0xFF0B0B0B), Color(0xFF171717), Color(0xFFF2F2F0), Color(0xFF8F8F8C), Color(0xFF2A2A29))

/** Behind white text, in light and dark alike. */
val Late = Color(0xFFC4261D)

/** For text and marks on the background. */
val attention @Composable get() = if (isSystemInDarkTheme()) Color(0xFFD9A03A) else Color(0xFF8F5F00)

val colors @Composable get() = MaterialTheme.colorScheme
val type @Composable get() = MaterialTheme.typography

private fun serif(size: Int, line: Int, tracking: Double = -0.01) =
    TextStyle(fontFamily = Serif, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.em, fontFeatureSettings = "lnum")

private fun sans(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Sans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "tnum")

private val Type = Typography(
    displayLarge = serif(84, 84, -0.03),   // the one figure a screen is about
    displaySmall = serif(44, 48, -0.02),   // the rest timer
    headlineLarge = serif(34, 38, -0.015), // opening sentence, page title
    headlineMedium = serif(28, 32),        // figures in a row
    headlineSmall = serif(23, 28),         // names of workouts and exercises
    titleLarge = sans(20, 24, FontWeight.Medium), // weights and reps
    titleMedium = sans(16, 22, FontWeight.Medium),
    bodyLarge = sans(16, 23), bodyMedium = sans(14, 20), bodySmall = sans(13, 18),
    labelLarge = sans(15, 20, FontWeight.Medium), labelSmall = sans(12, 16),
)

@Composable
fun StrengthTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) Dark else Light
    MaterialTheme(scheme, typography = Type) {
        CompositionLocalProvider(
            LocalTextSelectionColors provides TextSelectionColors(scheme.primary, scheme.primary.copy(alpha = 0.18f)),
            content = content,
        )
    }
}
