package com.filmcamera.engine

import com.filmcamera.domain.Film
import com.filmcamera.domain.FilmPath
import java.io.File

/**
 * Film engine contract (spec §4.3, §5, §8). The app MUST keep this interface so a
 * different base can be swapped if licensing ever requires it — stop and ask the
 * owner in that case (see docs/VERIFY.md).
 *
 * Implementations (native, app/src/main/cpp) must port spektrafilm math exactly
 * (pinned commit in README). No invented physics, no look-LUT final path (§0 rules).
 * Baked tables are allowed only as the validated factorization in ADR-001.
 */

enum class OutputGamut { SRGB, DISPLAY_P3 }

/** Per-film runtime scalars — deliberately OUTSIDE baked tables (spec §8.2). */
data class EngineParams(
    val film: Film,
    /** Film exposure compensation EV; default 0 = box speed (§8.4). Path P: brightness set here (§8.1). */
    val filmEv: Float = 0f,
    /** Path N only: auto print exposure ON mimics lab printer (§8.1). Inert on Path P. */
    val autoPrintExposure: Boolean = true,
    val printExposureCompensationEv: Float = 0f,
    /** Frame-max for highlight boost. Reference boost is image-global (§8.3/ADR-001);
     *  computed by caller from scene-linear frame, never baked into tables. */
    val highlightBoostFrameMax: Float? = null,
    val gamut: OutputGamut = OutputGamut.SRGB,
    /** Clockwise display rotation to apply (0/90/180/270), or -1 to use the DNG tag. Auto from orientation sensors. */
    val rotationDegrees: Int = -1,
    /** Runtime multiplier on baked halation amounts (1 = pack values). */
    val halationScale: Float = 1f,
    /** Runtime grain amount: 0 = off, 1 = pack values, >1 = stronger/coarser grain. */
    val grainScale: Float = 1f,
    /** Highlight bloom amount (0 = off, default; re-develop option). */
    val bloomScale: Float = 0f,
    /** Lateral chromatic aberration strength (0 = off, default; re-develop option). */
    val caScale: Float = 0f,
)

data class DevelopRequest(
    /** Kept DNG (capture/develop contract, §5) — never deleted on failure (§11.5). */
    val dngFile: File,
    val params: EngineParams,
    /** Capture AE bias actually applied (§6.3); develop restores ×2^(+appliedBias) (§7.9). Default −0.7 EV. */
    val appliedAeBiasEv: Float = -0.7f,
    /** Per-device constant (§7.9/M8). 1.0 until calibrated — flagged in XMP until then. */
    val kDevice: Float = 1.0f,
    /**
     * Capture wheel EV (reference camera.exposure_compensation_ev equivalent). Keys the
     * baked auto print-exposure compensation table (Path N): underexposed shots get a
     * lifted print, overexposed shots get held highlights. Baseline/rescue EV in
     * [EngineParams.filmEv] is deliberately NOT part of this value.
     */
    val sceneEvCompensationEv: Float = 0f,
    val outputFile: File,
    /** 16-bit PNG instead of JPEG (§10). */
    val png16: Boolean = false,
)

data class DevelopResult(
    /** MediaStore uri string of the written final image. */
    val uriString: String,
    val engineVersion: String,
    val dataPackHash: String,
    val elapsedMs: Long,
)

/** Thrown when baked assets for a film/gamut are missing — honest failure, DNG preserved. */
class EngineNotBakedException(message: String) : IllegalStateException(message)

interface FilmEngine {
    val engineVersion: String
    /** Hash of the baked data pack, recorded in output XMP (§10). */
    val dataPackHash: String

    /**
     * Develop one frame end-to-end: DNG → scene-linear (§7) → film engine (§8) → encode (§10).
     * Must honour Path: NEGATIVE_PRINT runs S6–S8; POSITIVE_SCAN runs S8′ only (§8.1).
     * Progress callback receives real work-unit progress 0..1 (§11.5) — never faked.
     */
    suspend fun develop(request: DevelopRequest, onProgress: suspend (Float) -> Unit = {}): DevelopResult
}

/** Convenience for the §11.5 stage label of a film's path. */
val Film.isPositive: Boolean get() = path == FilmPath.POSITIVE_SCAN
