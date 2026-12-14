package com.filmcamera.ui.viewer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.filmcamera.R
import com.filmcamera.data.Prefs
import com.filmcamera.domain.Exposure
import com.filmcamera.domain.Film
import com.filmcamera.engine.NativeFilmEngine
import com.filmcamera.engine.OutputGamut
import com.filmcamera.ui.GlassColor
import com.filmcamera.ui.IosTopBar
import com.filmcamera.ui.Muted55
import com.filmcamera.ui.ToolbarGlyph
import com.filmcamera.ui.ToolbarGlyphIcon
import com.filmcamera.ui.TopBarTitle
import com.filmcamera.ui.glass
import com.filmcamera.ui.lastFilmAccent
import com.filmcamera.ui.rememberReduceMotionFromSettings
import com.filmcamera.ui.roll.parseFilmLabel
import com.filmcamera.ui.theme.FilmTokens
import com.filmcamera.ui.theme.bottomSystemInset
import com.filmcamera.ui.theme.topSystemInset
import com.filmcamera.work.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Apply EXIF orientation exactly once (our JPEGs are pre-rotated with EXIF=1; older shots may differ). */
private fun rotateByExif(context: android.content.Context, uri: Uri, bmp: Bitmap): Bitmap {
    val orientation = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            androidx.exifinterface.media.ExifInterface(it)
                .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
        } ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
    if (orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL) return bmp
    val m = Matrix()
    when (orientation) {
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        else -> return bmp
    }
    return runCatching { Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true) }.getOrDefault(bmp)
}

private fun decodeSampled(context: android.content.Context, uri: Uri, maxPx: Int = 2000): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    var sample = 1
    while (opts.outWidth / sample > maxPx * 2 || opts.outHeight / sample > maxPx * 2) sample *= 2
    val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
    return rotateByExif(context, uri, bmp)
}

private data class PhotoMeta(
    val film: String?,
    val engine: String?,
    val packHash: String?,
    val dateMs: Long?,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

private fun parseMeta(context: android.content.Context, uri: Uri): PhotoMeta {
    var film: String? = null; var engine: String? = null; var hash: String? = null
    var dateMs: Long? = null; var w = 0; var h = 0; var size = 0L
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val exif = androidx.exifinterface.media.ExifInterface(input)
            val desc = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION)
            val parts = desc?.split(Regex("[·?|]"))?.map { it.trim() } ?: emptyList()
            film = parseFilmLabel(desc)
            engine = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
            hash = parts.getOrNull(3)?.removePrefix("pack")?.trim()
            val dt = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME)
            dateMs = dt?.let {
                runCatching { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)?.time }.getOrNull()
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        w = opts.outWidth; h = opts.outHeight
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { size = it.length }
    }
    return PhotoMeta(film, engine, hash, dateMs, w, h, size)
}

