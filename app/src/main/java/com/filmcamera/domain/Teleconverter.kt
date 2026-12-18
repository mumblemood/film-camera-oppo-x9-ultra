package com.filmcamera.domain

import kotlin.math.roundToInt

/**
 * Optional clip-on teleconverter: the Hasselblad teleconverter from OPPO's Find X9 Ultra
 * photography kit ("Earth Explorer" kit). It sits in front of the phone's 70mm 3x tele and
 * magnifies it ~4.28x to 300mm (35mm-equivalent). Its optics deliver the frame upside down
 * (rotated 180°), which OPPO's own camera corrects in its dedicated teleconverter mode.
 *
 * Purely additive: it is only offered when the TELE lens is a ~70mm module, so phones such
 * as the vivo X200 Pro (85mm tele) never see it and behave exactly as before.
 */
object Teleconverter {
    /** Optical magnification of the converter. */
    const val FACTOR = 4.28f

    /** Rotation the converter's optics add to the image (degrees, clockwise). */
    const val OPTIC_ROTATION_DEG = 180

    /** TELE focal range (35mm-equivalent) the converter is built for (Find X9 Ultra: 70mm). */
    val SUPPORTED_TELE_MM = 60..80

    /** Whether the converter can be used with a TELE lens of [teleMm] (null = no tele). */
    fun supports(teleMm: Int?): Boolean = teleMm != null && teleMm in SUPPORTED_TELE_MM

    /** Resulting 35mm-equivalent focal length with the converter mounted (70mm -> 300mm). */
    fun effectiveMm(teleMm: Int): Int = (teleMm * FACTOR).roundToInt()

    /** Display rotation (CW) for a frame shot through the converter. */
    fun correctedRotationCw(rotationCw: Int): Int = ((rotationCw + OPTIC_ROTATION_DEG) % 360 + 360) % 360
}
