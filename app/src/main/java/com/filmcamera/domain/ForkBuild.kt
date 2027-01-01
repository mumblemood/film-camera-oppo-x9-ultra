package com.filmcamera.domain

/**
 * Identity of a build of this fork (Film Camera X9), for the in-app update check. Two channels
 * that never update into each other (different signing key and package id):
 * - signed release: version name "1.3.50.2" (upstream version + fork release number),
 *   GitHub tag "x9-1.3.50.2"
 * - test build: version name "1.3.50+24" (24 = CI run number), GitHub tag "debug-24"
 * Pure Kotlin, covered by the core tests.
 */
data class ForkBuild(val isRelease: Boolean, val number: List<Int>) {

    /** As shown in the update dialog: "1.3.50.2" or "build 24". */
    val label: String get() = if (isRelease) number.joinToString(".") else "build ${number.first()}"

    /** True only within the same channel. */
    fun isNewerThan(other: ForkBuild): Boolean {
        if (isRelease != other.isRelease) return false
        for (i in 0 until maxOf(number.size, other.number.size)) {
            val a = number.getOrElse(i) { 0 }
            val b = other.number.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    companion object {
        private val DEBUG_TAG = Regex("^debug-(\\d+)$")
        private val RELEASE_VERSION = Regex("^\\d+(\\.\\d+){3,}$")

        /** Installed build; local builds without a number count as test build 0. */
        fun installed(versionName: String): ForkBuild =
            release(versionName) ?: ForkBuild(
                false,
                listOf(versionName.substringAfter('+', "").trim().toIntOrNull()?.coerceAtLeast(0) ?: 0),
            )

        /** Build behind a GitHub tag, null for tags that are not fork builds. */
        fun fromTag(tag: String): ForkBuild? {
            val t = tag.trim()
            if (t.startsWith("x9-")) return release(t.removePrefix("x9-"))
            return DEBUG_TAG.find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { ForkBuild(false, listOf(it)) }
        }

        private fun release(version: String): ForkBuild? {
            val v = version.trim()
            if (!RELEASE_VERSION.matches(v)) return null
            val parts = v.split('.').map { it.toIntOrNull() ?: return null }
            return ForkBuild(true, parts)
        }
    }
}
