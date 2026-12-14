package com.filmcamera.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.filmcamera.data.Prefs
import com.filmcamera.domain.Exposure
import com.filmcamera.domain.Film
import com.filmcamera.engine.DevelopRequest
import com.filmcamera.engine.EngineNotBakedException
import com.filmcamera.engine.EngineParams
import com.filmcamera.engine.NativeFilmEngine
import com.filmcamera.engine.OutputGamut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Background develop job (spec §5/§11.5/§12): DNG -> native film engine ->
 * JPEG in MediaStore. Serial unique-work chain (one at a time), foreground
 * notification while backgrounded, real progress from native stages.
 * On failure the DNG is preserved for Retry (§11.5).
 */
class DevelopWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val count = inputData.getInt(KEY_QUEUE_COUNT, 1)
        return ForegroundInfo(NOTIFICATION_ID, DevelopNotification.build(applicationContext, count))
    }

    override suspend fun doWork(): Result {
        val dngPath = inputData.getString(KEY_DNG_PATH) ?: return Result.failure(err("missing dng path"))
        val filmId = inputData.getString(KEY_FILM_PROFILE) ?: return Result.failure(err("missing film"))
        val film = Film.entries.firstOrNull { it.profileId == filmId }
            ?: return Result.failure(err("unknown film $filmId"))
        val frame = inputData.getInt(KEY_FRAME, 1)
        val gamutInt = inputData.getInt(KEY_GAMUT, 0)
        val keepDng = inputData.getBoolean(KEY_KEEP_DNG, true)
        val appliedBias = inputData.getFloat(KEY_BIAS, Exposure.AE_BIAS_EV)
        val filmEv = inputData.getFloat(KEY_FILM_EV, 0f)
        val sceneEv = inputData.getFloat(KEY_SCENE_EV, 0f)
        val rotationCw = inputData.getInt(KEY_ROTATION_CW, -1)
        val exportDng = inputData.getBoolean(KEY_EXPORT_DNG, false)
        val isRedevelop = inputData.getBoolean(KEY_REDEVELOP, false)
        val dng = File(dngPath).takeIf { it.exists() }
            ?: return Result.failure(err("dng missing (never delete on failure)"))
        val tmpRgb = File(applicationContext.cacheDir, "dev_${film.profileId}_$frame.rgb")
        val engine = NativeFilmEngine(applicationContext)

        return try {
            setProgress(workDataOf(KEY_PROGRESS to 0f))
            val result = coroutineScope {
                val job = async(Dispatchers.Default) {
                    engine.develop(
                        DevelopRequest(
                            dngFile = dng,
                            params = EngineParams(
                                film = film,
                                filmEv = filmEv,
                                gamut = if (gamutInt == 1) OutputGamut.DISPLAY_P3 else OutputGamut.SRGB,
                                rotationDegrees = rotationCw,
                            ),
                            appliedAeBiasEv = appliedBias,
                            sceneEvCompensationEv = sceneEv,
                            outputFile = tmpRgb,
                        )
                    )
                }
                while (job.isActive) {
                    setProgress(workDataOf(KEY_PROGRESS to engine.progress.value))
                    delay(200)
                }
                job.await()
            }
            // JPEG name follows the DNG actually captured (frame_####.dng) so JPEG and RAW
            // always share a base name; a re-develop gets the fresh frame allocated for it.
            val frameFromFile = Regex("frame_(\\d+)\\.dng$").find(dngPath)?.groupValues?.get(1)?.toIntOrNull()
            val frameNo = if (isRedevelop) frame else (frameFromFile ?: frame)
            val base = "FC_${film.label.replace(" ", "")}_" + "%04d".format(java.util.Locale.US, frameNo)
            val displayName = "$base.jpg"
            val sidecar = runCatching { org.json.JSONObject(File(dngPath.replace(".dng", ".json")).readText()) }.getOrNull()
            val uri = withContext(Dispatchers.IO) {
                MediaSaver.saveJpeg(
                    applicationContext, tmpRgb, displayName, film.label,
                    result.engineVersion, result.dataPackHash, dng.lastModified().let { if (it > 0) it else System.currentTimeMillis() },
                    lensMm = sidecar?.optInt("lensMm", 0) ?: 0,
                    zoomRatio = sidecar?.optDouble("zoomRatio", 1.0)?.toFloat() ?: 1f,
                    evCompensationEv = sceneEv,
                )
            }
            Prefs.init(applicationContext)
            // Only photos shot with Keep RAW register a DNG for re-develop/compare.
            // (Previously the map was written even when !keepDng deleted the file below,
            // leaving a dangling path that enabled Re-develop on un-developable photos.)
            if (keepDng) Prefs.putDngForUri(applicationContext, uri.toString(), dngPath)
            if (exportDng) {
                // Copy kept DNG (+sidecar/debug) next to the JPEG for calibration (§13).
                // Status recorded (never swallowed) — visible in Settings; toast on failure.
                val results = mutableListOf<String>()
                val jobs = listOf(
                    dng to "$base.dng",
                    File(dngPath.replace(".dng", ".json")) to "$base.json",
                    File(tmpRgb.absolutePath + ".debug.json") to "$base.debug.json",
                )
                for ((srcFile, name) in jobs) {
                    if (!srcFile.exists()) continue
                    try {
                        results += "$name=${MediaSaver.saveRawCopy(applicationContext, srcFile, name)}"
                    } catch (e: Exception) {
                        results += "$name FAILED ${e.message}"
                    }
                }
                val status = results.joinToString(" | ")
                Prefs.lastExportStatus = status
                if (status.contains("FAILED")) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            applicationContext, "RAW export failed — see Settings", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            tmpRgb.delete()
            if (!keepDng) {
                dng.delete()
                File(dngPath.replace(".dng", ".json")).delete()
            }
            Result.success(
                workDataOf(
                    KEY_URI to uri.toString(),
                    KEY_ENGINE to result.engineVersion,
                    KEY_PACK_HASH to result.dataPackHash,
                    KEY_FRAME to frameNo,
                )
            )
        } catch (e: EngineNotBakedException) {
            tmpRgb.delete()
            Result.failure(err(e.message ?: "engine not baked"))
        } catch (e: Exception) {
            tmpRgb.delete()
            Result.failure(err(e.message ?: e.javaClass.simpleName))
        }
    }

    private fun err(reason: String) = workDataOf(KEY_ERROR to reason)

    companion object {
        const val KEY_DNG_PATH = "dng_path"
        const val KEY_FILM_PROFILE = "film_profile"
        const val KEY_QUEUE_COUNT = "queue_count"
        const val KEY_PROGRESS = "progress"
        const val KEY_URI = "uri"
        const val KEY_ENGINE = "engine_version"
        const val KEY_PACK_HASH = "pack_hash"
        const val KEY_ERROR = "error"
        const val KEY_FRAME = "frame"
        const val KEY_GAMUT = "gamut"
        const val KEY_KEEP_DNG = "keep_dng"
        const val KEY_BIAS = "applied_bias"
        const val KEY_FILM_EV = "film_ev"
        const val KEY_SCENE_EV = "scene_ev"
        const val KEY_ROTATION_CW = "rotation_cw"
        const val KEY_EXPORT_DNG = "export_dng"
        const val KEY_REDEVELOP = "is_redevelop"
        const val NOTIFICATION_ID = 1001
        const val UNIQUE_NAME = "develop-serial"
        const val TAG = "develop"
        const val TAG_REDEVELOP = "redevelop"

        fun frameTag(frame: Int): String = "frame:$frame"

        /** Frame number encoded by [frameTag], or null for jobs enqueued without one. */
        fun frameOf(info: androidx.work.WorkInfo): Int? =
            info.tags.firstOrNull { it.startsWith("frame:") }
                ?.removePrefix("frame:")
                ?.toIntOrNull()

        fun enqueue(context: Context, dng: File, film: Film, frame: Int, gamut: Int, keepDng: Boolean, queueCount: Int = 1, appliedBiasEv: Float = Exposure.AE_BIAS_EV, exportDng: Boolean = false, filmEv: Float = 0f, rotationCw: Int = -1, isRedevelop: Boolean = false, sceneEv: Float = 0f) {
            val data = workDataOf(
                KEY_DNG_PATH to dng.absolutePath,
                KEY_FILM_PROFILE to film.profileId,
                KEY_QUEUE_COUNT to queueCount,
                KEY_FRAME to frame,
                KEY_GAMUT to gamut,
                KEY_KEEP_DNG to keepDng,
                KEY_BIAS to appliedBiasEv,
                KEY_EXPORT_DNG to exportDng,
                KEY_FILM_EV to filmEv,
                KEY_SCENE_EV to sceneEv,
                KEY_ROTATION_CW to rotationCw,
                KEY_REDEVELOP to isRedevelop,
            )
            val req = OneTimeWorkRequestBuilder<DevelopWorker>()
                .setInputData(data)
                .addTag(TAG)
                // WorkInfo does not expose inputData; the frame tag lets the UI order
                // pending tiles by shot order and label each loading thumbnail.
                .addTag(frameTag(frame))
                .apply { if (isRedevelop) addTag(TAG_REDEVELOP) }
                .build()
            // Serial chain: one develop at a time (§11.5), never blocks the shutter.
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}

/** Low-importance notification while developing in background (§11.5). */
object DevelopNotification {
    fun build(context: Context, count: Int): android.app.Notification {
        val channelId = "develop"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(channelId, "Developing photos", android.app.NotificationManager.IMPORTANCE_LOW)
            )
        }
        return androidx.core.app.NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(context.getString(com.filmcamera.R.string.developing_count, count))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}
