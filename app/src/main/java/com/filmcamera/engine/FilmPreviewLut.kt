package com.filmcamera.engine

import android.content.Context
import android.graphics.Bitmap
import com.filmcamera.domain.Exposure
import com.filmcamera.domain.Film
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/**
 * Small per-film display LUTs for the film picker (fork addition, see cpp/preview.h).
 *
 * Each LUT maps an sRGB viewfinder colour to that film's rendering of it, baked from
 * the film's own pack by the pointwise part of the native chain. Grain, halation and
 * other spatial effects are not in it, so a thumbnail shows colour and tone only.
 * A LUT is [SIZE]^3 × 3 bytes (~108 KB) and is kept for the life of the process.
 */
object FilmPreviewLut {
    const val SIZE = 33

    private val loaded: Boolean = runCatching {
        System.loadLibrary("filmcamera_engine")
        true
    }.getOrDefault(false)

    private external fun nativeBakePreviewLut(packDir: String, size: Int, filmEv: Float, sceneEv: Float, digitalSim: Boolean): ByteArray?

    private val cache = ConcurrentHashMap<Pair<Film, EngineMode>, ByteArray>()
    private val failed = ConcurrentHashMap.newKeySet<Pair<Film, EngineMode>>()
    /** One bake at a time: each bake loads a full pack (several MB) for a moment. */
    private val bakeLock = Mutex()

    /** Returns the film's preview LUT, baking it on first use; null when the pack is missing. */
    suspend fun lutFor(context: Context, film: Film, mode: EngineMode): ByteArray? {
        val key = film to mode
        cache[key]?.let { return it }
        if (!loaded || key in failed) return null
        return bakeLock.withLock {
            cache[key] ?: withContext(Dispatchers.IO) {
                val engine = NativeFilmEngine(context.applicationContext)
                val dir = engine.ensurePack(film.profileId, mode)
                // Same exposure the develop applies on every shot (baseline lift); viewfinder
                // brightness already contains the metered exposure and the EV wheel.
                val lut = dir?.let {
                    runCatching {
                        nativeBakePreviewLut(it.absolutePath, SIZE, Exposure.DEFAULT_DEVELOP_EV, 0f, mode == EngineMode.DIGITAL_SIM)
                    }.getOrNull()
                }?.takeIf { it.size == SIZE * SIZE * SIZE * 3 }
                if (lut != null) cache[key] = lut else failed += key
                lut
            }
        }
    }

    /**
     * Exposure gain the develop will give this frame. The Spektrafilm engine exposes every
     * scene so that its mean luminance lands on mid grey; Digital mode has no auto exposure.
     */
    fun exposureGain(src: Bitmap, mode: EngineMode): Float {
        if (mode == EngineMode.DIGITAL_SIM) return 1f
        val px = IntArray(src.width * src.height)
        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        val lin = FloatArray(256) { srgbDecode(it / 255f) }
        var sum = 0.0
        for (p in px) sum += 0.2126f * lin[(p shr 16) and 0xFF] + 0.7152f * lin[(p shr 8) and 0xFF] + 0.0722f * lin[p and 0xFF]
        val mean = sum / px.size.coerceAtLeast(1)
        return (MID_GREY / mean.coerceAtLeast(1e-4)).toFloat().coerceIn(0.125f, 8f)
    }

    private const val MID_GREY = 0.184

    private fun srgbDecode(e: Float): Float = if (e <= 0.04045f) e / 12.92f else ((e + 0.055f) / 1.055f).pow(2.4f)
    private fun srgbEncode(l: Float): Float = if (l <= 0.0031308f) 12.92f * l else 1.055f * l.pow(1f / 2.4f) - 0.055f

    /** Applies [gain] (linear light) then [lut] (trilinear) to [src]; new ARGB bitmap of the same size. */
    fun apply(src: Bitmap, lut: ByteArray, gain: Float = 1f): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val n = SIZE
        // 8-bit channel value -> LUT coordinate, including the exposure gain.
        val pos = FloatArray(256) { srgbEncode((srgbDecode(it / 255f) * gain).coerceIn(0f, 1f)) * (n - 1) }
        val stride = n * n * 3
        for (i in px.indices) {
            val p = px[i]
            val rf = pos[(p shr 16) and 0xFF]
            val gf = pos[(p shr 8) and 0xFF]
            val bf = pos[p and 0xFF]
            val r0 = rf.toInt().coerceAtMost(n - 2)
            val g0 = gf.toInt().coerceAtMost(n - 2)
            val b0 = bf.toInt().coerceAtMost(n - 2)
            val fr = rf - r0
            val fg = gf - g0
            val fb = bf - b0
            val base = (r0 * n * n + g0 * n + b0) * 3
            var out = 0xFF shl 24
            val row = n * 3
            for (c in 0..2) {
                val o = base + c
                val c00 = lerp(lut, o, o + 3, fb)
                val c01 = lerp(lut, o + row, o + row + 3, fb)
                val c10 = lerp(lut, o + stride, o + stride + 3, fb)
                val c11 = lerp(lut, o + stride + row, o + stride + row + 3, fb)
                val c0 = c00 + (c01 - c00) * fg
                val c1 = c10 + (c11 - c10) * fg
                val v = (c0 + (c1 - c0) * fr + 0.5f).toInt().coerceIn(0, 255)
                out = out or (v shl (16 - 8 * c))
            }
            px[i] = out
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun lerp(lut: ByteArray, i0: Int, i1: Int, t: Float): Float {
        val a = (lut[i0].toInt() and 0xFF).toFloat()
        val b = (lut[i1].toInt() and 0xFF).toFloat()
        return a + (b - a) * t
    }
}
