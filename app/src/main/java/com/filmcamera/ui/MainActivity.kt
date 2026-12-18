package com.filmcamera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.KeyEvent
import android.hardware.SensorManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.filmcamera.R
import com.filmcamera.capture.CameraViewModel
import com.filmcamera.capture.DngCapture
import com.filmcamera.data.Prefs
import com.filmcamera.domain.Exposure
import com.filmcamera.domain.GridType
import com.filmcamera.ui.camera.CameraScreen
import com.filmcamera.ui.onboarding.OnboardingScreen
import com.filmcamera.ui.roll.RollScreen
import com.filmcamera.ui.roll.queryPhotos
import com.filmcamera.ui.settings.SettingsScreen
import com.filmcamera.ui.theme.FilmCameraTheme
import com.filmcamera.ui.viewer.ViewerScreen
import com.filmcamera.work.DevelopWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope

private sealed interface Dest {
    data object Camera : Dest
    data object Roll : Dest
    data object Settings : Dest
    data class Viewer(val uris: List<Uri>, val index: Int) : Dest
}

/**
 * Entry + navigation. Edge-to-edge over the punch-hole cutout (manifest +
 * runtime fallback below); preview extends behind the hole, bars inset.
 * Shutter path (§11.5): RAW capture (never blocked) → WorkManager develop →
 * proof ring updates from real WorkManager progress. A second shot can be
 * taken while an earlier one develops.
 */
class MainActivity : ComponentActivity() {

