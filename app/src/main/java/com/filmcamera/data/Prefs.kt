package com.filmcamera.data

import android.content.Context
import android.content.SharedPreferences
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
    private lateinit var prefsCached: PrefsImpl
    private class PrefsImpl(val sp: SharedPreferences) {
        var keepDng: Boolean
            get() = sp.getBoolean("keep_dng", false)
            set(v) = sp.edit().putBoolean("keep_dng", v).apply()
        var gamut: Int  // 0=sRGB, 1=Display P3
            get() = sp.getInt("gamut", 0)
            set(v) = sp.edit().putInt("gamut", v).apply()
        var haptics: Boolean
            get() = sp.getBoolean("haptics", true)
            set(v) = sp.edit().putBoolean("haptics", v).apply()
        var exportDng: Boolean
            get() = sp.getBoolean("export_dng", false)
            set(v) = sp.edit().putBoolean("export_dng", v).apply()
        var grid: String
            get() = sp.getString("grid", "OFF") ?: "OFF"
            set(v) = sp.edit().putString("grid", v).apply()
        var lastFilm: String
            get() = sp.getString("last_film", "kodak_portra_400") ?: "kodak_portra_400"
            set(v) = sp.edit().putString("last_film", v).apply()
        var compareHintShown: Boolean
            get() = sp.getBoolean("compare_hint_shown", false)
            set(v) = sp.edit().putBoolean("compare_hint_shown", v).apply()
        var onboardingSeen: Boolean
            get() = sp.getBoolean("onboarding_seen", false)
            set(v) = sp.edit().putBoolean("onboarding_seen", v).apply()
        var nextFrame: Int
            get() = sp.getInt("next_frame", 1)
            // commit(): a frame number must be durable before the next shot. With apply() a
            // killed/restarted process could hand out the same number again (v0.5.6 exports
            // contained three different shots all named FC_Pro400H_31).
            set(v) { sp.edit().putInt("next_frame", v).commit() }
        // Save State (opt-in): when on, session choices (film via lastFilm, EV, lens, zoom)
        // are persisted continuously and restored on next launch. Always persisted itself.
        var saveState: Boolean
            get() = sp.getBoolean("save_state", true)
            set(v) = sp.edit().putBoolean("save_state", v).apply()
        var shutterVolumeKey: String
            get() = sp.getString("shutter_volume_key", "OFF") ?: "OFF"
            set(v) = sp.edit().putString("shutter_volume_key", v).apply()
        var sessionEv: Float
            get() = sp.getFloat("session_ev", 0f)
            set(v) = sp.edit().putFloat("session_ev", v).apply()
        var sessionLens: String
            get() = sp.getString("session_lens", "MAIN") ?: "MAIN"
            set(v) = sp.edit().putString("session_lens", v).apply()
        var sessionZoom: Float
            get() = sp.getFloat("session_zoom", 1f)
            set(v) = sp.edit().putFloat("session_zoom", v).apply()
        // Optional Hasselblad teleconverter (Find X9 Ultra kit) mounted on the tele lens.
        // Hardware state, so it is remembered regardless of Save State. Default off.
        var teleconverter: Boolean
            get() = sp.getBoolean("teleconverter", false)
            set(v) = sp.edit().putBoolean("teleconverter", v).apply()
    }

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
    var teleconverter: Boolean
        get() = prefsCached.teleconverter
        set(v) { prefsCached.teleconverter = v }

    /** Reset saved session choices (called when Save State is switched off). */
    fun clearSessionState() {
        sessionEv = 0f
        sessionLens = "MAIN"
        sessionZoom = 1f
    }

    @Synchronized
    fun nextFrame(context: Context): Int {
        init(context)
        val f = prefsCached.nextFrame
        prefsCached.nextFrame = f + 1
        return f
    }

    /** mediaStore uri string -> kept DNG path (enables Viewer re-develop, spec §11.4 S4). */
    fun putDngForUri(context: Context, uri: String, dngPath: String) {
        val sp = prefs(context)
        val map = runCatching { JSONObject(sp.getString("dng_map", "{}") ?: "{}") }.getOrDefault(JSONObject())
        map.put(uri, dngPath)
        sp.edit().putString("dng_map", map.toString()).apply()
    }

    fun dngForUri(context: Context, uri: String): String? {
        val sp = prefs(context)
        val map = runCatching { JSONObject(sp.getString("dng_map", "{}") ?: "{}") }.getOrNull() ?: return null
        return map.optString(uri).takeIf { it.isNotEmpty() }
    }
}
