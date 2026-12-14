# Film Camera (Android)

Point-and-shoot film camera: choose a stock, shoot RAW, get a developed
JPEG/PNG from a physical spectral film simulation. No editing UI.

Status: M0 complete (reference pinned/audited) + M1 scaffold. See `PLAN.md`
for the milestone plan and `docs/VERIFY.md` for open verifications.

Film modeling powered by **spektrafilm** (https://github.com/andreavolpato/spektrafilm),
pinned at `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`. See `CITATION.cff` upstream.

## Licence
GPLv3 (this app, per upstream derivative terms — see `docs/adr/0001…md`).
spektrafilm profiles/data assets: CC BY-SA 4.0. Film/paper names are plain
descriptive labels (trademark owners retain their marks); no logos/box art.

## Stocks (v1)
Portra 400 · Gold 200 · Fujicolor C200 · Ektar 100 · Portra 800 · Pro 400H
(negative→print) · Classic Chrome (positive scan; an "imagined film"
approximation fitted in physical params — §9) · Velvia 100 · Kodachrome 64
(positive scans). New stocks added from the pinned spektrafilm tree with
verified profile/paper pairings (see `docs/VERIFY.md`).

## Build
Standard Gradle project (AGP/Kotlin pins in `gradle/libs.versions.toml`).
Requires JDK 17+, Android SDK platform 37.1. Pure-domain tests anywhere:
`tools/run_core_tests.sh` (needs JDK + kotlinc; see script).

Desktop-only tools: `lab/reference_lab.py` (M0 goldens), `bake/bake_tables.py`
(M3 tables). Both need a desktop Python env with spektrafilm installed from
the pinned commit — they are never part of the APK runtime path.
