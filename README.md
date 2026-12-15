<!-- Film Camera README header. Paste at the very top of the repository README.md -->
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/github/banner-dark.png">
    <img alt="Film Camera" src="branding/github/banner-light.png" width="100%">
  </picture>
</p>

<p align="center">
  <img alt="Platform: Android" src="https://img.shields.io/badge/platform-Android-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Built for vivo X series" src="https://img.shields.io/badge/built%20for-vivo%20X%20series-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Triple camera" src="https://img.shields.io/badge/camera-triple%20system-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Latest release" src="https://img.shields.io/github/v/release/ngocthanhgl/film-camera?style=flat-square&color=F5B93A&labelColor=123C3A">
  <img alt="License: GPL-3.0" src="https://img.shields.io/badge/license-GPL%203.0-F5B93A?style=flat-square&labelColor=123C3A">
</p>

**Film Camera** is a point-and-shoot film-simulation camera app for Android, built for vivo X series phones with triple-camera systems.

> Film Camera is an independent app and is not affiliated with or endorsed by vivo.

*Point. Shoot. Develop.*

Pick a film stock, tap the shutter, and the frame is developed from your RAW
capture by a physical spectral film simulation — no look-up filters, no
"vintage" overlay. Three real lenses. One roll.

## Device support — please read

> **Film Camera is built and tested on the vivo X200 Pro. It is not
> guaranteed to work on other phones.**
>
> The app opens each physical lens directly through Camera2 and captures
> `RAW_SENSOR` frames from that sensor. Whether a phone allows this depends
> on its camera HAL, so behaviour on other devices varies.
>
> Other vivo X series phones with the same triple-camera setup *may* work —
> they are untested. If you try one, test results and logs are welcome, but
> please treat it as experimental.

Requirements: Android 8.0+ (API 26), arm64 device, camera permission.

## Features

- **Three real lenses** — 15&nbsp;mm ultra-wide, 23&nbsp;mm main and 85&nbsp;mm
  tele (35&nbsp;mm-equivalent), each opened as its own physical Camera2
  session. Labels come from each sensor's real focal length and size.
- **Nine film stocks** — negatives developed onto print paper and positive
  (slide) scans, simulated from measured film curves (see table below).
- **RAW-first pipeline** — every shot starts as a full-sensor DNG. Keep it
  (Settings → Keep RAW) to re-develop the same frame on another stock later.
- **Real exposure compensation** — the EV chip (±2.0 EV, ⅓-stop steps) drives
  the camera's own AE compensation, with haptic ticks and double-tap reset.
- **Tap to focus** — a corner-bracket reticle with focus/metering at the tap
  point, plus pinch zoom.
- **Phone-native chrome** — immersive full-bleed viewfinder, iOS-style glass
  controls, grid overlays (thirds, golden, 4×4, crosshair), and a film roll
  with paged viewer, pinch/double-tap zoom, hold-to-compare against the
  neutral RAW render, and re-develop.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/logo/png/triple-lens-motif-on-dark.png">
    <img alt="Triple-lens motif — the gold lens is always the main camera" src="branding/logo/png/triple-lens-motif-on-light.png" width="340">
  </picture>
</p>

## Film stocks

| Stock | Film profile | Type |
|---|---|---|
| Portra 400 | Kodak Portra 400 | Negative → print |
| Gold 200 | Kodak Gold 200 | Negative → print |
| Fuji C200 | Fujifilm C200 | Negative → print |
| Ektar 100 | Kodak Ektar 100 | Negative → print |
| Portra 800 | Kodak Portra 800 | Negative → print |
| Pro 400H | Fujifilm Pro 400H | Negative → print |
| Classic Chrome | Fujifilm Provia 100F (profile) | Positive scan |
| Velvia 100 | Fujifilm Velvia 100 | Positive scan |
| Kodachrome 64 | Kodak Kodachrome 64 | Positive scan |

