package com.filmcamera.ui.roll

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filmcamera.R
import com.filmcamera.ui.IosTopBar
import com.filmcamera.ui.Muted55
import com.filmcamera.ui.glass
import com.filmcamera.ui.lastFilmAccent
import com.filmcamera.ui.theme.FilmTokens
import com.filmcamera.ui.theme.bottomSystemInset
import com.filmcamera.ui.theme.topSystemInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PhotoItem(val uri: Uri, val dateAddedMs: Long, val filmLabel: String?)

/** One in-flight develop job (running or queued). One Roll loading tile is shown per job. */
data class PendingJobUi(
    /** WorkInfo id — stable tile identity across recompositions. */
    val id: String,
    /** Global frame number from the worker input, shown on the tile. */
    val frame: Int,
    /** This job's own real progress 0..1 (0 while queued behind the running job). */
    val progress: Float,
    val running: Boolean,
    /** True for Viewer re-develop jobs (tile shows the re-develop glyph). */
    val isRedevelop: Boolean = false,
)

fun parseFilmLabel(description: String?): String? =
    description?.split(Regex("[·?|]"))?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

fun queryPhotos(context: android.content.Context): List<PhotoItem> {
    return runCatching { queryPhotosInner(context) }.getOrDefault(emptyList())
}

private fun queryPhotosInner(context: android.content.Context): List<PhotoItem> {
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_ADDED,
    )
    val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val out = mutableListOf<PhotoItem>()
    context.contentResolver.query(
        uri, projection,
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
        arrayOf("%DCIM/FilmCamera%"),
        "${MediaStore.Images.Media.DATE_ADDED} DESC",
    )?.use { cur ->
        val idCol = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val dateCol = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
        while (cur.moveToNext()) {
            val id = cur.getLong(idCol)
            val itemUri = Uri.withAppendedPath(uri, id.toString())
            val film = runCatching {
                context.contentResolver.openInputStream(itemUri)?.use { input ->
                    val exif = androidx.exifinterface.media.ExifInterface(input)
                    parseFilmLabel(exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION))
                }
            }.getOrNull()
            out += PhotoItem(itemUri, cur.getLong(dateCol) * 1000L, film)
        }
    }
    return out
}

fun latestThumbUri(context: android.content.Context): Uri? =
    queryPhotos(context).firstOrNull()?.uri

@Composable
fun loadThumbnail(uri: Uri, w: Int = 480, h: Int = 480): Bitmap? {
    val context = LocalContext.current
    val state by produceState<Bitmap?>(initialValue = null, uri, w, h) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(w, h), null) }.getOrNull()
        }
    }
    return state
}

private data class RollGroup(val film: String, val headerDateMs: Long, val items: List<PhotoItem>)

/** Rolls: same film in one session; a new roll starts on film change or >6h gap. Input is newest-first. */
private fun groupRolls(photos: List<PhotoItem>): List<RollGroup> {
    val groups = mutableListOf<MutableList<PhotoItem>>()
    var prev: PhotoItem? = null
    for (p in photos) {
        val gapTooBig = prev != null && (prev.dateAddedMs - p.dateAddedMs) > 6L * 3600 * 1000
        val filmChanged = prev != null && (prev.filmLabel ?: "") != (p.filmLabel ?: "")
        if (groups.isEmpty() || gapTooBig || filmChanged) groups.add(mutableListOf())
        groups.last().add(p)
        prev = p
    }
    return groups.map { RollGroup(it.first().filmLabel ?: "", it.first().dateAddedMs, it) }
}

