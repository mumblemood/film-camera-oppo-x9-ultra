package com.filmcamera.ui.camera

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filmcamera.R
import com.filmcamera.data.Prefs
import com.filmcamera.domain.Film
import com.filmcamera.domain.FilmPath
import com.filmcamera.engine.EngineMode
import com.filmcamera.engine.FilmPreviewLut
import com.filmcamera.ui.theme.FilmTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Film picker (fork addition): every stock at a glance, each shown as a small
 * rendering of the live viewfinder (or of a colour test chart), in a grid or a
 * list with what the film is good at. Tapping a film selects it and closes.
 *
 * Thumbnails come from [FilmPreviewLut]: colour and tone of the real film pack,
 * without grain/halation, so they are a guide, not the developed picture.
 */
private enum class PickerSource { VIEWFINDER, CHART }
private enum class PickerLayout { GRID, LIST }

private const val PREFS = "film_picker"
private const val THUMB_EDGE = 240
private const val REFRESH_MS = 1200L

@Composable
internal fun FilmPickerSheet(
    current: Film,
    hapticsOn: Boolean,
    captureViewfinder: (maxEdge: Int) -> Bitmap?,
    onSelect: (Film) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var source by remember {
        mutableStateOf(runCatching { PickerSource.valueOf(prefs.getString("source", null)!!) }.getOrDefault(PickerSource.VIEWFINDER))
    }
    var layout by remember {
        mutableStateOf(runCatching { PickerLayout.valueOf(prefs.getString("layout", null)!!) }.getOrDefault(PickerLayout.GRID))
    }
    val thumbs = remember { mutableStateMapOf<Film, ImageBitmap>() }
    val chart = remember { testChart(THUMB_EDGE) }
    var noViewfinder by remember { mutableStateOf(false) }
    // Current film first so the most relevant thumbnail appears first.
    // Same stocks and names as the carousel (Digital mode lists only its own).
    val mode = remember { runCatching { Prefs.engineMode }.getOrDefault(EngineMode.SPEKTRAFILM) }
    val digitalSim = mode == EngineMode.DIGITAL_SIM
    val films = remember(digitalSim) { Film.visibleFilms(digitalSim) }
    val order = remember(current, films) { films.sortedByDescending { it == current } }

    LaunchedEffect(source) {
        thumbs.clear()
        while (isActive) {
            val frame = if (source == PickerSource.VIEWFINDER) runCatching { captureViewfinder(THUMB_EDGE) }.getOrNull() else null
            noViewfinder = source == PickerSource.VIEWFINDER && frame == null
            val src = frame ?: chart
            val gain = withContext(Dispatchers.Default) { FilmPreviewLut.exposureGain(src, mode) }
            for (film in order) {
                if (!isActive) break
                val lut = FilmPreviewLut.lutFor(context, film, mode)
                val img = withContext(Dispatchers.Default) {
                    (if (lut != null) FilmPreviewLut.apply(src, lut, gain) else null)?.asImageBitmap()
                }
                if (img != null) thumbs[film] = img else thumbs.remove(film)
            }
            frame?.recycle()
            if (source != PickerSource.VIEWFINDER) break
            delay(REFRESH_MS)  // live: keep following the scene (or retry until the camera is up)
        }
    }

    val choose: (Film) -> Unit = { film ->
        if (hapticsOn) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSelect(film)
        onDismiss()
    }
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { onDismiss() },
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Color(0xFF1C1C1E))
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
                .padding(bottom = navBottom),
        ) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.3f)),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.film_picker_title),
                    color = FilmTokens.OnSurface,
                    fontSize = 20.sp,
                    modifier = Modifier.weight(1f),
                )
                Segmented(
                    options = listOf(stringResource(R.string.film_picker_grid), stringResource(R.string.film_picker_list)),
                    selected = layout.ordinal,
                    accent = Color(current.accentArgb),
                    onSelect = { i ->
                        layout = PickerLayout.entries[i]
                        prefs.edit().putString("layout", layout.name).apply()
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Segmented(
                    options = listOf(stringResource(R.string.film_picker_source_live), stringResource(R.string.film_picker_source_chart)),
                    selected = source.ordinal,
                    accent = Color(current.accentArgb),
                    onSelect = { i ->
                        source = PickerSource.entries[i]
                        prefs.edit().putString("source", source.name).apply()
                    },
                )
                if (noViewfinder) {
                    Text(
                        text = stringResource(R.string.film_picker_no_viewfinder),
                        style = FilmTokens.DataTextStyle,
                        color = FilmTokens.OnSurfaceMuted,
                        modifier = Modifier.padding(start = 10.dp),
                        maxLines = 2,
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (layout) {
                    PickerLayout.GRID -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(films, key = { it.name }) { film ->
                            GridCell(film, film.displayLabel(digitalSim), thumbs[film], film == current) { choose(film) }
                        }
                    }
                    PickerLayout.LIST -> LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(films, key = { it.name }) { film ->
                            ListRow(film, film.displayLabel(digitalSim), thumbs[film], film == current) { choose(film) }
                        }
                    }
                }
            }
            Text(
                text = stringResource(R.string.film_picker_note),
                style = FilmTokens.DataTextStyle,
                color = FilmTokens.OnSurfaceMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Thumb(film: Film, image: ImageBitmap?, selected: Boolean, modifier: Modifier) {
    val accent = Color(film.accentArgb)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(FilmTokens.SurfaceHigh)
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) accent else Color.White.copy(alpha = 0.10f),
                shape = RoundedCornerShape(12.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.7f)))
        }
    }
}

