# Film Camera — Super Detailed Build Plan

Base spec: `docs/film_camera_android_spec.md` (v1.1, 2026-12-13). This plan
implements it section by section. Where the spec and the pinned reference
disagree, the reference wins and it is recorded in `docs/VERIFY.md`.

## 0. Operating rules (spec §0) — binding

1. Do not invent film physics. Port spektrafilm math exactly. Reference pinned:
   `andreavolpato/spektrafilm@3bb2c2d2801ff68b92019cf1dbcbb133d60832bc` (2026-06-07, v0.3.4 tree). Every upgrade = new ADR + re-bake + re-run §13 tests.
2. No look-LUT as final path. Baked tables only as exact factorization of pointwise physics (§8.2), validated vs reference. Sole exception: small documented scan-stage correction for Classic Chrome (§9).
3. Every engine stage has a golden test vs reference (§13) before it ships.
4. Pin reference commit + data-pack hash; record pack hash in output XMP (§10).
5. UI follows spec §11. New screens/controls require updating §11 first.

## 1. Product (spec §1)

Point-and-shoot. Pick stock before shooting. Shutter → RAW → background
develop → final JPEG (opt. 16-bit PNG). No editing, no film sliders (dev menu only).

v1 stocks: Portra 400, Gold 200, Fuji C200 (Path N), Classic Chrome (Path P).

Hard reqs: R1 physical sim, R2 RAW-in/no OEM JPEG dependence, R3 no user
editing needed, R4 exposure-dependent behaviour (crushed shadows/grain when
under, shoulder roll-off / honest clipping when over), R5 off-shutter-path
background processing surviving backgrounding.

Non-goals v1: video, B&W, front camera, pro/manual UI, Quad-Bayer full-res.

## 2. Architecture (spec §5) — as built

Modules in `app/src/main/java/com/filmcamera/`:
`domain/` (pure Kotlin, no Android imports — unit-testable on desktop/JVM),
`engine/` (FilmEngine interface, licence-swappable §4.3), `capture/`
(CameraX 1.7, DNG contract), `work/` (WorkManager develop queue, §11.5),
`ui/` (S1–S6, §11.4), `app/src/main/cpp/` (native engine v1: C++/NEON;
v2 Vulkan). `bake/` + `lab/` are desktop-only Python (never ship runtime).

Flow: CameraX RAW → DNG (app-private, kept by default) → WorkManager job →
DEVELOP (levels→shading→hot px→WB as-shot→demosaic→denoise→XYZ D50→ProPhoto
→×2^bias×K_device→crop 3:2) → FILM ENGINE (S1…S8 / S8′) → ENCODE
(sRGB/P3 JPEG q≥95 4:4:4+dither or 16-bit PNG, EXIF+XMP, MediaStore).

Reference topology (verified in `runtime/pipeline.py`, pinned commit):
`rgb_in → preprocess(autoexposure, crop/rescale) → filming.expose →
filming.develop → [scan_film: scanning.scan] | [printing.expose →
printing.develop → scanning.scan]`. Taps `log_e_film, cmy_film,
log_e_print, cmy_print` are the factorization boundaries.

## 3. VERIFY resolutions (M0, see docs/VERIFY.md + ADR-001)

- Profile IDs verified in pinned tree (`src/spektrafilm/data/profiles/*.json` flat dir):
  films `kodak_portra_400`, `kodak_gold_200`, `fujifilm_c200`,
  `fujifilm_provia_100f` (positive), `kodak_kodachrome_64` (positive);
  papers `kodak_portra_endura`, `kodak_endura_premier`,
  `fujifilm_crystal_archive_typeii`.
- Upstream `spektrafilm-lut --topology 3lut` already implements spec §8.2's split:
  L1 rgb→log_e_film (halation injected here in linear), L2 log_e_film→cmy_film
  (grain here; `d_min≈−0.2` headroom below base+fog), L3 cmy_film→rgb_out
  (enlarger+paper+scan collapsed). We adopt its wires, but split L2/L3
  further (DIR spatial, paper curves) per §8.2/§8.3 — see ADR-001.
