package com.filmcamera.domain

import kotlin.math.abs

/**
 * Assigns detected cameras (35mm-equivalent focal lengths) to the lens selector roles.
 * Pure Kotlin so both rules are covered by the core tests.
 *
 * Default (upstream): rank by focal length, because modern mains are no longer ~23mm
 * (vivo X300 Ultra: 14/35/85). With more than three cameras only the shortest, the main
 * and the longest get a slot.
 *
 * Fork: phones with a normal tele AND a periscope beyond [PERISCOPE_MM] (Oppo Find X9
 * Ultra: 14/23/70/230) use fixed focal bands instead, so the short tele stays TELE and
 * the periscope becomes TELE2. No phone without such a pair takes this path.
 */
object LensRoles {
    /** A tele longer than this is a second tele (TELE2) when a shorter one exists too. */
    const val PERISCOPE_MM = 150

    private fun band(mm: Int): CameraLens = when {
        mm < 19 -> CameraLens.ULTRA_WIDE
        mm <= 34 -> CameraLens.MAIN
        mm <= PERISCOPE_MM -> CameraLens.TELE
        else -> CameraLens.TELE2
    }

    /** Role -> index into [focalMm] (the cameras in discovery order). */
    fun assign(focalMm: List<Float>): Map<CameraLens, Int> {
        val mm = focalMm.map { Math.round(it) }
        // Bands: the first camera found in each band wins (discovery order).
        val banded = LinkedHashMap<CameraLens, Int>()
        mm.forEachIndexed { i, v -> banded.getOrPut(band(v)) { i } }
        val hasPeriscopePair = CameraLens.MAIN in banded && CameraLens.TELE in banded && CameraLens.TELE2 in banded
        if (hasPeriscopePair) return banded

        // Ascending, collapsing the same lens exposed twice (logical parent + physical id).
        val distinct = mutableListOf<Int>()
        for (i in focalMm.indices.sortedBy { focalMm[it] }) {
            val prev = distinct.lastOrNull()
            if (prev != null && focalMm[i] <= focalMm[prev] * 1.06f) continue
            distinct += i
        }
        return when (distinct.size) {
            0 -> emptyMap()
            1 -> mapOf(CameraLens.MAIN to distinct[0])
            2 -> mapOf(CameraLens.MAIN to distinct[0], CameraLens.TELE to distinct[1])
            else -> mapOf(
                CameraLens.ULTRA_WIDE to distinct.first(),
                CameraLens.MAIN to distinct.subList(1, distinct.size - 1).minByOrNull { abs(mm[it] - 26) }!!,
                CameraLens.TELE to distinct.last(),
            )
        }
    }
}