@Composable
private fun GridCell(film: Film, label: String, image: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    val desc = "Film $label"
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc; this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Thumb(film, image, selected, Modifier.fillMaxWidth())
        Text(
            text = label,
            color = if (selected) Color(film.accentArgb) else FilmTokens.OnSurface,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            text = "ISO ${film.iso} · ${stringResource(kindRes(film))}",
            style = FilmTokens.DataTextStyle,
            color = FilmTokens.OnSurfaceMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun ListRow(film: Film, label: String, image: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    val desc = "Film $label"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc; this.selected = selected }
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(film, image, selected, Modifier.width(96.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (selected) Color(film.accentArgb) else FilmTokens.OnSurface,
                fontSize = 17.sp,
                maxLines = 1,
            )
            Text(
                text = "ISO ${film.iso} · ${stringResource(kindRes(film))}",
                style = FilmTokens.DataTextStyle,
                color = FilmTokens.OnSurfaceMuted,
            )
            Text(
                text = stringResource(bestRes(film)),
                style = FilmTokens.CaptionStyle,
                color = FilmTokens.OnSurfaceMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, accent: Color, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(i) }
                    .semantics { this.selected = on }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = label, fontSize = 13.sp, color = if (on) accent else FilmTokens.OnSurfaceMuted, maxLines = 1)
            }
        }
    }
}

private fun kindRes(film: Film): Int = when {
    film.path == FilmPath.POSITIVE_SCAN -> R.string.film_picker_kind_slide
    film.paperProfileId == "kodak_2383" -> R.string.film_picker_kind_cine
    else -> R.string.film_picker_kind_negative
}