/**
 * Photo detail — edge-to-edge image, iOS glass toolbar, paged swiping, hold-to-compare.
 * uris: full roll order (newest first); initialIndex selects the opened photo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    uris: List<Uri>,
    initialIndex: Int,
    onBack: () -> Unit,
    onDeleted: (Uri) -> Unit,
    onRedevelop: (Film, String, Float) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val accent = lastFilmAccent()
    val reduceMotion = rememberReduceMotionFromSettings()
    val scope = rememberCoroutineScope()
    Prefs.init(context)
    val hapticsOn = Prefs.haptics
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, (uris.size - 1).coerceAtLeast(0))) { uris.size }
    val currentUri = uris.getOrNull(pagerState.currentPage) ?: return
    // Re-develop/compare need the kept DNG to actually exist (Keep RAW off at shoot
    // time deletes it) — grey those actions out for JPEG-only photos.
    val keptDngPath = remember(currentUri) {
        Prefs.dngForUri(context, currentUri.toString())?.takeIf { File(it).exists() }
    }
    val currentMeta by produceState<PhotoMeta?>(initialValue = null, currentUri) {
        value = withContext(Dispatchers.IO) { parseMeta(context, currentUri) }
    }
    var showBars by remember { mutableStateOf(true) }
    val barsAlpha by animateFloatAsState(
        targetValue = if (showBars) 1f else 0f,
        animationSpec = if (reduceMotion) tween(100) else spring(dampingRatio = 0.75f, stiffness = 320f),
        label = "bars",
    )
    var showInfo by remember { mutableStateOf(false) }
    var showRedevelop by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val filmInfoDesc = stringResource(R.string.film_info)
    val compareHoldDesc = stringResource(R.string.compare_hold)
    val developDesc = stringResource(R.string.develop)
    var neutralBitmapState by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var neutralUriState by remember { mutableStateOf<Uri?>(null) }
    var showingNeutral by remember { mutableStateOf(false) }

    val dateTitle = currentMeta?.dateMs?.let { SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(it)) } ?: ""
    val timePart = currentMeta?.dateMs?.let { SimpleDateFormat("HH:mm", Locale.US).format(Date(it)) } ?: ""
    val filmPart = currentMeta?.film ?: "FilmCamera"
    val subtitle = if (timePart.isEmpty()) filmPart else "$filmPart · $timePart"

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = true,
            ) { page ->
                ViewerPage(
                    uri = uris[page],
                    neutralBitmap = if (showingNeutral && neutralUriState == uris[page]) neutralBitmapState else null,
                    onToggleBars = { showBars = !showBars },
                    onDismissDown = onBack,
                    reduceMotion = reduceMotion,
                )
            }
            // Top bar (fades with bars)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = topSystemInset())
                    .graphicsLayer { alpha = barsAlpha },
            ) {
                IosTopBar(
                    onBack = onBack,
                    backDescription = stringResource(R.string.roll_title),
                    trailing = {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .glass(androidx.compose.foundation.shape.CircleShape)
                                .clickable { showInfo = true }
                                .semantics { contentDescription = filmInfoDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            ToolbarGlyphIcon(ToolbarGlyph.INFO, Color.White, Modifier.size(20.dp))
                        }
                    },
                ) {
                    TopBarTitle(title = dateTitle.ifEmpty { "Photo" }, subtitle = subtitle)
                }
            }
        }

        // First-time hold hint
        if (!Prefs.compareHintShown) {
            Text(
                stringResource(R.string.hold_to_compare_hint),
                color = Muted55, style = FilmTokens.DataTextStyle,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                maxLines = 1, softWrap = false,
            )
        }

        // Bottom glass toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = bottomSystemInset() + 12.dp)
                .graphicsLayer { alpha = barsAlpha }
                .glass(RoundedCornerShape(24.dp))
                .height(68.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerToolButton(
                glyph = ToolbarGlyph.SHARE, caption = stringResource(R.string.share),
                tint = Color.White, modifier = Modifier.weight(1f),
            ) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, currentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, null))
            }
            CompareButton(
                uri = currentUri,
                enabled = keptDngPath != null,
                tint = Color.White, modifier = Modifier.weight(1f),
                onEngaged = {
                    if (hapticsOn) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    Prefs.compareHintShown = true
                    val dngPath = Prefs.dngForUri(context, currentUri.toString())
                    if (dngPath != null) {
                        scope.launch {
                            val out = File(context.cacheDir, "neutral_${currentUri.lastPathSegment}.rgb")
                            val bias = runCatching {
                                val sidecar = File(dngPath.replace(".dng", ".json"))
                                org.json.JSONObject(sidecar.readText()).optDouble("appliedAeBiasEv", Exposure.AE_BIAS_EV.toDouble()).toFloat()
                            }.getOrDefault(Exposure.AE_BIAS_EV)
                            val ok = NativeFilmEngine(context).developNeutral(
                                File(dngPath), out,
                                if (Prefs.gamut == 1) OutputGamut.DISPLAY_P3 else OutputGamut.SRGB, bias,
                            )
                            if (ok) {
                                neutralBitmapState = withContext(Dispatchers.IO) {
                                    runCatching { MediaSaver.toBitmap(MediaSaver.readRgbFile(out)) }.getOrNull()
                                }
                                neutralUriState = currentUri
                                showingNeutral = neutralBitmapState != null
                            }
                        }
                    }
                },
                onReleased = { showingNeutral = false },
            )
            ViewerToolButton(
                glyph = ToolbarGlyph.REDEVELOP, caption = stringResource(R.string.redevelop_as),
                tint = Color.White, modifier = Modifier.weight(1f),
                enabled = keptDngPath != null,
            ) { showRedevelop = true }
            ViewerToolButton(
                glyph = ToolbarGlyph.DELETE, caption = stringResource(R.string.delete),
                tint = Color(0xFFFF6B5E), modifier = Modifier.weight(1f),
            ) { showDeleteConfirm = true }
        }
    }

    if (showInfo) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }, containerColor = Color(0xFF1C1C1E)) {
            val m = currentMeta
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                InfoRow("Film", m?.film ?: "—")
                InfoRow("Engine", m?.engine ?: "—")
                InfoRow("Data pack", m?.packHash?.take(12) ?: "—")
                InfoRow("Captured", m?.dateMs?.let {
                    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(it))
                } ?: "—")
                InfoRow("Size", if (m != null && m.width > 0) "${m.width} × ${m.height}" else "—")
                InfoRow("File", if ((m?.sizeBytes ?: 0) > 0) "${(m!!.sizeBytes / 1024)} KB" else "—")
                Box(modifier = Modifier.padding(bottom = bottomSystemInset()))
            }
        }
    }

    if (showRedevelop) {
        RedevelopSheet(
            dngPath = keptDngPath,
            onDismiss = { showRedevelop = false },
            onDevelop = { film, ev ->
                showRedevelop = false
                if (keptDngPath != null) onRedevelop(film, keptDngPath, ev)
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(0xFF1C1C1E),
            title = { Text(stringResource(R.string.delete), color = Color.White, maxLines = 1) },
            text = { Text(stringResource(R.string.delete_confirm), color = Muted55, maxLines = 3) },
            confirmButton = {
                Text(
                    stringResource(R.string.delete), color = Color(0xFFFF6B5E),
                    modifier = Modifier.clickable {
                        showDeleteConfirm = false
                        val deleted = currentUri
                        context.contentResolver.delete(deleted, null)
                        onDeleted(deleted)
                    }.padding(12.dp),
                    maxLines = 1, softWrap = false,
                )
            },
            dismissButton = {
                Text(
                    stringResource(R.string.cancel), color = accent,
                    modifier = Modifier.clickable { showDeleteConfirm = false }.padding(12.dp),
                    maxLines = 1, softWrap = false,
                )
            },
        )
    }
    @Suppress("UNUSED_EXPRESSION") scope
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Muted55, style = FilmTokens.BodyStyle, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
        Text(value, color = Color.White, style = FilmTokens.BodyStyle, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ViewerToolButton(
    glyph: ToolbarGlyph,
    caption: String,
    tint: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(64.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = caption },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ToolbarGlyphIcon(glyph, if (enabled) tint else tint.copy(alpha = 0.4f), Modifier.size(22.dp))
        Text(
            caption, color = if (enabled) Muted55 else Muted55.copy(alpha = 0.5f),
            style = FilmTokens.DataTextStyle, fontSize = FilmTokens.DataTextStyle.fontSize,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** Hold-to-compare button: engaged while pressed, with haptic on engage. */
