package com.tara.browser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.tara.browser.R
import kotlin.math.max

// ---------------------------------------------------------------------------
// Palette — ported from Tara Browser's design tokens (Android/iOS palette).
// The app has no loud brand colour: calm neutral grounds, one ink accent and
// the green "Nebelwald" fog behind the spaces overview.
// ---------------------------------------------------------------------------

val AccentLight = Color(0xFF161917)
val AccentDark = Color(0xFFF2F4F3)
val OnAccentLight = Color(0xFFFFFFFF)
val OnAccentDark = Color(0xFF000000)

val BackgroundLight = Color(0xFFF8FAF9)
val BackgroundDark = Color(0xFF1A1D1B)
val SpaceLight = Color(0xFFF3F5F4)
val SpaceDark = Color(0xFF161917)
val GroupedLight = Color(0xFFF2F4F3)
val GroupedDark = Color(0xFF161917)
val SheetLight = Color(0xFFFFFFFF)
val SheetDark = Color(0xFF1A1D1B)
val CellLight = Color(0xFFFFFFFF)
val CellDark = Color(0xFF1E2220)
val InkLight = Color(0xFF000000)
val InkDark = Color(0xFFFFFFFF)
val LiftLight = Color.Black.copy(alpha = 0.06f)
val LiftDark = Color.White.copy(alpha = 0.07f)
val ChromeLight = Color(0xFFF6F8F7)
val ChromeDark = Color(0xFF323835)
val SeparatorLight = Color.Black.copy(alpha = 0.07f)
val SeparatorDark = Color.White.copy(alpha = 0.08f)
val ErrorLight = Color(0xFFBA1A1A)
val ErrorDark = Color(0xFFFFB4AB)

private val LiftOpaqueLight = Color(0xFFE9EBEA)
private val LiftOpaqueDark = Color(0xFF2A2C2B)
private val HighestLight = Color(0xFFDFE1E0)
private val HighestDark = Color(0xFF353836)
private val InkQuietLight = Color(0xFF636464)
private val InkQuietDark = Color(0xFFA3A5A4)
private val OutlineLight = Color(0xFF8A8C8B)
private val OutlineDark = Color(0xFF8A8C8B)
private val OutlineVariantLight = Color(0xFFE7E9E8)
private val OutlineVariantDark = Color(0xFF2C2F2D)
val FaviconPlaceholderLight = Color(0xFFE4E4E9)
val FaviconPlaceholderDark = Color(0xFF2C2C2E)

/** Nebelwald (green fog) backdrop colors from the Tara design system. */
object Nebelwald {
    val Fog = Color(0xFF6C987B)
    val Light = Color(0xFFDFECDF)
    val Accent = Color(0xFF528163)
    val BaseLight = Color(0xFFF8FAF9)
    val BaseDark = Color(0xFF0F1411)

    fun base(dark: Boolean): Color = if (dark) BaseDark else BaseLight
}

private val ZenLightScheme = lightColorScheme(
    primary = AccentLight,
    onPrimary = OnAccentLight,
    primaryContainer = LiftOpaqueLight,
    onPrimaryContainer = InkLight,
    inversePrimary = AccentDark,
    secondary = InkQuietLight,
    onSecondary = OnAccentLight,
    secondaryContainer = LiftLight,
    onSecondaryContainer = InkLight,
    tertiary = InkQuietLight,
    onTertiary = OnAccentLight,
    tertiaryContainer = LiftOpaqueLight,
    onTertiaryContainer = InkLight,
    background = BackgroundLight,
    onBackground = InkLight,
    surface = BackgroundLight,
    onSurface = InkLight,
    surfaceVariant = LiftOpaqueLight,
    onSurfaceVariant = InkQuietLight,
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF2B2D2C),
    inverseOnSurface = GroupedLight,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    scrim = Color.Black,
    surfaceBright = CellLight,
    surfaceDim = SpaceLight,
    surfaceContainerLowest = CellLight,
    surfaceContainerLow = SheetLight,
    surfaceContainer = GroupedLight,
    surfaceContainerHigh = LiftOpaqueLight,
    surfaceContainerHighest = HighestLight,
)

