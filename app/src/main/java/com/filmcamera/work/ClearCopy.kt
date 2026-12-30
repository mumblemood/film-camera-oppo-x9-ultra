package com.filmcamera.work

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.filmcamera.engine.NativeFilmEngine
import com.filmcamera.engine.OutputGamut
import org.json.JSONObject
import java.io.File

/**
 * Fork addition: every developed photo is also saved once WITHOUT film ("clear"):
 * the same DNG through the engine's neutral path (DNG -> linear -> encode, no film,
 * no grain/halation), same rotation (incl. teleconverter 180°) and gamut as the film
 * render. The Viewer's hold-to-compare button shows it, so it works for every photo
 * even when Keep RAW is off.
 *
 * Clear copies live in Pictures/FilmCamera Clear, outside DCIM/FilmCamera, so the
 * Roll (which lists DCIM/FilmCamera) never shows them as separate photos.
 * Kept in its own file and prefs so the upstream merge stays conflict-free.
 */
object ClearCopy {

    val RELATIVE_PATH: String = Environment.DIRECTORY_PICTURES + "/FilmCamera Clear"
    private const val PREFS = "clear_copy"
    private const val KEY_MAP = "film_to_clear"
    const val LABEL = "Clear (no film)"

    /**
     * Develop [dng] neutrally and save it as "<base>_clear.jpg". [filmEv] is the film
     * render's develop EV; the automatic baseline lift is left out (it is tuned for the
     * film print stage and would blow out a plain linear render) but a re-develop's
     * rescue EV is kept, and so is the inverse of the automatic RAW metering bias. Returns the MediaStore uri or null; never throws.
     */
    suspend fun developAndSave(
        context: Context,
        dng: File,
        base: String,
        gamut: OutputGamut,
        appliedAeBiasEv: Float,
        rotationCw: Int,
        rescueEv: Float,
        epochMs: Long,
        lensMm: Int,
        zoomRatio: Float,
        lensModel: String?,
        engineVersion: String,
    ): Uri? {
        val tmp = File(context.cacheDir, "clear_$base.rgb")
        return try {
            val ok = NativeFilmEngine(context).developNeutral(
                dng, tmp, gamut, appliedAeBiasEv, rotationCw, filmEv = rescueEv,
            )
            if (!ok) return null
            MediaSaver.saveJpeg(
                context, tmp, "${base}_clear.jpg", LABEL, engineVersion, "none", epochMs,
                lensMm = lensMm, zoomRatio = zoomRatio, lensModel = lensModel,
                relativePath = RELATIVE_PATH,
            )
        } catch (e: Exception) {
            android.util.Log.w("FilmCamClear", "clear copy failed for $base", e)
            null
        } finally {
            tmp.delete()
            File(tmp.absolutePath + ".debug.json").delete()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun map(context: Context): JSONObject =
        runCatching { JSONObject(prefs(context).getString(KEY_MAP, "{}") ?: "{}") }.getOrDefault(JSONObject())

    @Synchronized
    fun link(context: Context, filmUri: Uri, clearUri: Uri) {
        val m = map(context)
        // In-place re-develop: the photo keeps its uri but gets a new clear copy.
        val old = m.optString(filmUri.toString())
        if (old.isNotEmpty() && old != clearUri.toString()) {
            runCatching { context.contentResolver.delete(Uri.parse(old), null, null) }
        }
        m.put(filmUri.toString(), clearUri.toString())
        prefs(context).edit().putString(KEY_MAP, m.toString()).apply()
    }

    fun clearFor(context: Context, filmUri: Uri): Uri? =
        map(context).optString(filmUri.toString()).takeIf { it.isNotEmpty() }?.let(Uri::parse)

    /** Delete the clear copy that belongs to [filmUri] (when the film photo is deleted). */
    @Synchronized
    fun deleteFor(context: Context, filmUri: Uri) {
        val clear = clearFor(context, filmUri) ?: return
        runCatching { context.contentResolver.delete(clear, null, null) }
        val m = map(context)
        m.remove(filmUri.toString())
        prefs(context).edit().putString(KEY_MAP, m.toString()).apply()
    }
}
