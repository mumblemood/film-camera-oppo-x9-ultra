# ADR-001 — Reference pin, topology mapping, factorization boundaries

Status: accepted (M0, 2026-12-13). Source: pinned spektrafilm tree read directly.

## Pin
- Repo: https://github.com/andreavolpato/spektrafilm
- Commit: `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc` (2026-06-07, "fix: vlog midgray exposure"), version 0.3.4 (pyproject), tags present v0.3.2/v0.3.3.
- Local clone for M0 only: `~/work/spektrafilm-ref` (not shipped; GPLv3 code is credited, data used under CC BY-SA 4.0 — see Licence correction).

## Verified pipeline (runtime/pipeline.py:_build_topology)
Nodes: `preprocess` (auto_exposure→crop_and_rescale) → `filming.expose` → `filming.develop` →
scan_film ? `scanning.scan` : `printing.expose` → `printing.develop` → `scanning.scan`.
Taps: `rgb_in, rgb_pre, log_e_film, cmy_film, log_e_print, cmy_print, rgb_out`.
This confirms spec §5 order. Path P = `io.scan_film=True` (positive stocks).

## Stage internals that constrain factorization (filming.py / printing.py / scanning.py)
- `filming.expose`: RGB→spectral raw (hanatos2025 default, `settings.rgb_to_raw_method`),
  ×2^exposure_compensation_ev, `boost_highlights` (**image-global: normalizes by frame max**),
  camera diffusion, lens blur, `apply_halation_um` (spatial, on linear raw),
  ×black/white filming correction (scalar, positives only), log10(+1e-10).
  ⇒ Halation must sit on **linear layer-raw before log10**. LUT-A therefore outputs linear raw;
  log10 is a runtime pointwise step. Highlight boost cannot be baked: runtime computes frame max,
  then applies the reference pointwise function of (value, max, boost/range/protect).
- `filming.develop` = `develop_simple` (1D D-logH) → DIR couplers (spatial, on density+log_raw)
  → grain (stochastic, on density). ⇒ L2 split: 1D curves pointwise; DIR spatial correction;
  grain spatial/stochastic at cmy_film. Upstream LUT bake disables DIR diffusion+grain (lut_mode),
  so upstream cubes alone would silently drop DIR — we must not ship them as-is for M4.
- `printing.expose`: spectral enlarger via internal LUT service (`use_enlarger_lut`, default False),
  ×print_exposure, ×B/W printing correction (scalar), enlarger diffusion (off default), log10.
  Auto print exposure = `print_exposure_compensation` (default True) via midgray_compensation ratio
  in `_compute_exposure_factor_midgray`. Keep ON for Path N (spec §8.1).
- `scanning.scan`: CMY→logXYZ (internal scanner LUT option), ×B/W XYZ correction
  (scalar linear map on Y, `clip(m·Y+q,0,1)` — stock constants from stock curves, NOT image-adaptive
  ⇒ factorizable; bake with it OFF, apply m/q at runtime, or bake fixed-on; choose OFF+bake scalars
  into asset JSON so re-tuning §8.4 doesn't need re-bake), glare (print only), XYZ→RGB,
  gamut compression, blur/unsharp, CCTF encode last. No tone curve before engine (spec §5 ✓).

## lut_mode (params_builder.digest_params) = bake conditions
Forces: spatial+stochastic off, auto_exposure off, exposure_comp=0, print_comp off (print_exposure=1),
halation boost_ev=0, scanner B/W corrections off, unsharp off. ⇒ Bake tables under lut_mode params,
keep all scalars (film_ev, print_ev/compensation, B/W m/q, boost params) in per-film asset JSON,
applied at runtime. This is exactly spec §8.2 "exposure scalars out of tables".

## Upstream LUT topologies vs spec §8.2 (builders.py, bundle_text.py)
- 3lut: L1 rgb_in→log_e_film · L2 log_e_film→cmy_film · L3 cmy_film→rgb_out (log_e_print+cmy_print collapsed).
  bundle_text confirms injection points: halation/scatter after L1 (decode+exp to linear),
  grain after L2 (decode D=code·(dmax−dmin)+dmin; dmin≈−0.2 headroom for fog grain).
- Adoption: use 3lut **wires** (ranges, shapers, d_min headroom) as the wire contract.
  Our bake splits further where reference semantics require it:
  L1 = spec LUT-A (linear raw out; log10 runtime) · 1D D-logH · DIR spatial · grain ·
  LUT-B (cmy_film→log_e_print, Path N) · 1D paper curves (`develop_print_morph`, morph params baked) ·
  LUT-C (Path N) / LUT-C′ derived from L3-equivalent with scan_film=True (Path P).
  Path P bake: film positive ⇒ `init_params(film, print)` + `io.scan_film=True`; print params inert.

## Profiles verified (flat dir src/spektrafilm/data/profiles/*.json; info.type/use/antihalation)
- kodak_portra_400: negative/still/strong-AH (halation preset σ65µm, strength R0.015)
- kodak_gold_200: negative/still/weak-AH (R0.08 ⇒ ~5.3× Portra ✓ spec §9)
- fujifilm_c200: negative/still/weak-AH
- fujifilm_provia_100f: positive/still/strong-AH · kodak_kodachrome_64: positive/still/weak-AH
- Papers: kodak_portra_endura (default pairing), kodak_endura_premier, fujifilm_crystal_archive_typeii.
- Positive-stock DIR gammas in params_builder are marked "just eyeballed" upstream ⇒ M8 fitting expected.

## Licence correction vs spec §3/§4
Pinned SPEKTRAFILM_LICENSE.txt (Preamble v1.1, 2026-05-28): profiles & LUTs = **CC BY-SA 4.0**
(spec's "custom commercial/no-resale LUT licence" does not match this pin). Code = GPLv3.
Consequences unchanged: app GPLv3, public source if distributed, attribution
"film modeling powered by spektrafilm", About→Licences, FilmEngine interface kept.
Not legal advice; re-check licence file at every pin upgrade. Trademarks: plain descriptive
film names only (§4).

## Consequences
- Bake script drives reference **taps** (`SimulationPipeline.process(inject, collect)`) — no reimplementation of physics in bake/.
- M3 gate (§13 ΔE budget) compares: reference lut_mode end-to-end vs our table chain (spatial off) — both paths.
- DIR/grain/halation ports (M4) port `model/{couplers,diffusion,grain,develop}.py` formulas exactly; golden-tested per stage.