@Composable
private fun CompareButton(
    uri: Uri,
    enabled: Boolean = true,
    tint: Color,
    modifier: Modifier = Modifier,
    onEngaged: () -> Unit,
    onReleased: () -> Unit,
) {
    var engaged by remember(uri) { mutableStateOf(false) }
    val caption = stringResource(R.string.compare_caption)
    val compareHoldDesc = stringResource(R.string.compare_hold)
    Column(
        modifier = modifier
            .height(64.dp)
            .then(
                if (enabled) Modifier.pointerInput(uri) {
                    detectTapGestures(onPress = {
                        engaged = true
                        onEngaged()
                        tryAwaitRelease()
                        engaged = false
                        onReleased()
                    })
                } else Modifier,
            )
            .semantics { contentDescription = compareHoldDesc },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ToolbarGlyphIcon(
            ToolbarGlyph.COMPARE,
            when {
                !enabled -> tint.copy(alpha = 0.35f)
                engaged -> tint
                else -> tint.copy(alpha = 0.85f)
            },
            Modifier.size(22.dp),
        )
        Text(
            caption,
            color = if (enabled) Muted55 else Muted55.copy(alpha = 0.45f),
            style = FilmTokens.DataTextStyle,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun ViewerPage(
    uri: Uri,
    neutralBitmap: Bitmap? = null,
    onToggleBars: () -> Unit,
    onDismissDown: () -> Unit,
    reduceMotion: Boolean,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) { decodeSampled(context, uri) }
    }
    val bmp = neutralBitmap ?: bitmap
    val currentBmp by rememberUpdatedState(bmp)
    val scope = rememberCoroutineScope()
    // Gesture-driven transform lives in Animatables: pinch snaps directly (no lag),
    // double-tap animates to its target. Offsets are clamped to the scaled content.
    val scaleA = remember(uri) { Animatable(1f) }
    val offXA = remember(uri) { Animatable(0f) }
    val offYA = remember(uri) { Animatable(0f) }
    var dismissDy by remember(uri) { mutableStateOf(0f) }
    var dragging by remember(uri) { mutableStateOf(false) }
    var boxW by remember(uri) { mutableStateOf(1) }
    var boxH by remember(uri) { mutableStateOf(1) }

    fun clampedOffsets(s: Float, ox: Float, oy: Float): Pair<Float, Float> {
        val b = currentBmp
        val bw = boxW.coerceAtLeast(1).toFloat()
        val bh = boxH.coerceAtLeast(1).toFloat()
        val fitW: Float; val fitH: Float
        if (b != null && b.width > 0 && b.height > 0) {
            val imgAspect = b.width.toFloat() / b.height.toFloat()
            if (imgAspect > bw / bh) { fitW = bw; fitH = bw / imgAspect } else { fitH = bh; fitW = bh * imgAspect }
        } else { fitW = bw; fitH = bh }
        val maxX = ((fitW * s - bw) / 2f).coerceAtLeast(0f)
        val maxY = ((fitH * s - bh) / 2f).coerceAtLeast(0f)
        return ox.coerceIn(-maxX, maxX) to oy.coerceIn(-maxY, maxY)
    }

    val transformState = rememberTransformableState { zoomChange, panChange, centroid ->
        val s0 = scaleA.value
        // At rest, single-finger gestures belong to the pager / dismiss-drag below.
        if (s0 <= 1.01f && zoomChange == 1f) return@rememberTransformableState
        val s1 = (s0 * zoomChange).coerceIn(1f, 6f)
        val ratio = if (s0 > 0f) s1 / s0 else 1f
        val cx = boxW / 2f
        val cy = boxH / 2f
        // Keep the content point under the pinch centroid stationary, plus finger pan.
        val ox = (centroid.x - cx) - ((centroid.x - cx) - offXA.value) * ratio + panChange.x
        val oy = (centroid.y - cy) - ((centroid.y - cy) - offYA.value) * ratio + panChange.y
        val (cox, coy) = clampedOffsets(s1, ox, oy)
        scope.launch {
            scaleA.snapTo(s1)
            offXA.snapTo(cox)
            offYA.snapTo(coy)
        }
    }
    val animatedDismiss by animateFloatAsState(
        targetValue = if (dragging) dismissDy else 0f,
        animationSpec = if (reduceMotion) tween(100) else spring(dampingRatio = 0.75f, stiffness = 320f),
        label = "dismissSpring",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { boxW = it.width.coerceAtLeast(1); boxH = it.height.coerceAtLeast(1) }
            .pointerInput(uri) {
                detectTapGestures(
                    onTap = { onToggleBars() },
                    onDoubleTap = { tap ->
                        scope.launch {
                            val spec = spring<Float>(dampingRatio = 0.85f, stiffness = 320f)
                            if (scaleA.value > 1.5f) {
                                dismissDy = 0f
                                launch { scaleA.animateTo(1f, spec) }
                                launch { offXA.animateTo(0f, spec) }
                                launch { offYA.animateTo(0f, spec) }
                            } else {
                                val target = 2.5f
                                val ox = -(tap.x - boxW / 2f) * (target - 1f)
                                val oy = -(tap.y - boxH / 2f) * (target - 1f)
                                val (cox, coy) = clampedOffsets(target, ox, oy)
                                launch { scaleA.animateTo(target, spec) }
                                launch { offXA.animateTo(cox, spec) }
                                launch { offYA.animateTo(coy, spec) }
                            }
                        }
                    },
                )
            }
            .pointerInput(uri) {
                detectVerticalDragGestures(
                    onDragStart = { if (scaleA.value <= 1.01f) dragging = true },
                    onDragCancel = { if (dismissDy < 420f) { dragging = false } },
                    onDragEnd = {
                        dragging = false
                        if (dismissDy > 420f) onDismissDown() else dismissDy = 0f
                    },
                    onVerticalDrag = { change, amount ->
                        if (scaleA.value <= 1.01f) {
                            change.consume()
                            dismissDy += amount
                        }
                    },
                )
            }
            .transformable(transformState),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            val imgMod = Modifier.fillMaxSize()
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = null,
                modifier = imgMod.graphicsLayer {
                    scaleX = scaleA.value; scaleY = scaleA.value
                    translationX = offXA.value
                    translationY = offYA.value + if (scaleA.value <= 1.01f) animatedDismiss else 0f
                },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    uris: List<Uri>,
    initialIndex: Int,
    onBack: () -> Unit,
    onDeleted: (Uri) -> Unit,
    onRedevelop: (Film, String, Float) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val accent = lastFilmAccent()
    val reduceMotion = rememberReduceMotionFromSettings()
    val scope = rememberCoroutineScope()
    Prefs.init(context)
    val hapticsOn = Prefs.haptics
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, (uris.size - 1).coerceAtLeast(0))) { uris.size }
    val currentUri = uris.getOrNull(pagerState.currentPage) ?: return
    // Re-develop/compare need the kept DNG to actually exist (Keep RAW off at shoot
    // time deletes it) — grey those actions out for JPEG-only photos.
    val keptDngPath = remember(currentUri) {
        Prefs.dngForUri(context, currentUri.toString())?.takeIf { File(it).exists() }
    }
    val currentMeta by produceState<PhotoMeta?>(initialValue = null, currentUri) {
        value = withContext(Dispatchers.IO) { parseMeta(context, currentUri) }
    }
    var showBars by remember { mutableStateOf(true) }
    val barsAlpha by animateFloatAsState(
        targetValue = if (showBars) 1f else 0f,
        animationSpec = if (reduceMotion) tween(100) else spring(dampingRatio = 0.75f, stiffness = 320f),
        label = "bars",
    )
    var showInfo by remember { mutableStateOf(false) }
    var showRedevelop by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val filmInfoDesc = stringResource(R.string.film_info)
    val compareHoldDesc = stringResource(R.string.compare_hold)
    val developDesc = stringResource(R.string.develop)
    var neutralBitmapState by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var neutralUriState by remember { mutableStateOf<Uri?>(null) }
    var showingNeutral by remember { mutableStateOf(false) }

    val dateTitle = currentMeta?.dateMs?.let { SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(it)) } ?: ""
    val timePart = currentMeta?.dateMs?.let { SimpleDateFormat("HH:mm", Locale.US).format(Date(it)) } ?: ""
    val filmPart = currentMeta?.film ?: "FilmCamera"
    val subtitle = if (timePart.isEmpty()) filmPart else "$filmPart · $timePart"

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = true,
            ) { page ->
                ViewerPage(
                    uri = uris[page],
                    neutralBitmap = if (showingNeutral && neutralUriState == uris[page]) neutralBitmapState else null,
                    onToggleBars = { showBars = !showBars },
                    onDismissDown = onBack,
                    reduceMotion = reduceMotion,
                )
            }
            // Top bar (fades with bars)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = topSystemInset())
                    .graphicsLayer { alpha = barsAlpha },
            ) {
                IosTopBar(
                    onBack = onBack,
                    backDescription = stringResource(R.string.roll_title),
                    trailing = {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .glass(androidx.compose.foundation.shape.CircleShape)
                                .clickable { showInfo = true }
                                .semantics { contentDescription = filmInfoDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            ToolbarGlyphIcon(ToolbarGlyph.INFO, Color.White, Modifier.size(20.dp))
                        }
                    },
                ) {
                    TopBarTitle(title = dateTitle.ifEmpty { "Photo" }, subtitle = subtitle)
                }
            }
        }

        // First-time hold hint
        if (!Prefs.compareHintShown) {
            Text(
                stringResource(R.string.hold_to_compare_hint),
                color = Muted55, style = FilmTokens.DataTextStyle,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                maxLines = 1, softWrap = false,
            )
        }

        // Bottom glass toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = bottomSystemInset() + 12.dp)
                .graphicsLayer { alpha = barsAlpha }
                .glass(RoundedCornerShape(24.dp))
                .height(68.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerToolButton(
                glyph = ToolbarGlyph.SHARE, caption = stringResource(R.string.share),
                tint = Color.White, modifier = Modifier.weight(1f),
            ) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, currentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, null))
            }
            CompareButton(
                uri = currentUri,
                enabled = keptDngPath != null,
                tint = Color.White, modifier = Modifier.weight(1f),
                onEngaged = {
                    if (hapticsOn) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    Prefs.compareHintShown = true
                    val dngPath = Prefs.dngForUri(context, currentUri.toString())
                    if (dngPath != null) {
                        scope.launch {
                            val out = File(context.cacheDir, "neutral_${currentUri.lastPathSegment}.rgb")
                            val bias = runCatching {
                                val sidecar = File(dngPath.replace(".dng", ".json"))
                                org.json.JSONObject(sidecar.readText()).optDouble("appliedAeBiasEv", Exposure.AE_BIAS_EV.toDouble()).toFloat()
                            }.getOrDefault(Exposure.AE_BIAS_EV)
                            val ok = NativeFilmEngine(context).developNeutral(
                                File(dngPath), out,
                                if (Prefs.gamut == 1) OutputGamut.DISPLAY_P3 else OutputGamut.SRGB, bias,
                            )
                            if (ok) {
                                neutralBitmapState = withContext(Dispatchers.IO) {
                                    runCatching { MediaSaver.toBitmap(MediaSaver.readRgbFile(out)) }.getOrNull()
                                }
                                neutralUriState = currentUri
                                showingNeutral = neutralBitmapState != null
                            }
                        }
                    }
                },
                onReleased = { showingNeutral = false },
            )
            ViewerToolButton(
                glyph = ToolbarGlyph.REDEVELOP, caption = stringResource(R.string.redevelop_as),
                tint = Color.White, modifier = Modifier.weight(1f),
                enabled = keptDngPath != null,
            ) { showRedevelop = true }
            ViewerToolButton(
                glyph = ToolbarGlyph.DELETE, caption = stringResource(R.string.delete),
                tint = Color(0xFFFF6B5E), modifier = Modifier.weight(1f),
            ) { showDeleteConfirm = true }
        }
    }

    if (showInfo) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }, containerColor = Color(0xFF1C1C1E)) {
            val m = currentMeta
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                InfoRow("Film", m?.film ?: "—")
                InfoRow("Engine", m?.engine ?: "—")
                InfoRow("Data pack", m?.packHash?.take(12) ?: "—")
                InfoRow("Captured", m?.dateMs?.let {
                    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(it))
                } ?: "—")
                InfoRow("Size", if (m != null && m.width > 0) "${m.width} × ${m.height}" else "—")
                InfoRow("File", if ((m?.sizeBytes ?: 0) > 0) "${(m!!.sizeBytes / 1024)} KB" else "—")
                Box(modifier = Modifier.padding(bottom = bottomSystemInset()))
            }
        }
    }

    if (showRedevelop) {
        RedevelopSheet(
            dngPath = keptDngPath,
            onDismiss = { showRedevelop = false },
            onDevelop = { film, ev ->
                showRedevelop = false
                if (keptDngPath != null) onRedevelop(film, keptDngPath, ev)
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(0xFF1C1C1E),
            title = { Text(stringResource(R.string.delete), color = Color.White, maxLines = 1) },
            text = { Text(stringResource(R.string.delete_confirm), color = Muted55, maxLines = 3) },
            confirmButton = {
                Text(
                    stringResource(R.string.delete), color = Color(0xFFFF6B5E),
                    modifier = Modifier.clickable {
                        showDeleteConfirm = false
                        val deleted = currentUri
                        context.contentResolver.delete(deleted, null)
                        onDeleted(deleted)
                    }.padding(12.dp),
                    maxLines = 1, softWrap = false,
                )
            },
            dismissButton = {
                Text(
                    stringResource(R.string.cancel), color = accent,
                    modifier = Modifier.clickable { showDeleteConfirm = false }.padding(12.dp),
                    maxLines = 1, softWrap = false,
                )
            },
        )
    }
    @Suppress("UNUSED_EXPRESSION") scope
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Muted55, style = FilmTokens.BodyStyle, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
        Text(value, color = Color.White, style = FilmTokens.BodyStyle, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ViewerToolButton(
    glyph: ToolbarGlyph,
    caption: String,
    tint: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(64.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = caption },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ToolbarGlyphIcon(glyph, if (enabled) tint else tint.copy(alpha = 0.4f), Modifier.size(22.dp))
        Text(
            caption, color = if (enabled) Muted55 else Muted55.copy(alpha = 0.5f),
            style = FilmTokens.DataTextStyle, fontSize = FilmTokens.DataTextStyle.fontSize,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** Hold-to-compare button: engaged while pressed, with haptic on engage. */
@Composable
private fun CompareButton(
    uri: Uri,
    enabled: Boolean = true,
    tint: Color,
    modifier: Modifier = Modifier,
    onEngaged: () -> Unit,
    onReleased: () -> Unit,
) {
    var engaged by remember(uri) { mutableStateOf(false) }
    val caption = stringResource(R.string.compare_caption)
    val compareHoldDesc = stringResource(R.string.compare_hold)
    Column(
        modifier = modifier
            .height(64.dp)
            .then(
                if (enabled) Modifier.pointerInput(uri) {
                    detectTapGestures(onPress = {
                        engaged = true
                        onEngaged()
                        tryAwaitRelease()
                        engaged = false
                        onReleased()
                    })
                } else Modifier,
            )
            .semantics { contentDescription = compareHoldDesc },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ToolbarGlyphIcon(
            ToolbarGlyph.COMPARE,
            when {
                !enabled -> tint.copy(alpha = 0.35f)
                engaged -> tint
                else -> tint.copy(alpha = 0.85f)
            },
            Modifier.size(22.dp),
        )
        Text(
            caption,
            color = if (enabled) Muted55 else Muted55.copy(alpha = 0.45f),
            style = FilmTokens.DataTextStyle,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun ViewerPage(
    uri: Uri,
    neutralBitmap: Bitmap? = null,
    onToggleBars: () -> Unit,
    onDismissDown: () -> Unit,
    reduceMotion: Boolean,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) { decodeSampled(context, uri) }
    }
    val bmp = neutralBitmap ?: bitmap
    var scale by remember(uri) { mutableStateOf(1f) }
    var offsetX by remember(uri) { mutableStateOf(0f) }
    var dismissDy by remember(uri) { mutableStateOf(0f) }
    var dragging by remember(uri) { mutableStateOf(false) }
    var boxW by remember(uri) { mutableStateOf(1) }
    val currentScale by rememberUpdatedState(scale)
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        if (currentScale > 1.01f || zoomChange != 1f) {
            scale = (scale * zoomChange).coerceIn(1f, 6f)
            offsetX += panChange.x
            // vertical pan at scale 1 handled by dismiss drag below
            if (scale > 1.01f) { /* offsetY handled by graphicsLayer translation via dismissDy when scale==1 */ }
        }
    }
    val animatedDismiss by animateFloatAsState(
        targetValue = if (dragging) dismissDy else 0f,
        animationSpec = if (reduceMotion) tween(100) else spring(dampingRatio = 0.75f, stiffness = 320f),
        label = "dismissSpring",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { boxW = it.width.coerceAtLeast(1) }
            .pointerInput(uri) {
                detectTapGestures(
                    onTap = { onToggleBars() },
                    onDoubleTap = { tap ->
                        if (scale > 1.5f) {
                            scale = 1f; offsetX = 0f; dismissDy = 0f
                        } else {
                            val target = (bitmap?.width?.toFloat() ?: 2000f) / boxW.toFloat()
                            scale = target.coerceIn(1.5f, 6f)
                            offsetX = -(tap.x - boxW / 2f) * (scale - 1f)
                        }
                    },
                )
            }
            .pointerInput(uri) {
                detectVerticalDragGestures(
                    onDragStart = { if (currentScale <= 1.01f) dragging = true },
                    onDragCancel = { if (dismissDy < 420f) { dragging = false } },
                    onDragEnd = {
                        dragging = false
                        if (dismissDy > 420f) onDismissDown() else dismissDy = 0f
                    },
                    onVerticalDrag = { change, amount ->
                        if (currentScale <= 1.01f) {
                            change.consume()
                            dismissDy += amount
                        }
                    },
                )
            }
            .transformable(transformState),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            val imgMod = Modifier.fillMaxSize()
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = null,
                modifier = imgMod.graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offsetX
                    translationY = animatedDismiss
                },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RedevelopSheet(
    dngPath: String?,
    onDismiss: () -> Unit,
    onDevelop: (Film, Float) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val developDesc = stringResource(R.string.develop)
    val evResetDesc = stringResource(R.string.redevelop_ev_reset)
    val accent = lastFilmAccent()
    var selected by remember { mutableStateOf(Film.PORTRA_400) }
    // Extra develop EV on top of the automatic baseline (0 = unchanged). Lets a dark
    // shot be rescued at re-develop time instead of being thrown away.
    var ev by remember { mutableStateOf(0f) }
    val evAnnounced = when {
        ev > 0.01f -> "Exposure compensation, plus ${"%.1f".format(ev)}"
        ev < -0.01f -> "Exposure compensation, minus ${"%.1f".format(-ev)}"
        else -> "Exposure compensation, zero"
    }
    val evReset: () -> Unit = {
        if (ev != 0f) {
            ev = 0f
            if (Prefs.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val films = Film.entries
    val pagerState = rememberPagerState(initialPage = films.indexOf(selected)) { films.size }
    LaunchedEffect(pagerState.currentPage) {
        selected = films[pagerState.currentPage]
        if (Prefs.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF1C1C1E)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.redevelop_as),
                fontFamily = FilmTokens.displayFont(), color = Color.White,
                modifier = Modifier.padding(bottom = 8.dp), maxLines = 1, softWrap = false,
            )
            if (dngPath == null) {
                Text(stringResource(R.string.redevelop_unavailable), color = Muted55, style = FilmTokens.CaptionStyle,
                    modifier = Modifier.padding(vertical = 16.dp), maxLines = 2)
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(86.dp)) {
                    val sidePad = ((maxWidth - 220.dp) / 2).coerceAtLeast(16.dp)
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = sidePad),
                        pageSpacing = 8.dp,
                    ) { page ->
                        val f = films[page]
                        val dist = abs(pagerState.currentPage - page + pagerState.currentPageOffsetFraction)
                        val centered = dist < 0.5f
                        Column(
                            modifier = Modifier.fillMaxSize().clickable { selected = f }
                                .semantics { contentDescription = "Film ${f.label}" },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                f.label, fontFamily = FilmTokens.displayFont(),
                                color = if (centered) Color(f.accentArgb) else Muted55,
                                fontSize = if (centered) 23.sp else 17.sp, maxLines = 1, softWrap = false,
                            )
                            if (centered) Text("ISO ${f.iso}", style = FilmTokens.DataTextStyle, color = Muted55,
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
                // Develop EV — same language as the camera EV chip: ±2 EV, 1/3-stop steps,
                // accent follows the selected film, value tap resets to 0.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.redevelop_exposure),
                        style = FilmTokens.BodyStyle, color = Color.White, maxLines = 1, softWrap = false,
                    )
                    Text(
                        text = when {
                            ev > 0.01f -> "EV +${"%.1f".format(ev)}"
                            ev < -0.01f -> "EV ${"%.1f".format(ev)}"
                            else -> "EV 0.0"
                        },
                        style = FilmTokens.DataTextStyle,
                        color = if (ev != 0f) Color(selected.accentArgb) else Muted55,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .clickable(enabled = ev != 0f) { evReset() }
                            .semantics { contentDescription = evResetDesc }
                            .padding(vertical = 6.dp),
                    )
                }
                RedevelopEvSlider(
                    value = ev,
                    onValue = { ev = it },
                    accent = Color(selected.accentArgb),
                    hapticsOn = Prefs.haptics,
                    description = evAnnounced,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    for (tick in listOf("-2", "0", "+2")) {
                        Text(
                            tick, style = FilmTokens.DataTextStyle.copy(fontSize = 10.sp),
                            color = Muted55.copy(alpha = 0.7f), maxLines = 1, softWrap = false,
                        )
                    }
                }
                Box(modifier = Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clickable { onDevelop(selected, ev) }
                        .background(Color(selected.accentArgb), RoundedCornerShape(50))
                        .semantics { contentDescription = developDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.develop), color = Color.Black, style = FilmTokens.BodyStyle,
                        maxLines = 1, softWrap = false)
                }
            }
            Box(modifier = Modifier.padding(bottom = bottomSystemInset() + 12.dp))
        }
    }
}

/**
 * Apple-style bipolar EV slider for the re-develop sheet: 4dp track (#39393D like the
 * iOS toggle off-track), accent fill from centre zero to the thumb, white 26dp thumb with
 * soft shadow. Range ±2 EV in 1/3-stop steps (same language as the camera EV chip);
 * drag or tap to position, step haptics, TalkBack custom increase/decrease actions.
 */
@Composable
private fun RedevelopEvSlider(
    value: Float,
    onValue: (Float) -> Unit,
    accent: Color,
    hapticsOn: Boolean,
    description: String,
) {
    val haptic = LocalHapticFeedback.current

    fun applySteps(steps: Int) {
        val clamped = steps.coerceIn(-6, 6)
        val newValue = clamped / 3f
        if (newValue != value) {
            onValue(newValue)
            if (hapticsOn) {
                val crossedZero = (value > 0f && newValue <= 0f) || (value < 0f && newValue >= 0f)
                haptic.performHapticFeedback(
                    if (crossedZero) HapticFeedbackType.Confirm else HapticFeedbackType.TextHandleMove
                )
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = description
                customActions = listOf(
                    androidx.compose.ui.semantics.CustomAccessibilityAction("Increase exposure") {
                        applySteps(kotlin.math.round(value * 3).toInt() + 1); true
                    },
                    androidx.compose.ui.semantics.CustomAccessibilityAction("Decrease exposure") {
                        applySteps(kotlin.math.round(value * 3).toInt() - 1); true
                    },
                )
            },
    ) {
        val fraction = ((value + 2f) / 4f).coerceIn(0f, 1f)
        // Track
        Box(
            Modifier.align(Alignment.CenterStart)
                .fillMaxWidth().height(4.dp)
                .background(Color(0xFF39393D), RoundedCornerShape(50)),
        )
        // Accent fill from centre zero to the thumb (bipolar, like a balance control)
        val fillStart = minOf(fraction, 0.5f)
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = maxWidth * fillStart)
                .width(maxWidth * kotlin.math.abs(fraction - 0.5f))
                .height(4.dp)
                .background(accent, RoundedCornerShape(50)),
        )
        // Centre-zero notch
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = maxWidth * 0.5f - 1.dp)
                .width(2.dp).height(10.dp)
                .background(Color.White.copy(alpha = 0.55f), RoundedCornerShape(50)),
        )
        // Thumb
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = maxWidth * fraction - 13.dp)
                .size(26.dp)
                .shadow(4.dp, androidx.compose.foundation.shape.CircleShape)
                .background(Color.White, androidx.compose.foundation.shape.CircleShape),
        )
        // Gesture surface: drag or tap anywhere on the track (position = value)
        Box(
            Modifier.matchParentSize()
                .pointerInput(Unit) {
                    fun setFromX(xPx: Float) {
                        val f = (xPx / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        applySteps(kotlin.math.round(((f * 4f) - 2f) * 3f).toInt())
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { setFromX(it.x) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            setFromX(change.position.x)
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        applySteps(kotlin.math.round(((f * 4f) - 2f) * 3f).toInt())
                    }
                },
        )
    }
}