    /** Immersive: status + navigation bars hidden (transiently restored by swipe). */
    private fun hideSystemBars() {
        val controller = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // Real-time device orientation from motion sensors — independent of auto-rotate
    // lock and activity orientation. Snapped with hysteresis; flat keeps last value.
    private var lastSnapOrientation = 0
    private val deviceDegreesState = androidx.compose.runtime.mutableIntStateOf(0)
    private var orientationListener: OrientationEventListener? = null
    /** Latest shutter action (volume/camera keys), refreshed every recomposition. */
    private var volumeShutterAction: (() -> Unit)? = null
    private var cameraKeyFocusAction: (() -> Unit)? = null
    private var isOnCameraDest: Boolean = true

    /**
     * Hardware shutter keys: KEYCODE_CAMERA (e.g. Sony camera button) always shoots
     * (half-press KEYCODE_FOCUS focuses center) on the camera screen; the volume key
     * shoots only when Settings -> Shutter button selects it. Everything else falls
     * through to normal system behavior (volume unchanged when not selected).
     */
    private fun handleShutterKey(keyCode: Int, repeatCount: Int): Boolean {
        if (repeatCount != 0 || !isOnCameraDest) return false
        return when (keyCode) {
            KeyEvent.KEYCODE_CAMERA -> {
                volumeShutterAction?.invoke()
                true
            }
            KeyEvent.KEYCODE_FOCUS -> {
                cameraKeyFocusAction?.invoke()
                true
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                Prefs.init(applicationContext)
                val pref = runCatching { Prefs.shutterVolumeKey }.getOrDefault("OFF")
                val want = when (pref) {
                    "VOLUME_UP" -> KeyEvent.KEYCODE_VOLUME_UP
                    "VOLUME_DOWN" -> KeyEvent.KEYCODE_VOLUME_DOWN
                    else -> 0
                }
                if (want != 0 && keyCode == want) {
                    volumeShutterAction?.invoke()
                    true
                } else false
            }
            else -> false
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && handleShutterKey(event.keyCode, event.repeatCount)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && event.action == KeyEvent.ACTION_DOWN &&
            handleShutterKey(keyCode, event.repeatCount)
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                if (android.os.Build.VERSION.SDK_INT >= 31)
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        enableEdgeToEdge()
        hideSystemBars()
        orientationListener = object : OrientationEventListener(this, SensorManager.SENSOR_DELAY_NORMAL) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation in 0..359) {
                    lastSnapOrientation = com.filmcamera.domain.Exposure.snapOrientationDegrees(orientation, lastSnapOrientation)
                    deviceDegreesState.intValue = lastSnapOrientation
                }
            }
        }.also { if (it.canDetectOrientation()) it.enable() }
        setContent {
            FilmCameraTheme {
                var granted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }
                var onboardingSeen by remember {
                    mutableStateOf(runCatching { Prefs.onboardingSeen }.getOrDefault(false))
                }
                var permissionDenied by remember { mutableStateOf(false) }
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { result ->
                    granted = result
                    if (result) {
                        permissionDenied = false
                        Prefs.onboardingSeen = true
                        onboardingSeen = true
                    } else {
                        permissionDenied = true
                    }
                }

                val viewModel: CameraViewModel = viewModel()
                LaunchedEffect(Unit) {
                    viewModel.deviceDegreesProvider = { deviceDegreesState.intValue }
                }
                val lifecycleOwner = LocalLifecycleOwner.current
                val uiState by viewModel.uiState.collectAsState()
                var dest by remember { mutableStateOf<Dest>(Dest.Camera) }
                var thumbUri by remember { mutableStateOf<Uri?>(null) }
                val workInfos by remember {
                    WorkManager.getInstance(applicationContext).getWorkInfosByTagFlow(DevelopWorker.TAG)
                }.collectAsState(initial = emptyList())
                // Serial unique-work chain: the running job is RUNNING and every queued
                // successor waits in BLOCKED (not ENQUEUED) until its prerequisite finishes.
                // Counting only RUNNING/ENQUEUED therefore always reported 1 — include
                // BLOCKED so the camera thumb and Roll show the true queue depth.
                // Ordered by frame number (oldest shot first = queue order).
                val developing = workInfos
                    .filter {
                        it.state == WorkInfo.State.RUNNING ||
                            it.state == WorkInfo.State.ENQUEUED ||
                            it.state == WorkInfo.State.BLOCKED
                    }
                    .sortedBy { DevelopWorker.frameOf(it) ?: Int.MAX_VALUE }
                val latestProgress = developing
                    .firstOrNull { it.state == WorkInfo.State.RUNNING }
                    ?.progress?.getFloat(DevelopWorker.KEY_PROGRESS, 0f)
                val pendingJobs = developing.map { info ->
                    com.filmcamera.ui.roll.PendingJobUi(
                        id = info.id.toString(),
                        frame = DevelopWorker.frameOf(info) ?: 0,
                        progress = info.progress.getFloat(DevelopWorker.KEY_PROGRESS, 0f).coerceIn(0f, 1f),
                        running = info.state == WorkInfo.State.RUNNING,
                        isRedevelop = info.tags.contains(DevelopWorker.TAG_REDEVELOP),
                    )
                }

                // Single always-enabled back handler: splitting this by destination with
                // enabled flags left a brief window during navigation transitions where
                // NO handler was enabled and the press fell through to the launcher.
                // Back on Camera: press twice within 2s to exit (toast on first press).
                var lastBackAt by remember { mutableLongStateOf(0L) }
                androidx.activity.compose.BackHandler {
                    when (dest) {
                        is Dest.Viewer -> dest = Dest.Roll
                        Dest.Roll, Dest.Settings -> dest = Dest.Camera
                        Dest.Camera -> {
                            val now = System.currentTimeMillis()
                            if (now - lastBackAt < 2000L) {
                                this@MainActivity.finish()
                            } else {
                                lastBackAt = now
                                Toast.makeText(this@MainActivity, "Press back again to exit", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                LaunchedEffect(workInfos) {
                    // Refresh thumbnail when the latest job finishes.
                    if (workInfos.any { it.state == WorkInfo.State.SUCCEEDED }) {
                        thumbUri = withContext(Dispatchers.IO) { queryPhotos(applicationContext).firstOrNull()?.uri }
                    }
                }

                if (!granted || !onboardingSeen) {
                    OnboardingScreen(
                        needsPermission = !granted,
                        permissionDenied = permissionDenied,
                        onRequestPermission = { launcher.launch(Manifest.permission.CAMERA) },
                        onOpenSystemSettings = {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                )
                            )
                        },
                        onFinished = {
                            Prefs.onboardingSeen = true
                            onboardingSeen = true
                        },
                    )
                    return@FilmCameraTheme
                }

                LaunchedEffect(Unit) {
                    runCatching { viewModel.setGrid(GridType.valueOf(Prefs.grid)) }
                    launch { viewModel.start(applicationContext) }
                    thumbUri = withContext(Dispatchers.IO) { queryPhotos(applicationContext).firstOrNull()?.uri }
                }

                fun shoot() {
                    lifecycleScope.launch {
                        val state = viewModel.uiState.value
                        val frame = Prefs.nextFrame(applicationContext)
                        viewModel.markCaptureStarted()
                        try {
                            val rotation = lastSnapOrientation
                            val raw = DngCapture.takeRaw(
                                applicationContext,
                                viewModel::captureRaw,
                                state.film,
                                state.appliedAeBiasEv,
                                state.evComp,
                                state.zoom,
                                frame,
                                rotation,
                                state.sensorRotationDegrees,
                                lens = state.lens.name,
                                zoomRatio = viewModel.currentZoomRatio(),
                                lensMm = viewModel.lensMm.value[state.lens] ?: when (state.lens) {
                                    com.filmcamera.domain.CameraLens.ULTRA_WIDE -> 15
                                    com.filmcamera.domain.CameraLens.TELE -> 85
                                    com.filmcamera.domain.CameraLens.TELE2 -> 230
                                    else -> 23
                                },
                            )
                            DevelopWorker.enqueue(
                                applicationContext, raw.file, state.film, raw.frame, Prefs.gamut, Prefs.keepDng,
                                queueCount = developing.size + 1,
                                appliedBiasEv = state.appliedAeBiasEv,
                                exportDng = Prefs.exportDng,
                                filmEv = com.filmcamera.domain.Exposure.DEFAULT_DEVELOP_EV,  // baseline only; wheel EV already applied by camera (no double-count)
                                rotationCw = com.filmcamera.domain.Exposure.displayRotationCw(state.sensorRotationDegrees, rotation),
                                sceneEv = state.evComp,  // wheel EV keys auto print-exposure compensation in the engine
                            )
                        } catch (e: Exception) {
                            Toast.makeText(applicationContext, getString(R.string.capture_failed), Toast.LENGTH_SHORT).show()
                        } finally {
                            viewModel.markCaptureIdle()
                        }
                    }
                }

                androidx.compose.runtime.SideEffect {
                    isOnCameraDest = dest == Dest.Camera
                    volumeShutterAction = { shoot() }
                    cameraKeyFocusAction = { viewModel.focusAtDisplay(0.5f, 0.5f) }
                }

                fun redevelop(film: com.filmcamera.domain.Film, dngPath: String, extraEv: Float = 0f, gamutInt: Int = Prefs.gamut, rotationOverride: Int = -1, halationScale: Float = 1f, grainScale: Float = 1f, bloomScale: Float = 0f, caScale: Float = 0f) {
                    if (!java.io.File(dngPath).exists()) {
                        // JPEG-only photo (Keep RAW was off): no DNG to re-develop from.
                        Toast.makeText(applicationContext, getString(R.string.redevelop_unavailable), Toast.LENGTH_SHORT).show()
                        return
                    }
                    val frame = Prefs.nextFrame(applicationContext)
                    // Bias recorded in the capture sidecar next to the DNG (fallback: default bias).
                    val bias = runCatching {
                        val sidecar = java.io.File(dngPath.replace(".dng", ".json"))
                        org.json.JSONObject(sidecar.readText()).optDouble("appliedAeBiasEv", Exposure.AE_BIAS_EV.toDouble()).toFloat()
                    }.getOrDefault(Exposure.AE_BIAS_EV)
                    // Wheel EV recorded at capture keys print compensation again; the
                    // sheet's rescue EV (extraEv) deliberately stays outside it.
                    val capturedSceneEv = runCatching {
                        val sidecar = java.io.File(dngPath.replace(".dng", ".json"))
                        org.json.JSONObject(sidecar.readText()).optDouble("evCompensationEv", 0.0).toFloat()
                    }.getOrDefault(0f)
                    val rotationCw = if (rotationOverride >= 0) rotationOverride else runCatching {
                        val sidecar = java.io.File(dngPath.replace(".dng", ".json"))
                        val j = org.json.JSONObject(sidecar.readText())
                        com.filmcamera.domain.Exposure.displayRotationCw(
                            j.optInt("sensorRotation", 90),
                            j.optInt("rotation", 0),
                        )
                    }.getOrDefault(-1)
                    DevelopWorker.enqueue(
                        applicationContext, java.io.File(dngPath), film, frame, gamutInt, Prefs.keepDng,
                        queueCount = developing.size + 1,
                        appliedBiasEv = bias,
                        exportDng = Prefs.exportDng,
                        rotationCw = rotationCw,
                        // Automatic baseline + the sheet's rescue EV (dark shots: push +).
                        filmEv = com.filmcamera.domain.Exposure.DEFAULT_DEVELOP_EV +
                            extraEv.coerceIn(Exposure.EV_COMP_MIN, Exposure.EV_COMP_MAX),
                        isRedevelop = true,
                        sceneEv = capturedSceneEv,
                        halationScale = halationScale,
                        grainScale = grainScale,
                        bloomScale = bloomScale,
                        caScale = caScale,
                    )
                    // Land on Roll so the pending tile (ring + frame + re-develop glyph)
                    // is the visible indicator that background developing is running.
                    dest = Dest.Roll
                }

                SharedTransitionLayout {
                    AnimatedContent(
                        targetState = dest,
                        transitionSpec = { (fadeIn(androidx.compose.animation.core.spring(0.75f, 320f)) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(0.75f, 320f), initialScale = 0.96f)) togetherWith fadeOut(tween(180)) },
                        label = "nav",
                    ) { d ->
                        when (d) {
                            Dest.Camera -> CameraScreen(
                                viewModel = viewModel,
                                onShutter = { shoot() },
                                onOpenRoll = { dest = Dest.Roll },
                                onOpenSettings = { dest = Dest.Settings },
                                developingCount = developing.size,
                                developProgress = latestProgress,
                                thumbUri = thumbUri,
                            )
                            Dest.Roll -> RollScreen(
                                onBack = { dest = Dest.Camera },
                                onOpenViewer = { uris, idx -> dest = Dest.Viewer(uris, idx) },
                                onShoot = { dest = Dest.Camera },
                                pendingJobs = pendingJobs,
                            )
                            Dest.Settings -> SettingsScreen(onBack = { dest = Dest.Camera }, onGridChanged = viewModel::setGrid)
                            is Dest.Viewer -> ViewerScreen(
                                uris = d.uris,
                                initialIndex = d.index,
                                onBack = { dest = Dest.Roll },
                                onRedevelop = { film, dng, ev, gamutInt, rotationOverride, halationScale, grainScale, bloomScale, caScale ->
                                    redevelop(film, dng, ev, gamutInt, rotationOverride, halationScale, grainScale, bloomScale, caScale)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

}
