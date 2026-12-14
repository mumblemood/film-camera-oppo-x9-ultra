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
        val aspect: Float get() = if (height == 0f) 0f else width / height
    }

    /**
     * @param screenWidthPx full width available to the frame column.
     * @param availableHeightPx height available ABOVE the bottom dock (i.e. screen - bottomArea already subtracted by caller is NOT assumed; see overload).
     */
    fun frameSize(screenWidthPx: Float, availableHeightPx: Float): Size {
        require(screenWidthPx > 0f && availableHeightPx > 0f) {
            "screen size must be positive: ${screenWidthPx}x${availableHeightPx}"
        }
        val height = minOf(screenWidthPx * 1.5f, availableHeightPx)
        return Size(width = height / 1.5f, height = height)
    }

    /** Convenience: full screen size in, bottom area (already in px) subtracted here. */
    fun frameSizeForScreen(screenWidthPx: Float, screenHeightPx: Float, bottomAreaPx: Float): Size =
        frameSize(screenWidthPx, screenHeightPx - bottomAreaPx)

    /**
     * Full-sensor frame (owner decision 2026-12-13: no crop). Sensor is 4:3;
     * in portrait display that is a 3:4 (w/h=0.75) frame, in landscape 4:3 (w/h=1.333).
     * Fits within screen width and available height above the bottom dock.
     */
    fun frameSizeFullSensor(screenWidthPx: Float, availableHeightPx: Float, portrait: Boolean): Size {
        require(screenWidthPx > 0f && availableHeightPx > 0f)
        return if (portrait) {
            val h = minOf(screenWidthPx / 0.75f, availableHeightPx)
            Size(width = h * 0.75f, height = h)
        } else {
            val w = minOf(screenWidthPx, availableHeightPx * (4f / 3f))
            Size(width = w, height = w * 0.75f)
        }
    }
}
