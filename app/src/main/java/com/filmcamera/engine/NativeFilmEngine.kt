package com.filmcamera.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Native (C++ CPU/NEON) FilmEngine — see cpp/engine.cpp for the chain.
 * Packs (baked tables, spec §8.2) ship in APK assets and are copied to
 * app-private storage on first use per film. Missing pack ⇒
 * EngineNotBakedException (honest failure, DNG preserved, §11.5).
 */
class NativeFilmEngine(private val appContext: Context) : FilmEngine {

    override val engineVersion: String = "native-0.2.0"
    override val dataPackHash: String = "see-pack-sha256"

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    /** JNI callback target (called from native thread at real stage completions). */
    fun onNativeProgress(p: Float) { _progress.value = p }

    private val loaded: Boolean = runCatching {
        System.loadLibrary("filmcamera_engine")
        true
    }.getOrDefault(false)

    private external fun nativeDevelop(
        dngPath: String,
        outputPath: String,
        profileId: String,
        paperProfileId: String?,
        filmEv: Float,
        appliedAeBiasEv: Float,
        kDevice: Float,
        gamut: Int,
        png16: Boolean,
        assetsDir: String,
        rotationDegrees: Int,
        sceneEv: Float,
        halationScale: Float,
        grainScale: Float,
        bloomScale: Float,
        caScale: Float,
    ): Int

    internal fun ensurePack(profileId: String): File? {
        val dest = File(appContext.filesDir, "packs/$profileId")
        val marker = File(dest, "pack.sha256")
        // Compare against asset marker; recopy when missing or changed.
        val assetHash = runCatching {
            appContext.assets.open("packs/$profileId/pack.sha256").bufferedReader().readText().trim()
        }.getOrNull() ?: return null
        val localHash = if (marker.exists()) runCatching { marker.readText().trim() }.getOrNull() else null
        if (localHash == assetHash && File(dest, "pack.bin").exists()) return dest
        val names = appContext.assets.list("packs/$profileId") ?: return null
        if (names.isEmpty()) return null
        dest.mkdirs()
        for (name in names) {
            appContext.assets.open("packs/$profileId/$name").use { input ->
                File(dest, name).outputStream().use { input.copyTo(it) }
            }
        }
        return dest
    }

    fun packHashFor(profileId: String): String = runCatching {
        appContext.assets.open("packs/$profileId/pack.sha256").bufferedReader().readText().trim()
    }.getOrDefault("unbaked")

    override suspend fun develop(request: DevelopRequest, onProgress: suspend (Float) -> Unit): DevelopResult {
        if (request.png16) throw EngineNotBakedException("16-bit PNG not supported yet (JPEG path only)")
        if (!loaded) throw EngineNotBakedException("native engine library not loaded")
        val packDir = ensurePack(request.params.film.profileId)
            ?: throw EngineNotBakedException("no baked tables for ${request.params.film.profileId} — run bake (see CI)")
        _progress.value = 0f
        val t0 = System.nanoTime()
        val rc = withContext(Dispatchers.Default) {
            nativeDevelop(
                request.dngFile.absolutePath,
                request.outputFile.absolutePath,
                request.params.film.profileId,
                request.params.film.paperProfileId,
                request.params.filmEv,
                request.appliedAeBiasEv,
                request.kDevice,
                if (request.params.gamut == OutputGamut.SRGB) 0 else 1,
                false,
                appContext.filesDir.absolutePath,
                request.params.rotationDegrees,
                request.sceneEvCompensationEv,
                request.params.halationScale,
                request.params.grainScale,
                request.params.bloomScale,
                request.params.caScale,
            )
        }
        if (rc != 0) throw EngineNotBakedException("native develop rc=$rc (${request.params.film.profileId})")
        onProgress(1f)
        return DevelopResult(
            uriString = request.outputFile.absolutePath, // temp RGB file; worker saves to MediaStore
            engineVersion = engineVersion,
            dataPackHash = packHashFor(request.params.film.profileId),
            elapsedMs = (System.nanoTime() - t0) / 1_000_000,
        )
    }

    /** Neutral (no-film) render for Viewer Compare (§11.4 S4): plain develop of the same DNG. */
    suspend fun developNeutral(dngFile: File, outFile: File, gamut: OutputGamut, appliedAeBiasEv: Float, rotationDegrees: Int = -1, filmEv: Float = 0f): Boolean {
        if (!loaded) return false
        val rc = withContext(Dispatchers.Default) {
            nativeDevelop(
                dngFile.absolutePath, outFile.absolutePath, "__neutral__", null,
                filmEv, appliedAeBiasEv, 1.0f,
                if (gamut == OutputGamut.SRGB) 0 else 1, false,
                appContext.filesDir.absolutePath, rotationDegrees, 0f, 1f, 1f, 0f, 0f,
            )
        }
        return rc == 0 && outFile.exists()
    }
}
