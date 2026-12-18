package com.filmcamera.data

import android.content.Context
import android.content.SharedPreferences
import com.filmcamera.domain.Exposure
import org.json.JSONObject

/** App settings + roll bookkeeping (spec §11.4 S5, §10 keep-DNG, §11.4 frame numbers). */
object Prefs {
    private const val NAME = "film_camera"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var keepDng: Boolean
        get() = prefsCached.keepDng
        set(v) { prefsCached.keepDng = v }

    // Lightweight cached accessor (avoids repeated getSharedPreferences in composition).
    @Volatile
    private lateinit var prefsCached: PrefsImpl
    private class PrefsImpl(val sp: SharedPreferences) {
        // Every getter is type-corruption-safe: a stored value of the wrong type
        // (downgrade/backup/manual edit) must fall back to the default, never throw
        // ClassCastException on the startup path.
        var keepDng: Boolean
            get() = runCatching { sp.getBoolean("keep_dng", false) }.getOrDefault(false)
            set(v) = sp.edit().putBoolean("keep_dng", v).apply()
        var gamut: Int  // 0=sRGB, 1=Display P3
            get() = runCatching { sp.getInt("gamut", 0) }.getOrDefault(0).coerceIn(0, 1)
            set(v) = sp.edit().putInt("gamut", v.coerceIn(0, 1)).apply()
        var haptics: Boolean
            get() = runCatching { sp.getBoolean("haptics", true) }.getOrDefault(true)
            set(v) = sp.edit().putBoolean("haptics", v).apply()
        var exportDng: Boolean
            get() = runCatching { sp.getBoolean("export_dng", false) }.getOrDefault(false)
            set(v) = sp.edit().putBoolean("export_dng", v).apply()
        var grid: String
            get() = runCatching { sp.getString("grid", "OFF") }.getOrNull() ?: "OFF"
            set(v) = sp.edit().putString("grid", v).apply()
        var lastFilm: String
            get() = runCatching { sp.getString("last_film", "kodak_portra_400") }.getOrNull() ?: "kodak_portra_400"
            set(v) = sp.edit().putString("last_film", v).apply()
        var compareHintShown: Boolean
            get() = runCatching { sp.getBoolean("compare_hint_shown", false) }.getOrDefault(false)
            set(v) = sp.edit().putBoolean("compare_hint_shown", v).apply()
        var onboardingSeen: Boolean
            get() = runCatching { sp.getBoolean("onboarding_seen", false) }.getOrDefault(false)
            set(v) = sp.edit().putBoolean("onboarding_seen", v).apply()
        var nextFrame: Int
            get() = runCatching { sp.getInt("next_frame", 1) }.getOrDefault(1).coerceAtLeast(1)
            // commit(): a frame number must be durable before the next shot. With apply() a
            // killed/restarted process could hand out the same number again (v0.5.6 exports
            // contained three different shots all named FC_Pro400H_31).
            set(v) { sp.edit().putInt("next_frame", v).commit() }
        // Save State (opt-in): when on, session choices (film via lastFilm, EV, lens, zoom)
        // are persisted continuously and restored on next launch. Always persisted itself.
        var saveState: Boolean
            get() = runCatching { sp.getBoolean("save_state", true) }.getOrDefault(true)
            set(v) = sp.edit().putBoolean("save_state", v).apply()
        var shutterVolumeKey: String
            get() = runCatching { sp.getString("shutter_volume_key", "OFF") }.getOrNull() ?: "OFF"
            set(v) = sp.edit().putString("shutter_volume_key", v).apply()
        var sessionEv: Float
            get() = runCatching { sp.getFloat("session_ev", 0f) }.getOrDefault(0f)
            set(v) = sp.edit().putFloat("session_ev", if (v.isFinite()) v else 0f).apply()
        var sessionLens: String
            get() = runCatching { sp.getString("session_lens", "MAIN") }.getOrNull() ?: "MAIN"
            set(v) = sp.edit().putString("session_lens", v).apply()
        var sessionZoom: Float
            get() = runCatching { sp.getFloat("session_zoom", 1f) }.getOrDefault(1f)
            set(v) = sp.edit().putFloat("session_zoom", if (v.isFinite()) v else 1f).apply()
    }