private fun bestRes(film: Film): Int = when (film) {
    Film.PORTRA_400 -> R.string.film_portra_best
    Film.GOLD_200 -> R.string.film_gold_best
    Film.FUJI_C200 -> R.string.film_c200_best
    Film.CLASSIC_CHROME -> R.string.film_chrome_best
    Film.EKTAR_100 -> R.string.film_ektar_best
    Film.PORTRA_800, Film.PORTRA_800_PUSH1, Film.PORTRA_800_PUSH2 -> R.string.film_portra800_best
    Film.PRO_400H -> R.string.film_pro400h_best
    Film.VELVIA_100 -> R.string.film_velvia_best
    Film.KODACHROME_64 -> R.string.film_kodachrome_best
    Film.PORTRA_160 -> R.string.film_portra160_best
    Film.XTRA_400 -> R.string.film_xtra400_best
    Film.ULTRAMAX_400 -> R.string.film_ultramax400_best
    Film.EKTACHROME_100 -> R.string.film_ektachrome_best
    Film.VISION3_50D -> R.string.film_vision50d_best
    Film.VISION3_250D -> R.string.film_vision250d_best
    Film.VISION3_200T -> R.string.film_vision200t_best
    Film.VISION3_500T -> R.string.film_vision500t_best
    Film.VERITA_200D -> R.string.film_verita200d_best
    Film.BASTIBE_PROVIA -> R.string.film_chrome_best
    Film.BASTIBE_ASTIA -> R.string.film_ektachrome_best
    Film.BASTIBE_PRONEGHI -> R.string.film_portra_best
    Film.BASTIBE_PRONEGSTD -> R.string.film_portra160_best
}

/**
 * Colour test chart for the "Chart" source: the 24 ColorChecker patches (published
 * sRGB approximations), a hue sweep and a grey ramp. Square, [edge] px.
 */
private fun testChart(edge: Int): Bitmap {
    val patches = intArrayOf(
        0x735244, 0xC29682, 0x627A9D, 0x576C43, 0x8580B1, 0x67BDAA,
        0xD67E2C, 0x505BA6, 0xC15A63, 0x5E3C6C, 0x9DBC40, 0xE0A32E,
        0x383D96, 0x469449, 0xAF363C, 0xE7C71F, 0xBB5695, 0x0885A1,
        0xF3F3F2, 0xC8C8C8, 0xA0A0A0, 0x7A7A79, 0x555555, 0x343434,
    )
    val px = IntArray(edge * edge)
    val chartH = edge * 2 / 3
    val sweepH = (edge - chartH) / 2
    val cellW = edge / 6f
    val cellH = chartH / 4f
    val gap = (edge / 80).coerceAtLeast(1)
    for (y in 0 until edge) for (x in 0 until edge) {
        val rgb = when {
            y < chartH -> {
                val cx = (x / cellW).toInt().coerceAtMost(5)
                val cy = (y / cellH).toInt().coerceAtMost(3)
                val inX = x - cx * cellW
                val inY = y - cy * cellH
                if (inX < gap || inY < gap || inX > cellW - gap || inY > cellH - gap) 0x101010 else patches[cy * 6 + cx]
            }
            y < chartH + sweepH -> hueRgb(x / edge.toFloat(), 1f - (y - chartH) / sweepH.toFloat() * 0.6f)
            else -> {
                val g = (x * 255f / (edge - 1)).toInt().coerceIn(0, 255)
                (g shl 16) or (g shl 8) or g
            }
        }
        px[y * edge + x] = (0xFF shl 24) or rgb
    }
    return Bitmap.createBitmap(px, edge, edge, Bitmap.Config.ARGB_8888)
}

/** Fully saturated hue h∈[0,1) at value v, as 0xRRGGBB. */
private fun hueRgb(h: Float, v: Float): Int {
    val hh = (h * 6f) % 6f
    val f = hh - hh.toInt()
    val q = 1f - f
    val (r, g, b) = when (hh.toInt()) {
        0 -> Triple(1f, f, 0f)
        1 -> Triple(q, 1f, 0f)
        2 -> Triple(0f, 1f, f)
        3 -> Triple(0f, q, 1f)
        4 -> Triple(f, 0f, 1f)
        else -> Triple(1f, 0f, q)
    }
    fun ch(c: Float) = ((c * 0.85f + 0.08f) * v * 255f).toInt().coerceIn(0, 255)
    return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}
