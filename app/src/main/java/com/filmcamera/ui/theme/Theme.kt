package com.filmcamera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalDensity

/**
 * Visual language (spec §11.3). Camera screen: dark-only, no dynamic colour
 * (coloured UI next to viewfinder skews colour judgement). Settings/library
 * sheets may follow system theme (M6); camera tokens frozen here.
 */
object FilmTokens {
    /**
     * Typography system (owner decision): Caveat handwriting for TITLES only
     * (screen/sheet titles, film names — see FilmInfoContent), clean system sans
     * (SF-like) for everything below the title. No monospace anywhere.
     */
    /** Caveat handwriting — titles/display labels (open-licence Google Fonts). */
    @Composable
    fun displayFont(): FontFamily = FontFamily(Font(com.filmcamera.R.font.caveat))

    /** Title style companion: handwriting at a given size. */
    @Composable
    fun titleStyle(size: androidx.compose.ui.unit.TextUnit) =
        TextStyle(fontFamily = displayFont(), fontSize = size)

    val Bg = Color(0xFF000000)          // AMOLED pure black
    val Surface = Color(0xFF000000)     // AMOLED pure black (was #0B0B0C)
    val SurfaceHigh = Color(0xFF101012) // cards/chips on black
    val OnSurface = Color(0xFFF0F0F2)
    val OnSurfaceMuted = Color(0xFFA4A4AB)
    val Outline = Color(0xFF3B3B41)
    val Shutter = Color(0xFFFFFFFF)
    val Alert = Color(0xFFFFB547)
    val Error = Color(0xFFFF6B5E)

    /** Body text style used by iOS-style settings rows. */
    val BodyStyle = TextStyle(fontFamily = FontFamily.Default, fontSize = 15.sp, lineHeight = 21.sp)

    /** Caption/meta sentences (footers, hints, licence text): plain sans, no tracking. */
    val CaptionStyle = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp)

    // Data labels (EV, lens mm, ISO, frame numbers, roll headers): Apple-style sans —
    // tabular numbers via fontFeatureSettings so digits still align like a data readout,
    // without the typewriter look of monospace. Slight tracking, medium weight.
    val DataTextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 12.sp, lineHeight = 16.sp,
        letterSpacing = 0.48.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
}

private val CameraColorScheme = darkColorScheme(
    primary = Color(0xFFE8A87C), // Portra apricot default accent (no Material purple anywhere)
    onPrimary = Color.Black,
    background = FilmTokens.Bg,
    surface = FilmTokens.Surface,
    surfaceVariant = FilmTokens.SurfaceHigh,
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF1C1C1E),
    surfaceContainerLow = Color(0xFF101012),
    surfaceContainerLowest = Color.Black,
    onBackground = FilmTokens.OnSurface,
    onSurface = FilmTokens.OnSurface,
    onSurfaceVariant = FilmTokens.OnSurfaceMuted,
)

private val CameraShapes = Shapes(
    // Rounded everything (owner request): generous radii on all component scales.
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp), // cards
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp), // bottom sheets / pills
)

private val CameraTypography = Typography(
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 30.sp, lineHeight = 36.sp),
)

/** Top inset clearing BOTH status bar and punch-hole cutout (edge-to-edge, §11.2). */
@Composable
fun topSystemInset() = with(LocalDensity.current) {
    maxOf(
        WindowInsets.displayCutout.getTop(this),
        WindowInsets.statusBars.getTop(this),
    ).toDp()
}

/** Bottom inset clearing the navigation/gesture bar. */
@Composable
fun bottomSystemInset() = with(LocalDensity.current) {
    WindowInsets.navigationBars.getBottom(this).toDp()
}

@Composable
fun FilmCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CameraColorScheme, shapes = CameraShapes, typography = CameraTypography, content = content)
}
