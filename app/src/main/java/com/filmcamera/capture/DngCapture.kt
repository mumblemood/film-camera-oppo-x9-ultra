package com.filmcamera.capture

import android.content.Context
import com.filmcamera.domain.Film
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * RAW capture → DNG in app-private storage (spec §5 DNG contract, §6).
 * DNG is kept by default so frames can be re-developed (§10, §11.4 S4).
 *
 * Metadata (§6.2): CameraX RAW/DNG carries creation metadata from capture results
 * where the OEM exposes it. Lens shading map mode must be ON for best DNG quality
 * (CameraCharacteristics.STATISTICS_LENS_SHADING_MAP_MODE_ON — Camera2 interop; wired
 * in M2 when the develop stage consumes STATISTICS_LENS_SHADING_CORRECTION_MAP).
 * Sidecar JSON records what CameraX 1.7 does not surface (lens, applied AE bias, film,
 * EV comp, effective zoom, sensor rotation); full CaptureResult access is the v2
 * Camera2-interop step (§6.1).
 */
data class CaptureSidecar(
    val filmProfileId: String,
    val appliedAeBiasEv: Float,
    val evCompensationEv: Float,
    val zoom: Float,
    val timestampEpochMs: Long,
    /** Device tilt at capture (0/90/180/270, motion sensors). */
    val rotation: Int,
    /** SENSOR_ORIENTATION of the capturing camera (deg). */
    val sensorRotation: Int = 90,
    /** Selected lens (MAIN/ULTRA_WIDE/TELE) — proves which pill the shot came from. */
    val lens: String = "MAIN",
    /** Actual CameraX zoom ratio on the live session (lens base × pinch). */
    val zoomRatio: Float = 1f,
    /** Frame number actually written (unique even if the prefs counter collided). */
    val frame: Int = 0,
    /** Effective focal length of the capturing lens segment (mm), 0 if unknown. */
    val lensMm: Int = 0,
)

/** DNG file plus the frame number actually used (may advance past a colliding number). */
data class RawCapture(val file: File, val frame: Int)

object DngCapture {

    suspend fun takeRaw(
        context: Context,
        capture: suspend (File) -> Boolean,
        film: Film,
        appliedAeBiasEv: Float,
        evCompensationEv: Float,
        zoom: Float,
        frameNumber: Int,
        rotation: Int,
        sensorRotation: Int = 90,
        lens: String = "MAIN",
        zoomRatio: Float = 1f,
        lensMm: Int = 0,
        /** Extra CW rotation from add-on optics (teleconverter: 180), 0 = none. */
        opticRotation: Int = 0,
        /** EXIF lens model override (e.g. "300mm Hasselblad Teleconverter (70mm x4.28)"); null = "<lensMm>mm". */
        lensModel: String? = null,
    ): RawCapture {
        // App-private DNG store: files/dng/<filmId>/frame_####.dng (+ sidecar).
        // Never overwrite an existing frame: the prefs counter has produced the same number
        // for consecutive shots (three exported sets all named FC_Pro400H_31 in v0.5.6),
        // which replaced earlier DNGs before their develop jobs read them. Advance to the
        // first free number and report it back so the develop/output name matches the file.
        val dir = File(context.filesDir, "dng/${film.profileId}").apply { mkdirs() }
        var frame = frameNumber.coerceAtLeast(1)
        fun nameFor(ext: String) = "frame_" + "%04d".format(java.util.Locale.US, frame) + ext
        var dng = File(dir, nameFor(".dng"))
        while (dng.exists()) {
            frame++
            dng = File(dir, nameFor(".dng"))
        }
        // Reserve the file NOW: a second capture selecting in parallel must not pick
        // the same frame and overwrite this shot when its write lands seconds later.
        if (!dng.createNewFile()) {
            // Lost a race anyway: advance once more (bounded loop above handles normal cases).
            frame++
            dng = File(dir, nameFor(".dng"))
            dng.createNewFile()
        }
        val sidecar = File(dir, nameFor(".json"))
        val ok = try {
            capture(dng)
        } catch (e: Exception) {
            dng.delete(); sidecar.delete()
            throw e
        }
        if (!ok) {
            // Never leave a partial/orphaned DNG occupying the frame number.
            dng.delete(); sidecar.delete()
            throw java.io.IOException("RAW capture failed")
        }
        // Sidecar (best-effort; DNG itself is the contract).
        val lensModelJson = if (lensModel != null) ",\"lensModel\":" + org.json.JSONObject.quote(lensModel) else ""
        runCatching {
            sidecar.writeText(
                """
                {"film":"${film.profileId}","frame":$frame,"lens":"$lens",
                 "appliedAeBiasEv":$appliedAeBiasEv,
                 "evCompensationEv":$evCompensationEv,"zoom":$zoom,
                 "zoomRatio":$zoomRatio,"lensMm":$lensMm,"sensorRotation":$sensorRotation,
                 "opticRotation":$opticRotation$lensModelJson,
                 "timestampEpochMs":${System.currentTimeMillis()},"rotation":$rotation}
                """.trimIndent()
            )
        }
        return RawCapture(dng, frame)
    }

    /** Display rotation (CW) recorded for a frame in its sidecar: sensor + device tilt, plus
     *  any add-on optics rotation (teleconverter). Older sidecars have no opticRotation (0). */
    fun sidecarRotationCw(j: org.json.JSONObject): Int {
        val base = com.filmcamera.domain.Exposure.displayRotationCw(
            j.optInt("sensorRotation", 90),
            j.optInt("rotation", 0),
        )
        return ((base + j.optInt("opticRotation", 0)) % 360 + 360) % 360
    }
}
