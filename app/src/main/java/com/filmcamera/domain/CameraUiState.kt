package com.filmcamera.domain

/**
 * UI state model (spec §11.6 skeleton) + develop feedback (§11.5).
 * Pure Kotlin — ViewModel exposes this as StateFlow (spec §11.6).
 */

enum class FlashMode { Off, Auto, On }

/** Camera lens selector (main / ultra-wide / tele / tele2). Detected from physical cameras on
 *  device. TELE2 is a second, longer tele (e.g. a periscope lens) on phones with two tele
 *  sensors, such as the Oppo Find X9 Ultra's 70mm 3x and 230mm 10x periscope cameras. */
enum class CameraLens { MAIN, ULTRA_WIDE, TELE, TELE2 }

/** Grid overlay type over the viewfinder. */
enum class GridType { OFF, THIRDS, GOLDEN, GRID_4X4, CROSSHAIR }

enum class CaptureState { Idle, Capturing, Failed }

enum class Stage { RAW, FILM, PRINT_OR_SCAN, ENCODE }

/** Fixed truthful stage labels (§11.5). Path P says "Scanning", never "Printing". */
fun stageLabel(stage: Stage, path: FilmPath): String = when (stage) {
    Stage.RAW -> "Developing raw"
    Stage.FILM -> "Developing film"
    Stage.PRINT_OR_SCAN -> if (path == FilmPath.POSITIVE_SCAN) "Scanning" else "Printing"
    Stage.ENCODE -> "Saving"
}

sealed interface DevelopJobState {
    data object Queued : DevelopJobState

    /** [progress] 0..1 from REAL work units only — never faked (§11.4/§11.5). */
    data class Running(val stage: Stage, val progress: Float) : DevelopJobState {
        init { require(progress in 0f..1f) { "progress must be 0..1, was $progress" } }
    }

    /** [uriString] is MediaStore uri string (domain stays Android-free). */
    data class Done(val uriString: String) : DevelopJobState

    /** DNG is always preserved; retry re-enqueues from the kept DNG (§11.5). */
    data class Failed(val reason: String, val retryable: Boolean = true) : DevelopJobState
}

data class DevelopJob(
    val id: String,
    val film: Film,
    /** App-private DNG path — the capture/develop contract (§5). */
    val dngPath: String,
    val frameNumber: Int,
    val state: DevelopJobState = DevelopJobState.Queued,
) {
    init {
        require(id.isNotBlank()) { "job id must not be blank" }
        require(dngPath.isNotBlank()) { "dng path must not be blank" }
    }
}

data class CameraUiState(
    val film: Film = Film.PORTRA_400,
    /** −2f..+2f (sun handle, §11.4). Clamp via Exposure.clampEvComp. */
    val evComp: Float = 0f,
    /** Effective signed AE compensation actually applied at capture (bias + evComp, quantized
     *  to the device step/range by CameraViewModel). Recorded per-capture for develop restore (§6.3). */
    val appliedAeBiasEv: Float = Exposure.AE_BIAS_EV,
    val flash: FlashMode = FlashMode.Off,
    /** 1f..2f RAW crop (§11.4 pinch zoom). */
    val zoom: Float = 1f,
    /** Tap-to-focus indicator position in viewfinder-normalized coords (0..1), null = none. */
    val focusPoint: Pair<Float, Float>? = null,
    /** Focus result: started / focused / failed (CameraX FocusState constants). */
    val focusState: Int = 0,
    /** Active rear lens (main / ultra-wide / tele). */
    val lens: CameraLens = CameraLens.MAIN,
    /** Optional clip-on teleconverter mounted on the TELE lens (see [Teleconverter]).
     *  Only takes effect while [lens] is TELE on a phone whose tele the converter fits. */
    val teleconverter: Boolean = false,
    /** Viewfinder grid overlay (off / thirds / golden / 4x4 / crosshair). */
    val grid: GridType = GridType.OFF,
    /** Aspect ratio (w/h) of the active sensor's full readout, e.g. 4/3 or 3/4. */
    val sensorAspect: Float = 4f / 3f,
    /** True while a lens switch is rebinding (preview frozen/cross-fading). */
    val isSwitching: Boolean = false,
    /** SENSOR_ORIENTATION of the active camera (deg). Used for display rotation. */
    val sensorRotationDegrees: Int = 90,
    val capture: CaptureState = CaptureState.Idle,
    val queue: List<DevelopJob> = emptyList(),
    /** False ⇒ S6 RAW-unsupported screen; never fall back to OEM JPEG (§6.1). */
    val rawSupported: Boolean = true,
    val thermalWarning: Boolean = false,
    val storageLow: Boolean = false,
    /** Torch available on the active lens (FLASH_INFO_AVAILABLE). */
    val flashAvailable: Boolean = true,
) {
    init {
        require(evComp in Exposure.EV_COMP_MIN..Exposure.EV_COMP_MAX) { "evComp out of range: $evComp" }
        require(zoom in 1f..2f) { "zoom out of range: $zoom" }
    }
}

/**
 * Pure develop-job transitions (§11.5 state machine). Jobs run one at a time,
 * strictly Queued → RAW → FILM → PRINT_OR_SCAN → ENCODE → Done (or Failed).
 * Progress is monotonic within a stage and resets at stage boundaries only
 * via explicit stage advance from the worker (real work units).
 */
object DevelopTransitions {
    fun next(state: DevelopJobState): DevelopJobState = when (state) {
        is DevelopJobState.Queued -> DevelopJobState.Running(Stage.RAW, 0f)
        is DevelopJobState.Running -> when (state.stage) {
            Stage.RAW -> DevelopJobState.Running(Stage.FILM, 0f)
            Stage.FILM -> DevelopJobState.Running(Stage.PRINT_OR_SCAN, 0f)
            Stage.PRINT_OR_SCAN -> DevelopJobState.Running(Stage.ENCODE, 0f)
            Stage.ENCODE -> throw IllegalStateException("ENCODE completes via complete(), not next()")
        }
        is DevelopJobState.Done, is DevelopJobState.Failed ->
            throw IllegalStateException("${state::class.simpleName} is terminal")
    }

    /** Worker reports progress; must stay in [0,1] and not go backwards within a stage. */
    fun progress(state: DevelopJobState.Running, progress: Float): DevelopJobState.Running {
        require(progress.isFinite()) { "progress must be finite: $progress" }
        val p = progress.coerceIn(0f, 1f)
        require(p >= state.progress) { "progress must be monotonic: ${state.progress} -> $p" }
        return state.copy(progress = p)
    }

    fun complete(uriString: String): DevelopJobState.Done = DevelopJobState.Done(uriString)
    fun fail(reason: String, retryable: Boolean = true): DevelopJobState.Failed =
        DevelopJobState.Failed(reason, retryable)

    /** Retry (§11.5): failed job re-queues from its kept DNG. */
    fun retry(job: DevelopJob): DevelopJob {
        val failed = job.state as? DevelopJobState.Failed
            ?: throw IllegalStateException("only Failed jobs can retry")
        require(failed.retryable) { "job is not retryable: ${failed.reason}" }
        return job.copy(state = DevelopJobState.Queued)
    }

    fun isDeveloping(job: DevelopJob): Boolean =
        job.state is DevelopJobState.Queued || job.state is DevelopJobState.Running
}
