package com.filmcamera.domain

/**
 * Film stocks (spec §1, §9, §11.6). Pure Kotlin: no Android/Compose imports so
 * this file compiles and tests on any JVM (see tools/run_core_tests.sh).
 * Accent colours are ARGB Longs in domain; UI maps them to Compose Color.
 *
 * Profile IDs verified against pinned spektrafilm tree
 * (pinned commit 3bb2c2d, spektrafilm profile JSON files) — see docs/VERIFY.md.
 */
enum class FilmPath { NEGATIVE_PRINT, POSITIVE_SCAN }

enum class Film(
    /** spektrafilm profile id (film layer). */
    val profileId: String,
    /** spektrafilm paper profile id; null for Path P (scan the film, spec §8.1). */
    val paperProfileId: String?,
    val label: String,
    /** Base stock speed. Classic Chrome has no ISO of its own; value = base stock (§9 M8 fit). */
    val iso: Int,
    /** Per-film UI accent, small marks only (spec §11.3). ARGB. */
    val accentArgb: Long,
    val path: FilmPath,
) {
    PORTRA_400(
        profileId = "kodak_portra_400",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 400",
        iso = 400,
        accentArgb = 0xFFE8A87CL,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    GOLD_200(
        profileId = "kodak_gold_200",
        paperProfileId = "kodak_endura_premier",
        label = "Gold 200",
        iso = 200,
        accentArgb = 0xFFF2B134L,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    FUJI_C200(
        profileId = "fujifilm_c200",
        paperProfileId = "fujifilm_crystal_archive_typeii",
        label = "Fuji C200",
        iso = 200,
        accentArgb = 0xFF4FAE7BL,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    /**
     * Imagined film (spec §9). Base stock is DECIDED at M8 by ΔE fitting:
     * candidates fujifilm_provia_100f (Fuji's design baseline) and
     * kodak_kodachrome_64. Until then this is the Provia candidate —
     * do not bake Classic Chrome assets before the M8 fit.
     */
    CLASSIC_CHROME(
        profileId = "fujifilm_provia_100f",
        paperProfileId = null,
        label = "Classic Chrome",
        iso = 100,
        accentArgb = 0xFF8AA3ADL,
        path = FilmPath.POSITIVE_SCAN,
    ),
    // --- Added from the pinned spektrafilm tree (profile info.type/target_print verified
    // in data/profiles/*.json at the pin; see docs/VERIFY.md). Paper = target_print. ---
    EKTAR_100(
        profileId = "kodak_ektar_100",
        paperProfileId = "kodak_portra_endura",
        label = "Ektar 100",
        iso = 100,
        accentArgb = 0xFF5B8DEFL,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    PORTRA_800(
        profileId = "kodak_portra_800",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 800",
        iso = 800,
        accentArgb = 0xFFB07CC6L,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    PRO_400H(
        profileId = "fujifilm_pro_400h",
        paperProfileId = "fujifilm_crystal_archive_typeii",
        label = "Pro 400H",
        iso = 400,
        accentArgb = 0xFF7FB5A8L,
        path = FilmPath.NEGATIVE_PRINT,
    ),
    VELVIA_100(
        profileId = "fujifilm_velvia_100",
        paperProfileId = null,
        label = "Velvia 100",
        iso = 100,
        accentArgb = 0xFF2E7D32L,
        path = FilmPath.POSITIVE_SCAN,
    ),
    KODACHROME_64(
        profileId = "kodak_kodachrome_64",
        paperProfileId = null,
        label = "Kodachrome 64",
        iso = 64,
        accentArgb = 0xFFE2574CL,
        path = FilmPath.POSITIVE_SCAN,
    );

    /** Edge-print label echoing film rebate markings (spec §11.3), e.g. "PORTRA 400 ▸ 14 ▸ 14A". */
    fun edgePrint(frameNumber: Int): String = "${label.uppercase()} ▸ $frameNumber ▸ ${frameNumber}A"
}
