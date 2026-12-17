package com.wetube.app.ui

import com.wetube.app.data.t
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.wetube.app.R
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

val Teal = Color(0xFF14A3A1)
/** Amber of the play triangle in the logo. */
val Amber = Color(0xFFF2A72B)
val Sun = Amber

/** Neutrals taken from the logo: deep ink teal and cream, instead of plain greys. */
private val Ink = Color(0xFF0E1B1C)
private val Cream = Color(0xFFF3E9D6)
private val Mist = Color(0xFF8FA5A2)

/** Accent choices: name, dark-theme tone, light-theme tone. */
val Accents = listOf(
    Triple(t("كهرماني", "Amber"), Amber, Color(0xFF9A5A00)),
    Triple(t("فيروزي", "Teal"), Color(0xFF14A3A1), Color(0xFF00696A)),
    Triple(t("أزرق", "Blue"), Color(0xFF6EA8FF), Color(0xFF1F5FBF)),
    Triple(t("بنفسجي", "Purple"), Color(0xFFB79CFF), Color(0xFF6A3FC8)),
    Triple(t("برتقالي", "Orange"), Color(0xFFFFA65C), Color(0xFFB45309)),
    Triple(t("وردي", "Pink"), Color(0xFFFF8FB8), Color(0xFFBE185D)),
)

private fun darkScheme(primary: Color) = darkColorScheme(
    primary = primary,
    onPrimary = Ink,
    primaryContainer = primary.copy(alpha = 0.22f).compositeOver(Ink),
    onPrimaryContainer = Cream,
    secondaryContainer = primary.copy(alpha = 0.22f).compositeOver(Ink),
    onSecondaryContainer = Cream,
    secondary = primary,
    onSecondary = Ink,
    background = Ink,
    onBackground = Cream,
    surface = Ink,
    onSurface = Cream,
    surfaceVariant = Color(0xFF162A2B),
    onSurfaceVariant = Mist,
    surfaceContainer = Color(0xFF122324),
    surfaceContainerHigh = Color(0xFF162A2B),
    surfaceContainerHighest = Color(0xFF1D3435),
    outline = Color(0xFF3A5254),
    outlineVariant = Color(0xFF22393A),
    surfaceContainerLow = Color(0xFF112021),
    surfaceContainerLowest = Color(0xFF0A1415),
    surfaceBright = Color(0xFF1D3435),
    surfaceDim = Ink,
    surfaceTint = Color.Transparent,
    error = Color(0xFFFF8A80),
)

private fun lightScheme(primary: Color) = androidx.compose.material3.lightColorScheme(
    primary = primary,
    onPrimary = Color.White,
    primaryContainer = primary.copy(alpha = 0.16f).compositeOver(Color.White),
    onPrimaryContainer = Color(0xFF13292A),
    secondaryContainer = primary.copy(alpha = 0.16f).compositeOver(Color(0xFFFBF7EF)),
    onSecondaryContainer = Color(0xFF13292A),
    secondary = primary,
    onSecondary = Color.White,
    background = Color(0xFFFBF7EF),
    onBackground = Color(0xFF13292A),
    surface = Color(0xFFFBF7EF),
    onSurface = Color(0xFF13292A),
    surfaceVariant = Color(0xFFF1EADC),
    onSurfaceVariant = Color(0xFF5C6E6C),
    surfaceContainer = Color(0xFFF5EFE3),
    surfaceContainerHigh = Color(0xFFF1EADC),
    surfaceContainerHighest = Color(0xFFE8DFCD),
    outline = Color(0xFF8A9896),
    outlineVariant = Color(0xFFE3DACA),
    surfaceContainerLow = Color(0xFFF8F3EA),
    surfaceContainerLowest = Color.White,
    surfaceTint = Color.Transparent,
    error = Color(0xFFBA1A1A),
)

/** Cairo: a clean Arabic + Latin typeface (OFL), bundled as a variable font. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Cairo = FontFamily(
    listOf(400, 500, 600, 700, 800, 900).map { w ->
        Font(R.font.cairo, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

private fun TextStyle.cairo() = copy(fontFamily = Cairo)

private val base = Typography()
private val typography = Typography(
    displayLarge = base.displayLarge.cairo(), displayMedium = base.displayMedium.cairo(), displaySmall = base.displaySmall.cairo(),
    headlineLarge = base.headlineLarge.cairo(), headlineMedium = base.headlineMedium.cairo(), headlineSmall = base.headlineSmall.cairo(),
    titleLarge = base.titleLarge.cairo(), titleMedium = base.titleMedium.cairo(), titleSmall = base.titleSmall.cairo(),
    bodyLarge = base.bodyLarge.cairo(), bodyMedium = base.bodyMedium.cairo(), bodySmall = base.bodySmall.cairo(),
    labelLarge = base.labelLarge.cairo(), labelMedium = base.labelMedium.cairo(), labelSmall = base.labelSmall.cairo(),
)

@Composable
fun WeTubeTheme(content: @Composable () -> Unit) {
    val mode by com.wetube.app.data.Settings.theme.collectAsState()
    val accent by com.wetube.app.data.Settings.accent.collectAsState()
    val dark = when (mode) { 1 -> false; 2 -> androidx.compose.foundation.isSystemInDarkTheme(); else -> true }
    val a = Accents.getOrElse(accent) { Accents[0] }
    val scheme = when {
        mode == 3 -> darkScheme(a.second).copy(
            background = Color.Black, surface = Color.Black,
            surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF0E0E0E), surfaceContainerHigh = Color(0xFF161616),
            surfaceContainerHighest = Color(0xFF1E1E1E), surfaceVariant = Color(0xFF1A1A1A),
            primaryContainer = a.second.copy(alpha = 0.22f).compositeOver(Color.Black),
            secondaryContainer = a.second.copy(alpha = 0.22f).compositeOver(Color.Black),
            outlineVariant = Color(0xFF1E2A2A),
        )
        dark -> darkScheme(a.second)
        else -> lightScheme(a.third)
    }
    MaterialTheme(colorScheme = scheme, typography = if (com.wetube.app.data.Settings.isEnglish) base else typography) {
        // The interface is in Arabic, so lay it out right-to-left everywhere.
        CompositionLocalProvider(
            LocalLayoutDirection provides if (com.wetube.app.data.Settings.isEnglish) LayoutDirection.Ltr else LayoutDirection.Rtl,
            content = content,
        )
    }
}
