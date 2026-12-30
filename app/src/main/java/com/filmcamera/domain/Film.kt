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
    /** Base stock speed. (CLASSIC_CHROME slot = Provia 100F box speed.) */
    val iso: Int,
    /** Per-film UI accent, small marks only (spec §11.3). ARGB. */
    val accentArgb: Long,
    val path: FilmPath,
    /** Alternate print paper offered in re-develop (cine stocks only): the RA-4
     *  alternative to the default Vision 2383 cinema print film. */
    val altPaperProfileId: String? = null,
    /** Digital-mode display name override (beta.80). Only CLASSIC_CHROME sets
     *  it: "Classic Chrome" is a Fuji X-Series digital simulation recipe, NOT
     *  a film stock - spektrafilm has no such profile. Physics label stays the
     *  real baked stock (Provia 100F); Digital lineup shows the recipe name. */
    val simLabel: String? = null,
    /** Physics default multiplier. 1.0 = the pinned spektrafilm digest;
     *  stock differences live in the packed low-level profile values. */
    val halationScaleDefault: Float = 1f,
    /** Digital-mode (Mode B) halation default override; null = derive from
     *  halationScaleDefault (0 -> 0, else 1.0). GOLD_200 sets 2.0 (owner:
     *  Mode B form at 1.0 reads weak next to Mode A 3.0; Mode A default
     *  halationScaleDefault stays untouched). See VERIFY.md halation v6. */
    val digitalHalationScaleDefault: Float? = null,
    /** Grain amount/size defaults: 1.0 = reference grain parameters. */
    val grainScaleDefault: Float = 1.0f,
    val grainSizeDefault: Float = 1.0f,
    /** Reference print-curve morph is inactive by default; all gamma factors 1.0. */
    val printGammaDefault: Float = 1.0f,
    /** Experimental per-channel print-gamma defaults. Only set for stocks with a
     *  verified signature correction; defaults are identity (1.0) for all others. */
    val printGammaRDefault: Float = 1.0f,
    val printGammaGDefault: Float = 1.0f,
    val printGammaBDefault: Float = 1.0f,
    /** In-emulsion scatter default. Universal 1.0 = reference scatter_amount
     *  (identical for every film in spektrafilm; per-film deviations tried in
     *  beta.44 were unsourced and reverted in beta.47). */
    val scatterScaleDefault: Float = 1f,
    /** Scanner white/black level correction defaults (spektrafilm ScannerParams). */
    val scannerWhiteCorrectionDefault: Boolean = false,
    val scannerBlackCorrectionDefault: Boolean = false,
    val scannerWhiteLevelDefault: Float = 0.98f,
    val scannerBlackLevelDefault: Float = 0.01f,
    /** Film density curve gamma default (spektrafilm FilmRenderingParams). */
    val densityCurveGammaDefault: Float = 1.0f,
    /** Glare (scan veil) defaults (spektrafilm GlareParams). */
    val glarePercentDefault: Float = 0.03f,
    val glareRoughnessDefault: Float = 0.7f,
    val glareBlurDefault: Float = 0.5f,
    /** beta.73: Digital Sim (Mode B) verified-real-film gate. True only for
     *  stocks whose Mode B pack passed measured-patch + detailed-look A/B
     *  verification against real film prints (Gold 200 / Portra 400 first).
     *  Digital Sim pickers list only verified stocks; every stock remains
     *  available in Spektrafilm (Mode A). */
    val simVerified: Boolean = false,
    /** beta.82: Digital-only entries (bastibe measured-LUT sims with no
     *  spektrafilm film profile). Excluded from the Physics picker; their
     *  packs live in packs_sim only, never packs/. */
    val simOnly: Boolean = false,
) {
    PORTRA_400(
        profileId = "kodak_portra_400",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 400",
        iso = 400,
        accentArgb = 0xFFE8A87CL,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    GOLD_200(
        profileId = "kodak_gold_200",
        paperProfileId = "kodak_portra_endura",  // pinned spektrafilm info.target_print
        label = "Gold 200",
        iso = 200,
        accentArgb = 0xFFF2B134L,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_endura_premier",  // optional harder-shoulder alternate
        // Digital uses its independent PoLUT recipe and Digital-specific
        // halation default. Physics defaults deliberately follow the pinned
        // spektrafilm digest (1.0 multipliers; weak-AH low-level profile).
        digitalHalationScaleDefault = 2.0f,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    FUJI_C200(
        profileId = "fujifilm_c200",
        paperProfileId = "fujifilm_crystal_archive_typeii",
        label = "Fuji C200",
        iso = 200,
        accentArgb = 0xFF4FAE7BL,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    /**
     * Fujifilm Provia 100F (spektrafilm fujifilm_provia_100f, positive scan
     * Path P) — the real stock this slot bakes. Labelled "Classic Chrome"
     * since spec §9 (imagined-film placeholder for a Fuji X digital recipe);
     * corrected beta.80: that recipe name is shown only as the Digital-mode
     * simLabel, Physics mode names the actual film.
     */
    CLASSIC_CHROME(
        profileId = "fujifilm_provia_100f",
        paperProfileId = null,
        label = "Provia 100F",
        iso = 100,
        accentArgb = 0xFF8AA3ADL,
        path = FilmPath.POSITIVE_SCAN,
        simLabel = "Classic Chrome",
        simVerified = true,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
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
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    PORTRA_800(
        profileId = "kodak_portra_800",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 800",
        iso = 800,
        accentArgb = 0xFFB07CC6L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    PORTRA_800_PUSH1(
        profileId = "kodak_portra_800_push1",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 800 +1",
        iso = 800,
        accentArgb = 0xFFB47CD0L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    PORTRA_800_PUSH2(
        profileId = "kodak_portra_800_push2",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 800 +2",
        iso = 800,
        accentArgb = 0xFF9B5DB6L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    PRO_400H(
        profileId = "fujifilm_pro_400h",
        paperProfileId = "fujifilm_crystal_archive_typeii",
        label = "Pro 400H",
        iso = 400,
        accentArgb = 0xFF7FB5A8L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VELVIA_100(
        profileId = "fujifilm_velvia_100",
        paperProfileId = null,
        label = "Velvia 100",
        iso = 100,
        accentArgb = 0xFF66BB6AL,
        path = FilmPath.POSITIVE_SCAN,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    // --- Digital-only bastibe measured-LUT sims (beta.82, owner cherry-pick).
    // No spektrafilm film profile exists for these sims; packs_sim only. ---
    BASTIBE_PROVIA(
        profileId = "bastibe_provia",
        paperProfileId = null,
        label = "Provia",
        iso = 100,
        accentArgb = 0xFF5B8C5AL,
        path = FilmPath.POSITIVE_SCAN,
        simOnly = true,
        grainScaleDefault = 0.0f,
        grainSizeDefault = 0.8f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 0.0f,
    ),
    BASTIBE_ASTIA(
        profileId = "bastibe_astia",
        paperProfileId = null,
        label = "Astia",
        iso = 100,
        accentArgb = 0xFFC98A9AL,
        path = FilmPath.POSITIVE_SCAN,
        simOnly = true,
        grainScaleDefault = 0.0f,
        grainSizeDefault = 0.8f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 0.0f,
    ),
    BASTIBE_PRONEGHI(
        profileId = "bastibe_proneg_hi",
        paperProfileId = null,
        label = "Pro Neg Hi",
        iso = 400,
        accentArgb = 0xFFD9A05BL,
        path = FilmPath.NEGATIVE_PRINT,
        simOnly = true,
        grainScaleDefault = 0.0f,
        grainSizeDefault = 0.8f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 0.0f,
    ),
    BASTIBE_PRONEGSTD(
        profileId = "bastibe_proneg_std",
        paperProfileId = null,
        label = "Pro Neg Std",
        iso = 400,
        accentArgb = 0xFFB9C4ADL,
        path = FilmPath.NEGATIVE_PRINT,
        simOnly = true,
        grainScaleDefault = 0.0f,
        grainSizeDefault = 0.8f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 0.0f,
    ),
    KODACHROME_64(
        profileId = "kodak_kodachrome_64",
        paperProfileId = null,
        label = "Kodachrome 64",
        iso = 64,
        accentArgb = 0xFFE2574CL,
        path = FilmPath.POSITIVE_SCAN,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    // --- Added round: the remaining filming stocks in the same pinned spektrafilm tree.
    // Paper = each profile's info.target_print (verified in data/profiles/*.json at the pin):
    // still negatives print on RA-4 paper; the cine stocks (Vision3, Verita) print onto
    // Kodak Vision 2383 print film; Ektachrome 100 is positive (Path P) like the slides above.
    // The bake/validate CI lines must use the same pairing — wrong print profile, wrong look. ---
    PORTRA_160(
        profileId = "kodak_portra_160",
        paperProfileId = "kodak_portra_endura",
        label = "Portra 160",
        iso = 160,
        accentArgb = 0xFFD8BFA3L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    XTRA_400(
        profileId = "fujifilm_xtra_400",
        paperProfileId = "fujifilm_crystal_archive_typeii",
        label = "X-Tra 400",
        iso = 400,
        accentArgb = 0xFF4A90D9L,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    ULTRAMAX_400(
        profileId = "kodak_ultramax_400",
        paperProfileId = "kodak_portra_endura",
        label = "Ultramax 400",
        iso = 400,
        accentArgb = 0xFFFF8A3DL,
        path = FilmPath.NEGATIVE_PRINT,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    EKTACHROME_100(
        profileId = "kodak_ektachrome_100",
        paperProfileId = null,
        label = "Ektachrome 100",
        iso = 100,
        accentArgb = 0xFF7DD3FCL,
        path = FilmPath.POSITIVE_SCAN,
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VISION3_50D(
        profileId = "kodak_vision3_50d",
        paperProfileId = "kodak_2383",
        label = "Vision3 50D",
        iso = 50,
        accentArgb = 0xFF9FB6C3L,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_portra_endura",
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VISION3_250D(
        profileId = "kodak_vision3_250d",
        paperProfileId = "kodak_2383",
        label = "Vision3 250D",
        iso = 250,
        accentArgb = 0xFF7FA6B8L,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_portra_endura",
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VISION3_200T(
        profileId = "kodak_vision3_200t",
        paperProfileId = "kodak_2383",
        label = "Vision3 200T",
        iso = 200,
        accentArgb = 0xFFD9A05AL,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_portra_endura",
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VISION3_500T(
        profileId = "kodak_vision3_500t",
        paperProfileId = "kodak_2383",
        label = "Vision3 500T",
        iso = 500,
        accentArgb = 0xFFE08A3CL,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_portra_endura",
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    ),
    VERITA_200D(
        profileId = "kodak_verita_200d",
        paperProfileId = "kodak_2383",
        label = "Verita 200D",
        iso = 200,
        accentArgb = 0xFFE4572EL,
        path = FilmPath.NEGATIVE_PRINT,
        altPaperProfileId = "kodak_portra_endura",
        grainScaleDefault = 1.0f,
        grainSizeDefault = 1.0f,
        printGammaDefault = 1.0f,
        scatterScaleDefault = 1.0f,
        halationScaleDefault = 1.0f,
    );

    /** Edge-print label echoing film rebate markings (spec §11.3), e.g. "PORTRA 400 ▸ 14 ▸ 14A". */
    fun edgePrint(frameNumber: Int): String = "${label.uppercase(java.util.Locale.US)} ▸ $frameNumber ▸ ${frameNumber}A"

    /** Print papers offered for this stock in re-develop (default + optional alternate). */
    fun paperOptions(): List<String> = listOfNotNull(paperProfileId, altPaperProfileId)

    /** Effective Digital-mode halation default (see digitalHalationScaleDefault). */
    val digitalHalationScaleEff: Float
        get() = digitalHalationScaleDefault ?: if (halationScaleDefault == 0f) 0f else 1f

    /** Name shown in pickers for the given engine mode (beta.80: only the
     *  Provia slot differs - "Classic Chrome" recipe name in Digital). */
    fun displayLabel(digitalSim: Boolean): String = if (digitalSim) simLabel ?: label else label

    /** beta.83: nearest equivalent stock in the other engine mode, for
     *  cross-mode re-develop (same DNG). Self when visible in target mode. */
    fun counterpartForMode(digital: Boolean): Film = if (digital) when (this) {
        CLASSIC_CHROME, VELVIA_100 -> this
        KODACHROME_64, EKTACHROME_100, FUJI_C200,
        BASTIBE_PROVIA, BASTIBE_ASTIA -> CLASSIC_CHROME
        else -> GOLD_200
    } else when (this) {
        BASTIBE_PROVIA, BASTIBE_ASTIA -> CLASSIC_CHROME
        BASTIBE_PRONEGHI, BASTIBE_PRONEGSTD -> GOLD_200
        else -> if (simOnly) GOLD_200 else this
    }

    companion object {
        /** Stocks selectable in the given engine mode (beta.73: Digital Sim
         *  lists only simVerified stocks; Spektrafilm lists all). */
        fun visibleFilms(digitalSim: Boolean): List<Film> =
            if (digitalSim) entries.filter { it.simVerified } else entries.filter { !it.simOnly }

        /** Match a stored display label (EXIF/sidecar/roll meta) back to a
         *  stock, either mode's name - old photos labelled "Classic Chrome"
         *  resolve to the Provia slot via its simLabel (beta.80). */
        fun fromLabel(s: String?): Film? =
            if (s == null) null else entries.firstOrNull { it.label == s || it.simLabel == s }

        fun paperLabel(paperId: String?): String = when (paperId) {
            "kodak_2383" -> "2383 print film"
            "kodak_portra_endura" -> "Portra Endura"
            "kodak_endura_premier" -> "Endura Premier"
            "fujifilm_crystal_archive_typeii" -> "Crystal Archive"
            null -> "—"
            else -> paperId
        }
    }
}