- CameraX 1.7.0 real API (developer.android.com/media/camera/camerax/compose):
  `Preview.setSurfaceProvider` → `StateFlow<SurfaceRequest?>` in ViewModel,
  `ProcessCameraProvider.awaitInstance`, `bindToLifecycle(..., SessionConfig(preview, imageCapture))`,
  `CameraXViewfinder(isTapToFocusEnabled, isPinchToZoomEnabled, onStreamStateChanged…)`.
  Spec §6.1 sketch is superseded by this.
- Versions verified 2026-12-13: camera 1.7.0, lifecycle 2.11.1, work 2.12.0,
  room 2.8.5, compose 1.13.1, material3 1.5.0. Compose BOM pinned per spec §11.2
  (2026.11.01); AGP/Kotlin pins marked VERIFY at first desktop build (no SDK here).
- Licence correction: pinned `SPEKTRAFILM_LICENSE.txt` puts profiles/LUTs under
  CC BY-SA 4.0 (spec §3's "custom LUT licence" is stale for this pin). Code GPLv3.
  Both recorded in ADR-001. App ships GPLv3 + About→Licences (§4).

## 4. Milestones (spec §14 expanded) + status

### M0 — Reference lab [DONE except on-device goldens]
- [x] Clone + pin spektrafilm; read `runtime/{pipeline,topology,process,params_builder}.py`, `runtime/stages/{filming,printing,scanning}.py`, `model/develop.py`, `runtime/services/color_reference.py`, lut-creator topology.
- [x] Verify all profile/paper IDs + types + halation presets (Portra `strong` 0.015 vs Gold/C200 `weak` 0.08 ⇒ ~5.3×, spec §9 ✓).
- [x] ADR-001 factorization design (below), VERIFY.md.
- [ ] Owner/target-phone DNGs (grey card, chart, ramp, scenes) → desktop reference outputs = goldens. **Blocked: needs hardware.** Script ready: `lab/reference_lab.py`.
- Exit: goldens saved + look sign-off. **Status: PARTIAL — code-side done, hardware goldens pending.**

### M1 — Camera skeleton + RAW capture [CODE DONE, device test pending]
- Gradle/Compose/M3/CameraX1.7/WorkManager/Room scaffold; GPLv3; S1 layout +
  frame-fit (`FrameFit.kt`, §11.4: `frameH=min(W·1.5, availH−200dp)`),
  carousel/haptics hooks, shutter, built-in tap-focus/pinch, RAW gate→S6
  (no JPEG fallback), main-camera binned RAW default, AE bias −0.7EV
  (`Exposure.kt`), lens-shading map request, DNG to app-private storage.
- Exit: DNG opens in darktable. **Pending device run (no SDK/device in build env).**

### M2 — Develop stage CPU [ENGINEERED, golden compare pending]
Order §7 in `develop` (native; Kotlin orchestration in `work/`):
levels(dynamic) → shading → hot px → WB as-shot → LibRaw DHT/AAHD demosaic
(licence check) → noise-profile denoise (chroma hard/luma gentle, no sharpen)
→ ForwardMatrix XYZ D50 → ProPhoto → ×2^(+bias)×K_device → crop 3:2/36mm.
Exit: matches darktable/LibRaw linear export within tolerance on M0 goldens.

### M3 — Engine v0 pointwise [GATE]
Bake offline (`bake/bake_tables.py`) from pinned reference via taps, lut-mode
equivalent (spatial/stochastic off, auto-exposure off, print-comp off,
halation boost off, scanner B/W corrections **off in tables**) then:
Mobile chain:
`LUT-A (RGB→linear layer raw... see ADR-001 split)` → halation (M4) →
log10 → 1D D-logH → DIR (M4) → grain (M4) → `LUT-B (cmy→print logE, N only)`
→ 1D paper curves → `LUT-C/C′ (cmy→RGB)`; scalars outside tables:
film_ev, print exposure/comp, B/W m/q corrections (stock-constant scalars,
verified in `color_reference.py` — factorizable), highlight boost (frame-max
dependent ⇒ runtime pre-pass, never baked).
Exit: ±4EV, 10⁵ colours, both paths: mean ΔE00≤1.0, p95≤2.5 vs reference
(spatial off). Miss ⇒ bigger cube → Plan B per-pixel spectral GPU (vkdt-style).

### M4 — Spatial [port exactly, §8.3]
Halation/scatter (linear, `sigma_px=sigma_mm·W/36`, pyramid/separable),
DIR couplers (short spread + long tail — do not skip), grain (reference
sublayer model; density-dependent; film-mm units; cmy_film injection with
negative headroom), scanner blur/unsharp, glare (print path only).
Tiling 1024², overlap ≥3σmax. Exit: §13 spatial/grain/halation tests.

### M5 — Presets + queue + encode
Ship per-film defaults (§8.1; Path N auto-print-exposure ON; Path P
grain via granularity). WorkManager foreground job, serial, truthful stage
labels (§11.5), proof thumbnail + real-progress ring, background notification,
Retry-on-failure (DNG never lost). Encode JPEG q≥95 4:4:4 + blue-noise dither
(libjpeg-turbo if OEM subsamples), opt. 16-bit PNG, EXIF+XMP (stock, paper,
engine ver, pack hash), MediaStore, keep-DNG default.
Exit: 4 stocks end-to-end; median ≤8s/p95 ≤20s @12MP flagship; peak ≤1.5GB.

### M6 — Roll/Viewer/Settings/system states/a11y (§11.4–11.9)
S3 roll (film+session groups, 6h rule), S4 viewer (1:1, Compare=neutral
develop, Re-develop-as from kept DNG), S2 sheets, S5 settings + hidden dev
menu (version×7), S6 onboarding/permissions/RAW/storage/thermal.
Exit: §11.9 checklist + §11.8 budgets on ≥2 flagships.

### M7 — Multi-frame, then bracketing (post-v1)
Burst same-exposure merge (Bayer/linear), then bracketed HDR merge. No ghosting.

### M8 — Calibration + Classic Chrome fit
K_device per model (grey card→0.18); DNG matrix daylight+tungsten check.
Chrome: fit Provia 100F **and** Kodachrome 64 vs Fuji X RAW+JPEG (neutral,
fixed WB), ≤8 physical params, train/held-out ΔE report; only if unreachable,
one documented scan-stage correction in LUT-C′ (spec §9). Positives' reference
DIR gammas are "eyeballed" upstream — expect fitting work.

## 5. Testing (§13) — every stage gated

Pointwise ΔE (above) · neutral ramp 21 steps −5…+5EV vs datasheet · colour
chart ordering · exposure series (grain↑ under; shoulder over; Chrome clips
honestly) · grain RMS ±10% of ref, resolution-independent · halation Gold≈5×
Portra · Chrome held-out ΔE ±correction · perf §12 · UI §11.9.
Desktop runs same DNGs through reference + Android engine (DNG contract §5).
Pure-Kotlin core tests run on JVM anywhere: `tools/run_core_tests.sh`.

## 6. Risks (§15) — unchanged, plus

Not identical to real film (datasheet model) · Chrome is invented ·
Fuji data weakest · OEM RAW impurity (per-device VERIFY) · upstream churn
(pin + re-bake) · GPLv3 · preview≠final (say so in UI) · **this build env has
no Android SDK/aarch64 aapt2 and no target device: APK build + on-device
goldens are desktop/hardware steps, tracked in VERIFY.md.**

## 7. Sequence

M0(hardware goldens) ‖ M1 → M2 → M3-gate → M4 → M5 → M6; M8 data collection
starts at M0; M7 after M5. Stop-and-ask: M3 gate miss, licence conflict,
Chrome correction beyond §9 allowance.