    @Synchronized
    fun init(context: Context) {
        if (!::prefsCached.isInitialized) prefsCached = PrefsImpl(prefs(context))
    }

    var gamut: Int
        get() = prefsCached.gamut
        set(v) { prefsCached.gamut = v }
    var haptics: Boolean
        get() = prefsCached.haptics
        set(v) { prefsCached.haptics = v }
    var exportDng: Boolean
        get() = prefsCached.exportDng
        set(v) { prefsCached.exportDng = v }
    var grid: String
        get() = prefsCached.grid
        set(v) { prefsCached.grid = v }

    var lastFilmId: String
        get() = prefsCached.lastFilm
        set(v) { prefsCached.lastFilm = v }
    var compareHintShown: Boolean
        get() = prefsCached.compareHintShown
        set(v) { prefsCached.compareHintShown = v }
    var onboardingSeen: Boolean
        get() = prefsCached.onboardingSeen
        set(v) { prefsCached.onboardingSeen = v }

    var saveState: Boolean
        get() = prefsCached.saveState
        set(v) { prefsCached.saveState = v }
    var shutterVolumeKey: String
        get() = prefsCached.shutterVolumeKey
        set(v) { prefsCached.shutterVolumeKey = v }
    var sessionEv: Float
        get() = prefsCached.sessionEv
        set(v) { prefsCached.sessionEv = v }
    var sessionLens: String
        get() = prefsCached.sessionLens
        set(v) { prefsCached.sessionLens = v }
    var sessionZoom: Float
        get() = prefsCached.sessionZoom
        set(v) { prefsCached.sessionZoom = v }

    /** Reset saved session choices (called when Save State is switched off). */
    fun clearSessionState() {
        sessionEv = 0f
        sessionLens = "MAIN"
        sessionZoom = 1f
        lastFilmId = "kodak_portra_400"
    }

    @Synchronized
    fun nextFrame(context: Context): Int {
        init(context)
        val f = prefsCached.nextFrame
        prefsCached.nextFrame = f + 1
        return f
    }

    /** Write back the next free frame after DngCapture advanced past an occupied file,
     *  so the counter never lags the actual files (which caused JPEG name collisions). */
    @Synchronized
    fun setNextFrame(context: Context, value: Int) {
        init(context)
        prefsCached.nextFrame = value.coerceAtLeast(1)
    }

    /** mediaStore uri string -> kept DNG path (enables Viewer re-develop, spec §11.4 S4). */
    @Synchronized
    fun putDngForUri(context: Context, uri: String, dngPath: String) {
        val sp = prefs(context)
        val map = runCatching { JSONObject(sp.getString("dng_map", "{}") ?: "{}") }.getOrDefault(JSONObject())
        map.put(uri, dngPath)
        // commit(): a mapping lost to a kill before apply() flushed silently disabled
        // re-develop for that photo forever.
        sp.edit().putString("dng_map", map.toString()).commit()
    }

    fun dngForUri(context: Context, uri: String): String? {
        val sp = prefs(context)
        val map = runCatching { JSONObject(sp.getString("dng_map", "{}") ?: "{}") }.getOrNull() ?: return null
        return map.optString(uri).takeIf { it.isNotEmpty() }
    }

    /** Forget a uri's DNG mapping (photo deleted) so the map cannot grow without bound. */
    @Synchronized
    fun removeDngForUri(context: Context, uri: String) {
        val sp = prefs(context)
        val map = runCatching { JSONObject(sp.getString("dng_map", "{}") ?: "{}") }.getOrNull() ?: return
        if (!map.has(uri)) return
        map.remove(uri)
        sp.edit().putString("dng_map", map.toString()).commit()
    }

