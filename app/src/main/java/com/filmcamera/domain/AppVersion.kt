package com.filmcamera.domain

/**
 * Semantic version for in-app update checks (no Android dependencies so it can be
 * covered by the JVM core tests). Accepts release tags with an optional leading
 * "v", numeric components with leading zeros, an optional "-prerelease" suffix
 * and optional "+build" metadata (ignored for ordering).
 */
data class AppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<AppVersion> {
    val isPrerelease: Boolean get() = preRelease.isNotEmpty()

    override fun compareTo(other: AppVersion): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        // A release outranks any prerelease of the same major.minor.patch.
        if (!isPrerelease && other.isPrerelease) return 1
        if (isPrerelease && !other.isPrerelease) return -1
        for (i in 0 until minOf(preRelease.size, other.preRelease.size)) {
            val a = preRelease[i]
            val b = other.preRelease[i]
            val an = a.toIntOrNull()
            val bn = b.toIntOrNull()
            val cmp = when {
                an != null && bn != null -> an.compareTo(bn)
                an != null -> -1 // numeric identifiers sort before alphanumeric ones
                bn != null -> 1
                else -> a.compareTo(b)
            }
            if (cmp != 0) return cmp
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    override fun toString(): String {
        val core = "$major.$minor.$patch"
        return if (isPrerelease) "$core-${preRelease.joinToString(".")}" else core
    }

    companion object {
        fun parse(raw: String): AppVersion? {
            var s = raw.trim()
            if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1)
            if (s.isEmpty()) return null
            // Build metadata is ignored for precedence.
            s = s.substringBefore("+")
            if (s.isEmpty()) return null
            val dash = s.indexOf('-')
            val core = if (dash >= 0) s.substring(0, dash) else s
            val preRaw = if (dash >= 0) s.substring(dash + 1) else ""
            if (dash >= 0 && preRaw.isEmpty()) return null
            val parts = core.split(".")
            if (parts.size !in 1..3) return null
            val nums = parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
            val pre = if (preRaw.isEmpty()) {
                emptyList()
            } else {
                val ids = preRaw.split(".")
                if (ids.any { it.isEmpty() }) return null
                ids
            }
            return AppVersion(
                major = nums.getOrElse(0) { 0 },
                minor = nums.getOrElse(1) { 0 },
                patch = nums.getOrElse(2) { 0 },
                preRelease = pre,
            )
        }
    }
}