private val ZenDarkScheme = darkColorScheme(
    primary = AccentDark,
    onPrimary = OnAccentDark,
    primaryContainer = LiftOpaqueDark,
    onPrimaryContainer = InkDark,
    inversePrimary = AccentLight,
    secondary = InkQuietDark,
    onSecondary = OnAccentDark,
    secondaryContainer = LiftDark,
    onSecondaryContainer = InkDark,
    tertiary = InkQuietDark,
    onTertiary = OnAccentDark,
    tertiaryContainer = LiftOpaqueDark,
    onTertiaryContainer = InkDark,
    background = BackgroundDark,
    onBackground = InkDark,
    surface = BackgroundDark,
    onSurface = InkDark,
    surfaceVariant = LiftOpaqueDark,
    onSurfaceVariant = InkQuietDark,
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE2E4E3),
    inverseOnSurface = BackgroundDark,
    error = ErrorDark,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    scrim = Color.Black,
    surfaceBright = CellDark,
    surfaceDim = SpaceDark,
    surfaceContainerLowest = SpaceDark,
    surfaceContainerLow = SheetDark,
    surfaceContainer = GroupedDark,
    surfaceContainerHigh = LiftOpaqueDark,
    surfaceContainerHighest = HighestDark,
)

/** True-black palette for OLED panels: pure #000000 grounds, near-black cards. */
private val ZenAmoledScheme = darkColorScheme(
    primary = AccentDark,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF1F1F1F),
    onPrimaryContainer = Color.White,
    inversePrimary = AccentLight,
    secondary = InkQuietDark,
    onSecondary = Color.Black,
    secondaryContainer = LiftDark,
    onSecondaryContainer = Color.White,
    tertiary = InkQuietDark,
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF1F1F1F),
    onTertiaryContainer = Color.White,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF141414),
    onSurfaceVariant = InkQuietDark,
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE2E4E3),
    inverseOnSurface = Color.Black,
    error = ErrorDark,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = OutlineDark,
    outlineVariant = Color(0xFF242424),
    scrim = Color.Black,
    surfaceBright = Color(0xFF161616),
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF0C0C0C),
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1C1C1C),
)

@Immutable
class ZenColors(
    val paper: Color,
    val background: Color,
    val ink: Color,
    val lift: Color,
    val accent: Color,
    val isDark: Boolean,
    val sheet: Color,
    val grouped: Color,
    val cell: Color,
    val separator: Color,
    val space: Color,
    val chrome: Color,
    val isAmoled: Boolean = false,
) {
    val ink60: Color get() = ink.copy(alpha = 0.6f)
    val ink55: Color get() = ink.copy(alpha = 0.55f)
    val ink48: Color get() = ink.copy(alpha = 0.48f)
    val ink45: Color get() = ink.copy(alpha = 0.45f)
    val ink38: Color get() = ink.copy(alpha = 0.38f)
    val ink35: Color get() = ink.copy(alpha = 0.35f)
    val ink28: Color get() = ink.copy(alpha = 0.28f)
    val ink6: Color get() = ink.copy(alpha = 0.06f)
}

fun zenColors(isDark: Boolean, amoled: Boolean = false): ZenColors = if (isDark && amoled) {
    ZenColors(
        paper = Color.Black,
        background = Color.Black,
        ink = InkDark,
        lift = LiftDark,
        accent = AccentDark,
        isDark = true,
        sheet = Color(0xFF050505),
        grouped = Color.Black,
        cell = Color(0xFF0E0E0E),
        separator = SeparatorDark,
        space = Color.Black,
        chrome = Color(0xFF1B1B1B),
        isAmoled = true,
    )
} else if (isDark) {
    ZenColors(
        paper = OnAccentDark,
        background = BackgroundDark,
        ink = InkDark,
        lift = LiftDark,
        accent = AccentDark,
        isDark = true,
        sheet = SheetDark,
        grouped = GroupedDark,
        cell = CellDark,
        separator = SeparatorDark,
        space = SpaceDark,
        chrome = ChromeDark,
    )
} else {
    ZenColors(
        paper = OnAccentLight,
        background = BackgroundLight,
        ink = InkLight,
        lift = LiftLight,
        accent = AccentLight,
        isDark = false,
        sheet = SheetLight,
        grouped = GroupedLight,
        cell = CellLight,
        separator = SeparatorLight,
        space = SpaceLight,
        chrome = ChromeLight,
    )
}

