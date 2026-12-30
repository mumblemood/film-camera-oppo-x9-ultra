package com.filmcamera.domain

/**
 * Build number of this fork (Film Camera X9). CI publishes every APK as a release tagged
 * "debug-<n>" and stamps the same number into the version name as "1.3.50+<n>", so the
 * in-app update check can compare the two. Pure Kotlin, covered by the core tests.
 */
object ForkBuild {
    private val TAG = Regex("^debug-(\\d+)$")

    /** Build number behind "+" in the installed version name; 0 for local builds without one. */
    fun installed(versionName: String): Int =
        versionName.substringAfter('+', "").trim().toIntOrNull()?.coerceAtLeast(0) ?: 0

    /** Build number of a release tag, null for tags that are not fork builds. */
    fun fromTag(tag: String): Int? = TAG.find(tag.trim())?.groupValues?.get(1)?.toIntOrNull()
}