/** S3 Roll — iOS style: centred title, roll headers, square full-bleed grid, selection bar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RollScreen(
    onBack: () -> Unit,
    onOpenViewer: (List<Uri>, Int) -> Unit,
    onShoot: () -> Unit,
    pendingJobs: List<PendingJobUi> = emptyList(),
) {
    val developingCount = pendingJobs.size
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val accent = lastFilmAccent()
    var reloadTick by remember { mutableStateOf(0) }
    var prevDeveloping by remember { mutableStateOf(0) }
    LaunchedEffect(developingCount) {
        // Any decrease means a job finished (or failed): reload so its tile is replaced
        // by the developed photo immediately, not only when the whole queue drains.
        if (prevDeveloping > 0 && developingCount < prevDeveloping) reloadTick++
        prevDeveloping = developingCount
    }
    val photos by produceState(initialValue = emptyList(), reloadTick) {
        value = withContext(Dispatchers.IO) { queryPhotos(context) }
    }
    var selected by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    val headerFmt = remember { SimpleDateFormat("dd MMM yyyy", Locale.US) }
    val backDesc = stringResource(R.string.roll_title)
    val backToCameraDesc = stringResource(R.string.back_to_camera)
    val shareDesc = stringResource(R.string.share)
    val deleteDesc = stringResource(R.string.delete)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FilmTokens.Bg)
            .padding(top = topSystemInset()),
    ) {
        IosTopBar(onBack = onBack, backDescription = backDesc) {
            Text(stringResource(R.string.roll_title), fontFamily = FilmTokens.displayFont(), color = Color.White, fontSize = 28.sp)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (photos.isEmpty() && developingCount == 0) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.roll_empty), color = Muted55, maxLines = 2)
                    Box(
                        modifier = Modifier.padding(top = 16.dp).height(48.dp)
                            .glass(androidx.compose.foundation.shape.RoundedCornerShape(50))
                            .clickable { onShoot() }
                            .semantics { contentDescription = backToCameraDesc }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(R.string.back_to_camera), color = accent, style = FilmTokens.BodyStyle,
                            maxLines = 1, softWrap = false)
                    }
                }
            } else {
                val allUris = photos.map { it.uri }
                val groups = remember(photos) { runCatching { groupRolls(photos) }.getOrDefault(emptyList()) }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (pendingJobs.isNotEmpty()) {
                        // One tile per queued/running job (oldest first), each with its own
                        // progress: the running job shows real progress, queued jobs sit at 0.
                        itemsIndexed(pendingJobs, key = { _, job -> job.id }) { _, job ->
                            Box(
                                modifier = Modifier.aspectRatio(1f).background(FilmTokens.SurfaceHigh)
                                    .semantics { contentDescription = "Developing photo ${job.frame}" },
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    progress = { job.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.size(34.dp), color = accent, strokeWidth = 2.dp,
                                )
                                if (job.frame > 0) {
                                    Text(
                                        text = "${job.frame}",
                                        style = FilmTokens.DataTextStyle,
                                        color = Color.White,
                                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                                    )
                                }
                                if (job.isRedevelop) {
                                    com.filmcamera.ui.AppIcon(
                                        com.filmcamera.ui.AppIcons.Redevelop, Muted55,
                                        Modifier.align(Alignment.TopEnd).padding(6.dp).size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    groups.forEach { group ->
                        val header = (if (group.film.isEmpty()) headerFmt.format(Date(group.headerDateMs))
                        else "${group.film} · ${headerFmt.format(Date(group.headerDateMs))}").uppercase(Locale.US) +
                            " · ${group.items.size}"
                        item(span = { GridItemSpan(3) }, key = "hdr-${group.headerDateMs}-${group.film}") {
                            Text(
                                text = header,
                                style = FilmTokens.DataTextStyle,
                                color = Muted55,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp),
                            )
                        }
                        itemsIndexed(group.items, key = { _, p -> p.uri.toString() }) { descIndex, photo ->
                            val frameNumber = group.items.size - descIndex // chronological within roll
                            val bmp = loadThumbnail(photo.uri)
                            val isSel = photo.uri in selected
                            Box(
                                modifier = Modifier.aspectRatio(1f)
                                    .combinedClickable(
                                        onClick = {
                                            if (selected.isNotEmpty()) {
                                                selected = if (isSel) selected - photo.uri else selected + photo.uri
                                            } else {
                                                val idx = allUris.indexOf(photo.uri).coerceAtLeast(0)
                                                onOpenViewer(allUris, idx)
                                            }
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selected = selected + photo.uri
                                        },
                                    )
                                    .semantics { contentDescription = "Photo $frameNumber" },
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(), contentDescription = null,
                                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Box(Modifier.fillMaxSize().background(FilmTokens.SurfaceHigh))
                                }
                                Text(
                                    text = "$frameNumber",
                                    style = FilmTokens.DataTextStyle,
                                    color = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                                    maxLines = 1, softWrap = false,
                                )
                                if (isSel) {
                                    Box(
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                                            .size(24.dp)
                                            .background(accent, androidx.compose.foundation.shape.CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        com.filmcamera.ui.AppIcon(
                                            com.filmcamera.ui.AppIcons.Check, Color.Black, Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (selected.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = bottomSystemInset() + 12.dp)
                        .glass(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .height(64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectionAction(stringResource(R.string.share), accent, Modifier.weight(1f)) {
                        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                            type = "image/jpeg"
                            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(selected))
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, null))
                    }
                    SelectionAction(stringResource(R.string.delete), FilmTokens.Error, Modifier.weight(1f)) {
                        selected.forEach { context.contentResolver.delete(it, null) }
                        selected = emptySet(); reloadTick++
                    }
                }
            } else {
                Box(modifier = Modifier.padding(bottom = bottomSystemInset()))
            }
        }
    }
}

@Composable
private fun SelectionAction(label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier.height(48.dp).clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, style = FilmTokens.BodyStyle, maxLines = 1, softWrap = false)
    }
}
