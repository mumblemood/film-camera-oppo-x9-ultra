package com.filmcamera.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filmcamera.ui.AppIcon
import com.filmcamera.ui.AppIcons
import com.filmcamera.ui.Hairline
import com.filmcamera.ui.Muted55
import com.filmcamera.ui.glass
import com.filmcamera.ui.lastFilmAccent
import com.filmcamera.ui.theme.FilmTokens

private enum class Page { WELCOME, PRIME, DENIED }

/**
 * First-launch flow in the app's iOS visual language: welcome with the three
 * things the app does, then a permission-priming screen (the system dialog only
 * appears from the prime screen's Continue button), then a denied state with
 * Retry / Open Settings. Shown until camera access is granted and the seen
 * flag is persisted by the caller.
 */
@Composable
fun OnboardingScreen(
    needsPermission: Boolean,
    permissionDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onFinished: () -> Unit,
) {
    val accent = lastFilmAccent()
    var page by rememberSaveable { mutableStateOf(Page.WELCOME) }
    LaunchedEffect(permissionDenied) {
        if (permissionDenied) page = Page.DENIED
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(FilmTokens.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AnimatedContent(
            targetState = page,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "onboardingPage",
        ) { current ->
            when (current) {
                Page.WELCOME -> WelcomePage(
                    accent = accent,
                    onContinue = { if (needsPermission) page = Page.PRIME else onFinished() },
                )
                Page.PRIME -> PrimePage(
                    accent = accent,
                    onContinue = onRequestPermission,
                )
                Page.DENIED -> DeniedPage(
                    onRetry = onRequestPermission,
                    onOpenSettings = onOpenSystemSettings,
                )
            }
        }
    }
}

@Composable
private fun WelcomePage(accent: Color, onContinue: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        HeroIcon()
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Film Camera",
            fontFamily = FilmTokens.displayFont(),
            fontSize = 38.sp,
            color = Color.White,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "A point-and-shoot that develops real film.",
            style = FilmTokens.BodyStyle,
            color = Muted55,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Column(modifier = Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp))) {
            FeatureRow(
                iconRes = AppIcons.Camera,
                accent = accent,
                title = "True RAW capture",
                subtitle = "Every shot starts as a sensor RAW file.",
            )
            Hairline(Modifier.padding(start = 57.dp))
            FeatureRow(
                iconRes = AppIcons.Film,
                accent = accent,
                title = "Physically developed film",
                subtitle = "Real stocks, simulated from measured film curves.",
            )
            Hairline(Modifier.padding(start = 57.dp))
            FeatureRow(
                iconRes = AppIcons.Aperture,
                accent = accent,
                title = "Three lenses · Ultra-wide · Main · Tele",
                subtitle = "Ultra-wide, main and tele — real sensors, no zoom tricks.",
            )
        }
        Spacer(Modifier.weight(1f))
        PrimaryButton(text = "Get Started", accent = accent, onClick = onContinue)
        Text(
            text = "Photos are developed on-device. Nothing leaves your phone.",
            style = FilmTokens.CaptionStyle,
            color = Muted55,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp, bottom = 20.dp),
        )
    }
}

@Composable
private fun PrimePage(accent: Color, onContinue: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        GlyphTile(resId = AppIcons.Camera, bg = accent, tint = Color.Black, tileSize = 64.dp, iconSize = 30.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = "One thing first",
            fontFamily = FilmTokens.displayFont(),
            fontSize = 32.sp,
            color = Color.White,
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Film Camera needs access to your camera to capture RAW photos and develop them as film.",
            style = FilmTokens.BodyStyle,
            color = Muted55,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.weight(1f))
        PrimaryButton(text = "Continue", accent = accent, onClick = onContinue)
        Text(
            text = "You can change this anytime in Settings.",
            style = FilmTokens.CaptionStyle,
            color = Muted55,
            modifier = Modifier.padding(top = 14.dp, bottom = 20.dp),
        )
    }
}

@Composable
private fun DeniedPage(onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    val accent = lastFilmAccent()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        GlyphTile(resId = AppIcons.Info, bg = FilmTokens.Error, tint = Color.White, tileSize = 64.dp, iconSize = 30.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Camera Access Is Off",
            fontFamily = FilmTokens.displayFont(),
            fontSize = 32.sp,
            color = Color.White,
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Without the camera, Film Camera can't take photos. Turn access on whenever you're ready.",
            style = FilmTokens.BodyStyle,
            color = Muted55,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.weight(1f))
        PrimaryButton(text = "Try Again", accent = accent, onClick = onRetry)
        Spacer(Modifier.height(12.dp))
        SecondaryButton(text = "Open Settings", onClick = onOpenSettings)
        Text(
            text = "Settings → Film Camera → Camera",
            style = FilmTokens.CaptionStyle,
            color = Muted55,
            modifier = Modifier.padding(top = 14.dp, bottom = 20.dp),
        )
    }
}

/** The launcher artwork rebuilt in Compose: gold lens glass in a soft-white ring on film-teal. */
@Composable
private fun HeroIcon() {
    Box(
        modifier = Modifier
            .size(112.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFF123C3A))
            .semantics { contentDescription = "Film Camera icon" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0xFFF5F3EE),
                radius = 30.dp.toPx(),
                style = Stroke(width = 6.dp.toPx()),
            )
            drawCircle(color = Color(0xFFF5B93A), radius = 19.dp.toPx())
            drawCircle(
                color = Color(0xFFF5F3EE),
                radius = 3.5.dp.toPx(),
                center = center + Offset((-6).dp.toPx(), (-7).dp.toPx()),
            )
        }
    }
}

@Composable
private fun GlyphTile(resId: Int, bg: Color, tint: Color, tileSize: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(tileSize)
            .clip(RoundedCornerShape(18.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(resId, tint, Modifier.size(iconSize))
    }
}

@Composable
private fun FeatureRow(iconRes: Int, accent: Color, title: String, subtitle: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { contentDescription = "$title. $subtitle" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(29.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(iconRes, Color.White, Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = title,
                style = FilmTokens.BodyStyle.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = FilmTokens.CaptionStyle,
                color = Muted55,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun PrimaryButton(text: String, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(50))
            .background(accent)
            .clickable(onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.Black,
            maxLines = 1,
        )
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .glass(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
        )
    }
}
