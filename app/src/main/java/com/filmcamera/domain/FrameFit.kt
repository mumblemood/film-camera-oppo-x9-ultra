package com.filmcamera.domain

/**
 * 3:2 frame-fit rule (spec §11.4 S1). Pure math, unit-tested.
 *
 * bottomArea reserves space below the viewfinder for the dock rows
 * (utility 56 + film 80 + shutter 88 + even gaps/padding).
 * always OUTSIDE the frame. frameHeight = min(screenWidth × 1.5, availableHeight − bottomArea);
 * frameWidth = frameHeight / 1.5, centred.
 */
object FrameFit {
    const val BOTTOM_AREA_DP = 264f
    const val CAROUSEL_DP = 80f
    const val SHUTTER_ROW_DP = 88f
    const val PADDING_DP = 96f

    data class Size(val width: Float, val height: Float) {
        val aspect: Float get() = if (!height.isFinite() || height <= 0f) 0f else width / height
    }

    private fun usable(w: Float, h: Float) = w.isFinite() && h.isFinite() && w > 0f && h > 0f

    /**
     * @param screenWidthPx full width available to the frame column.
     * @param availableHeightPx height available ABOVE the bottom dock (i.e. screen - bottomArea already subtracted by caller is NOT assumed; see overload).
     * Degenerate sizes (tiny split-screen windows) return a zero Size instead of
     * throwing: this runs during composition, where an exception is a crash.
     */
    fun frameSize(screenWidthPx: Float, availableHeightPx: Float): Size {
        if (!usable(screenWidthPx, availableHeightPx)) return Size(0f, 0f)
        val height = minOf(screenWidthPx * 1.5f, availableHeightPx)
        return Size(width = height / 1.5f, height = height)
    }

    /** Convenience: full screen size in, bottom area (already in px) subtracted here. */
    fun frameSizeForScreen(screenWidthPx: Float, screenHeightPx: Float, bottomAreaPx: Float): Size =
        frameSize(screenWidthPx, screenHeightPx - bottomAreaPx)

    /**
     * Full-sensor frame (owner decision 2026-12-13: no crop). [sensorAspect] is the
     * sensor readout w/h (default 4:3); portrait frame w/h is its reciprocal.
     * Fits within screen width and available height above the bottom dock.
     * Degenerate sizes return Size(0,0) instead of throwing (composition-safe).
     */
    fun frameSizeFullSensor(
        screenWidthPx: Float,
        availableHeightPx: Float,
        portrait: Boolean,
        sensorAspect: Float = 4f / 3f,
    ): Size {
        if (!usable(screenWidthPx, availableHeightPx)) return Size(0f, 0f)
        val asp = if (sensorAspect.isFinite() && sensorAspect > 0f) sensorAspect else 4f / 3f
        val portraitAsp = if (asp >= 1f) 1f / asp else asp
        val landscapeAsp = if (asp >= 1f) asp else 1f / asp
        return if (portrait) {
            val h = minOf(screenWidthPx / portraitAsp, availableHeightPx)
            Size(width = h * portraitAsp, height = h)
        } else {
            val w = minOf(screenWidthPx, availableHeightPx * landscapeAsp)
            Size(width = w, height = w / landscapeAsp)
        }
    }
}