Film and paper names are plain descriptive labels; their trademarks belong
to their respective owners. No logos or box art are used.

## How it works

1. **Capture** — Camera2 opens the selected physical lens and records a
   `RAW_SENSOR` frame as DNG (full sensor, never cropped; orientation from
   the motion sensor).
2. **Develop** — a native C++ engine reads the DNG (white balance, demosaic,
   colour matrix), then runs the film chain: layer curves/LUTs, halation,
   DIR effects and grain, followed by print-paper or positive-scan rendering.
3. **Save** — the result is written as a JPEG (quality 95) with built-in EXIF
   (capture time, film, lens, focal length, exposure compensation) to
   `DCIM/FilmCamera`. Developing runs in the background, in shot order, so
   the shutter is never blocked.

The film tables are baked offline from the
[spektrafilm](https://github.com/andreavolpato/spektrafilm) reference,
pinned at `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`, and validated in CI
against the reference with a ΔE gate before they are allowed into a build.
Nothing about the look is hand-tuned per photo — it is film physics,
factorised for a phone.

## Install

1. Download the arm64 APK from the [latest release](https://github.com/ngocthanhgl/film-camera/releases/latest)
   (`FilmCamera-<version>-arm64-v8a.apk`).
2. Sideload it on your phone (allow installs from your browser/files app).
3. Open Film Camera, read the one-time introduction, and allow camera
   access when asked.

Photos land in `DCIM/FilmCamera`. If you enable *Keep RAW* in Settings, the
DNG is kept on-device so any photo can be re-developed on another stock from
the viewer.

## Building from source

Requirements: JDK 17+, Android SDK with `platforms;android-37.1`,
`build-tools;37.0.0` and `cmake;3.22.1` (see `.github/workflows/ci.yml`).

The film packs are generated artifacts: CI bakes them from the pinned
spektrafilm reference (`bake/bake_tables.py`, then `bake/validate.py`)
before compiling. To build locally, replicate the bake step from
`.github/workflows/ci.yml` (Python with `numpy`, `scipy`, `colour-science`,
`scikit-image`, `matplotlib`, `opt-einsum`, `numba`, `OpenImageIO`, `exiv2`,
`Pillow`, `rawpy`, `lensfunpy`, plus a checkout of spektrafilm at the pinned
commit), then:

```bash
./gradlew assembleDebug
```

Release builds are signed with a keystore described by `keystore.properties`
at the repo root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`);
CI injects it from GitHub Actions secrets. Never commit signing material.

Pure-Kotlin domain tests (no Android SDK needed):

```bash
bash tools/run_core_tests.sh
```

## Project layout

```text
app/src/main/java/com/filmcamera/
  capture/   Camera2 per-lens controller, DNG capture
  domain/    film stocks, exposure/orientation math (pure Kotlin)
  ui/        camera, roll, viewer, settings, onboarding
  work/      background develop queue, JPEG/MediaStore saving
app/src/main/cpp/   native film engine + DNG develop
bake/               offline film-table bake + ΔE validation (CI)
docs/               spec, verification notes, ADRs
branding/           logos, banners, colours, store graphics
```

Background and design history lives in `PLAN.md`, `docs/VERIFY.md` and
`docs/adr/`.

## License

The app is licensed under the **GNU GPL v3** (see `LICENSE`).

Film simulation is powered by
[spektrafilm](https://github.com/andreavolpato/spektrafilm), pinned at
`3bb2c2d2801ff68b92019cf1dbcbb133d60832bc` (see upstream `CITATION.cff`):
its code is GPLv3 and its film profiles/data are CC BY-SA 4.0. Icons in the
app are from [Lucide](https://lucide.dev) (ISC License), vendored as vector
drawables. Brand artwork in `branding/` is provided for this project.

> Film Camera is an independent app and is not affiliated with or endorsed
> by vivo or ZEISS. vivo and ZEISS are trademarks of their respective owners.
