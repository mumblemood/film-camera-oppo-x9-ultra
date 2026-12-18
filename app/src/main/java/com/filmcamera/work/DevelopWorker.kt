package com.filmcamera.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Background develop job (spec §5/§11.5/§12): DNG -> native film engine ->
 * JPEG in MediaStore.
 *
 * Jobs are INDEPENDENT works serialised by a process-wide gate below: one
 * develop at a time, but a failed job never cancels the jobs queued behind
 * it (the old APPEND_OR_REPLACE chain did exactly that). Failures are real
 * WorkManager failures AND persisted to Prefs.failedJobs so Roll can offer
 * Retry; the DNG is always preserved on failure.
 */
class DevelopWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val count = inputData.getInt(KEY_QUEUE_COUNT, 1)
        return ForegroundInfo(
            NOTIFICATION_ID,
            DevelopNotification.build(applicationContext, count),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    override suspend fun doWork(): Result {
        val dngPath = inputData.getString(KEY_DNG_PATH) ?: return Result.failure(err("missing dng path"))
        val filmId = inputData.getString(KEY_FILM_PROFILE) ?: return Result.failure(err("missing film"))
        val frame = inputData.getInt(KEY_FRAME, 1)
        val gamutInt = inputData.getInt(KEY_GAMUT, 0)
        val keepDng = inputData.getBoolean(KEY_KEEP_DNG, true)
        val appliedBias = inputData.getFloat(KEY_BIAS, Exposure.AE_BIAS_EV)
        val filmEv = inputData.getFloat(KEY_FILM_EV, 0f)
        val sceneEv = inputData.getFloat(KEY_SCENE_EV, 0f)
        val rotationCw = inputData.getInt(KEY_ROTATION_CW, -1)
        val exportDng = inputData.getBoolean(KEY_EXPORT_DNG, false)
        val isRedevelop = inputData.getBoolean(KEY_REDEVELOP, false)
        val halationScale = inputData.getFloat(KEY_HALATION, 1f)
        val grainScale = inputData.getFloat(KEY_GRAIN, 1f)
        val bloomScale = inputData.getFloat(KEY_BLOOM, 0f)
        val caScale = inputData.getFloat(KEY_CA, 0f)
        val jobKey = inputData.getString(KEY_JOB_KEY) ?: "$dngPath|$frame|${System.nanoTime()}"
        // A re-develop NEVER deletes its source RAW: the Keep-RAW toggle is a
        // capture-time choice for NEW shots, and deleting the only copy as a
        // side effect of re-developing an old photo destroyed re-developability.
        val effectiveKeep = keepDng || isRedevelop

        fun recordFailure(reason: String) {
            runCatching {
                Prefs.init(applicationContext)
                Prefs.addFailedJob(
                    applicationContext,
                    Prefs.FailedJob(
                        jobKey = jobKey,
                        dngPath = dngPath,
                        filmProfileId = filmId,
                        frame = frame,
                        error = reason,
                        gamut = gamutInt,
                        keepDng = keepDng,
                        appliedBiasEv = appliedBias,
                        exportDng = exportDng,
                        filmEv = filmEv,
                        rotationCw = rotationCw,
                        isRedevelop = isRedevelop,
                        sceneEv = sceneEv,
                        halationScale = halationScale,
                        grainScale = grainScale,
                        bloomScale = bloomScale,
                        caScale = caScale,
                    ),
                )
            }.onFailure { Log.w(LOG_TAG, "could not record failed job", it) }
        }
        fun fail(reason: String): Result {
            recordFailure(reason)
            return Result.failure(err(reason))
        }

        val film = Film.entries.firstOrNull { it.profileId == filmId }
            ?: return fail("unknown film $filmId")
        val dng = File(dngPath).takeIf { it.exists() }
            ?: return fail("dng missing (never delete on failure)")
        val tmpRgb = File(applicationContext.cacheDir, "dev_${film.profileId}_$frame.rgb")
        val debugJson = File(tmpRgb.absolutePath + ".debug.json")
        val engine = NativeFilmEngine(applicationContext)

        // Serialise develops within this process without chain dependencies.
        return serialGate.withLock {
            try {
                try {
                    setForegroundAsync(getForegroundInfo())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "foreground promotion unavailable", e)
                }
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
                                    halationScale = halationScale,
                                    grainScale = grainScale,
                                    bloomScale = bloomScale,
                                    caScale = caScale,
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

                // RAW exports BEFORE publishing the JPEG: a failed export fails the job
                // with nothing published and the private DNG still intact, so Retry is
                // safe (MediaSaver dedups by name on rerun). Missing optional sources
                // (best-effort sidecar/debug) skip; existing sources MUST copy.
                val exportNotes = mutableListOf<String>()
                if (exportDng) {
                    val jobs = listOf(
                        dng to "$base.dng",
                        File(dngPath.replace(".dng", ".json")) to "$base.json",
                        debugJson to "$base.debug.json",
                    )
                    for ((srcFile, name) in jobs) {
                        if (!srcFile.exists()) continue
                        exportNotes += MediaSaver.saveRawCopy(applicationContext, srcFile, name)
                    }
                }

                val uri = withContext(Dispatchers.IO) {
                    MediaSaver.saveJpeg(
                        applicationContext, tmpRgb, displayName, film.label,
                        result.engineVersion, result.dataPackHash, dng.lastModified().let { if (it > 0) it else System.currentTimeMillis() },
                        lensMm = sidecar?.optInt("lensMm", 0) ?: 0,
                        zoomRatio = (sidecar?.optDouble("zoomRatio", 1.0)?.toFloat() ?: 1f)
                            .takeIf { it.isFinite() && it > 0f && it < 100f } ?: 1f,
                        evCompensationEv = sceneEv,
                    )
                }
                Prefs.init(applicationContext)
                // Only photos shot with Keep RAW register a DNG for re-develop/compare.
                // (Previously the map was written even when !keepDng deleted the file below,
                // leaving a dangling path that enabled Re-develop on un-developable photos.)
                if (effectiveKeep) Prefs.putDngForUri(applicationContext, uri.toString(), dngPath)
                runCatching { Prefs.removeFailedJob(applicationContext, jobKey) }
                tmpRgb.delete()
                debugJson.delete()
                if (!effectiveKeep) {
                    dng.delete()
                    File(dngPath.replace(".dng", ".json")).delete()
                }
                Result.success(
                    workDataOf(
                        KEY_URI to uri.toString(),
                        KEY_ENGINE to result.engineVersion,
                        KEY_PACK_HASH to result.dataPackHash,
                        KEY_FRAME to frameNo,
                        KEY_EXPORT_INFO to exportNotes.joinToString(" | "),
                    )
                )
            } catch (e: CancellationException) {
                tmpRgb.delete(); debugJson.delete()
                throw e
            } catch (e: EngineNotBakedException) {
                tmpRgb.delete(); debugJson.delete()
                fail(e.message ?: "engine not baked")
            } catch (e: Exception) {
                tmpRgb.delete(); debugJson.delete()
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun err(reason: String) = workDataOf(KEY_ERROR to reason)

    companion object {
        private const val LOG_TAG = "DevelopWorker"
        /** Process-wide develop serialisation (replaces the old unique-work chain). */
        private val serialGate = Mutex()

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
        const val KEY_HALATION = "halation_scale"
        const val KEY_GRAIN = "grain_scale"
        const val KEY_BLOOM = "bloom_scale"
        const val KEY_CA = "ca_scale"
        const val KEY_JOB_KEY = "job_key"
        const val KEY_EXPORT_INFO = "export_info"
        const val NOTIFICATION_ID = 1001
        /** Legacy name kept for compatibility; jobs are no longer a chained unique-work. */
        const val UNIQUE_NAME = "develop-serial"
        const val TAG = "develop"
        const val TAG_REDEVELOP = "redevelop"

        fun frameTag(frame: Int): String = "frame:$frame"

        /** Frame number encoded by [frameTag], or null for jobs enqueued without one. */
        fun frameOf(info: androidx.work.WorkInfo): Int? =
            info.tags.firstOrNull { it.startsWith("frame:") }
                ?.removePrefix("frame:")
                ?.toIntOrNull()

        fun enqueue(context: Context, dng: File, film: Film, frame: Int, gamut: Int, keepDng: Boolean, queueCount: Int = 1, appliedBiasEv: Float = Exposure.AE_BIAS_EV, exportDng: Boolean = false, filmEv: Float = 0f, rotationCw: Int = -1, isRedevelop: Boolean = false, sceneEv: Float = 0f, halationScale: Float = 1f, grainScale: Float = 1f, bloomScale: Float = 0f, caScale: Float = 0f) {
            val jobKey = "${dng.absolutePath}|$frame|${System.nanoTime()}"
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
                KEY_HALATION to halationScale,
                KEY_GRAIN to grainScale,
                KEY_BLOOM to bloomScale,
                KEY_CA to caScale,
                KEY_JOB_KEY to jobKey,
            )
            val req = OneTimeWorkRequestBuilder<DevelopWorker>()
                .setInputData(data)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .addTag(TAG)
                // WorkInfo does not expose inputData; the frame tag lets the UI order
                // pending tiles by shot order and label each loading thumbnail.
                .addTag(frameTag(frame))
                .apply { if (isRedevelop) addTag(TAG_REDEVELOP) }
                .build()
            // Independent request (NOT a unique-work chain): execution is serialised by
            // serialGate in the worker, so one failure cannot cascade-cancel the queue.
            WorkManager.getInstance(context).enqueue(req)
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