val LocalZenColors = compositionLocalOf { zenColors(false) }

/**
 * App typeface: Maple Mono NF (the Nerd Font build of Maple Mono), bundled in
 * `res/font`. Every style in the app — Compose and Material components alike —
 * reads this one family, so changing the font is a one-line swap here.
 */
val MapleMonoNF: FontFamily = FontFamily(
    Font(R.font.maple_mono_nf_regular, FontWeight.Normal),
    Font(R.font.maple_mono_nf_medium, FontWeight.Medium),
    Font(R.font.maple_mono_nf_semibold, FontWeight.SemiBold),
    Font(R.font.maple_mono_nf_bold, FontWeight.Bold),
)

private val BaseTypography = Typography()
private fun Typography.withFamily(family: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

private val TaraTypography = BaseTypography.withFamily(MapleMonoNF)

@Composable
fun ZenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    amoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = when {
        darkTheme && amoled -> ZenAmoledScheme
        darkTheme -> ZenDarkScheme
        else -> ZenLightScheme
    }
    CompositionLocalProvider(LocalZenColors provides zenColors(darkTheme, amoled)) {
        MaterialTheme(
            colorScheme = scheme,
            typography = TaraTypography,
            content = content,
        )
    }
}

/** Typography tokens from the Tara design system (system font). */
@Immutable
object ZenType {
    val appName = TextStyle(
        fontFamily = MapleMonoNF,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        letterSpacing = (-0.5).sp,
    )

    val spaceTitle = TextStyle(
        fontFamily = MapleMonoNF,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
    )

    val tabTitle = TextStyle(
        fontFamily = MapleMonoNF,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
    )

    val body = TextStyle(
        fontFamily = MapleMonoNF,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
    )

    val deviceHeader = TextStyle(
        fontFamily = MapleMonoNF,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.6.sp,
    )
}

/**
 * The "Nebelwald" backdrop of the spaces overview: a soft green fog with a
 * light core over a quiet base. Drawn with radial gradients so it works on
 * every API level without blur.
 */
@Composable
fun NebelwaldBackground(
    modifier: Modifier = Modifier,
    dark: Boolean = LocalZenColors.current.isDark,
    amoled: Boolean = LocalZenColors.current.isAmoled,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (amoled) Color.Black else Nebelwald.base(dark))
            .drawWithCache {
                // The fog gradient is built once per size/theme, not per draw.
                val w = size.width
                val h = size.height
                val radius = max(w, h) * 0.85f
                val core = when {
                    amoled -> Nebelwald.Fog.copy(alpha = 0.13f)
                    dark -> Nebelwald.Fog.copy(alpha = 0.32f)
                    else -> Nebelwald.Light.copy(alpha = 0.85f)
                }
                val mid = when {
                    amoled -> Nebelwald.Accent.copy(alpha = 0.05f)
                    dark -> Nebelwald.Accent.copy(alpha = 0.15f)
                    else -> Nebelwald.Fog.copy(alpha = 0.18f)
                }
                val brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to core,
                        0.45f to mid,
                        1.0f to Color.Transparent,
                    ),
                    center = Offset(w * 0.5f, h * 0.42f),
                    radius = radius,
                )
                onDrawBehind { drawRect(brush) }
            },
    )
}

/** App mark — same art as the launcher icon. */
@Composable
fun ZenMark(size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_app_mark),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f)),
    )
}

/** Localised brand colors for the current theme. */
val zen: ZenColors
    @Composable
    get() = LocalZenColors.current