    /** A failed develop job, persisted so Roll can offer Retry after the worker dies. */
    data class FailedJob(
        val jobKey: String,
        val dngPath: String,
        val filmProfileId: String,
        val frame: Int,
        val error: String,
        val gamut: Int,
        val keepDng: Boolean,
        val appliedBiasEv: Float,
        val exportDng: Boolean,
        val filmEv: Float,
        val rotationCw: Int,
        val isRedevelop: Boolean,
        val sceneEv: Float,
        val halationScale: Float,
        val grainScale: Float,
        val bloomScale: Float,
        val caScale: Float,
    )

    private const val FAILED_KEY = "failed_jobs"

    @Synchronized
    fun failedJobs(context: Context): List<FailedJob> {
        val sp = prefs(context)
        val arr = runCatching { org.json.JSONArray(sp.getString(FAILED_KEY, "[]") ?: "[]") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<FailedJob>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += FailedJob(
                jobKey = o.optString("jobKey"),
                dngPath = o.optString("dngPath"),
                filmProfileId = o.optString("filmProfileId"),
                frame = o.optInt("frame", 1),
                error = o.optString("error", "failed"),
                gamut = o.optInt("gamut", 0),
                keepDng = o.optBoolean("keepDng", true),
                appliedBiasEv = o.optDouble("appliedBiasEv", Exposure.AE_BIAS_EV.toDouble()).toFloat(),
                exportDng = o.optBoolean("exportDng", false),
                filmEv = o.optDouble("filmEv", 0.0).toFloat(),
                rotationCw = o.optInt("rotationCw", -1),
                isRedevelop = o.optBoolean("isRedevelop", false),
                sceneEv = o.optDouble("sceneEv", 0.0).toFloat(),
                halationScale = o.optDouble("halationScale", 1.0).toFloat(),
                grainScale = o.optDouble("grainScale", 1.0).toFloat(),
                bloomScale = o.optDouble("bloomScale", 0.0).toFloat(),
                caScale = o.optDouble("caScale", 0.0).toFloat(),
            )
        }
        return out.filter { it.dngPath.isNotEmpty() && it.filmProfileId.isNotEmpty() }
    }

    @Synchronized
    fun addFailedJob(context: Context, job: FailedJob) {
        val sp = prefs(context)
        val arr = runCatching { org.json.JSONArray(sp.getString(FAILED_KEY, "[]") ?: "[]") }.getOrDefault(org.json.JSONArray())
        val kept = org.json.JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("jobKey") != job.jobKey) kept.put(o)
        }
        kept.put(
            JSONObject().apply {
                put("jobKey", job.jobKey); put("dngPath", job.dngPath); put("filmProfileId", job.filmProfileId)
                put("frame", job.frame); put("error", job.error); put("gamut", job.gamut)
                put("keepDng", job.keepDng); put("appliedBiasEv", job.appliedBiasEv.toDouble())
                put("exportDng", job.exportDng); put("filmEv", job.filmEv.toDouble())
                put("rotationCw", job.rotationCw); put("isRedevelop", job.isRedevelop)
                put("sceneEv", job.sceneEv.toDouble()); put("halationScale", job.halationScale.toDouble())
                put("grainScale", job.grainScale.toDouble()); put("bloomScale", job.bloomScale.toDouble())
                put("caScale", job.caScale.toDouble())
            }
        )
        sp.edit().putString(FAILED_KEY, kept.toString()).commit()
    }

    @Synchronized
    fun removeFailedJob(context: Context, jobKey: String) {
        val sp = prefs(context)
        val arr = runCatching { org.json.JSONArray(sp.getString(FAILED_KEY, "[]") ?: "[]") }.getOrNull() ?: return
        val kept = org.json.JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("jobKey") != jobKey) kept.put(o)
        }
        sp.edit().putString(FAILED_KEY, kept.toString()).commit()
    }
}
