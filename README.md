<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/github/banner-dark.png">
    <img alt="Film Camera" src="branding/github/banner-light.png" width="100%">
  </picture>
</p>

<p align="center">
  <img alt="Platform: Android" src="https://img.shields.io/badge/platform-Android-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Built for OPPO Find X9 Ultra" src="https://img.shields.io/badge/built%20for-OPPO%20Find%20X9%20Ultra-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Four lenses" src="https://img.shields.io/badge/camera-four%20lenses-F5B93A?style=flat-square&labelColor=123C3A">
  <img alt="Latest build" src="https://img.shields.io/github/v/release/mumblemood/film-camera-oppo-x9-ultra?include_prereleases&label=latest%20build&style=flat-square&color=F5B93A&labelColor=123C3A">
  <img alt="License: GPL-3.0" src="https://img.shields.io/badge/license-GPL%203.0-F5B93A?style=flat-square&labelColor=123C3A">
</p>

<p align="center">
  <em>Point. Shoot. Develop.</em>
</p>

<p align="center">
  <a href="#what-this-fork-adds">What this fork adds</a> ·
  <a href="#before-you-shoot">Before you shoot</a> ·
  <a href="#features">Features</a> ·
  <a href="#film-stocks">Film stocks</a> ·
  <a href="#install">Install</a> ·
  <a href="#building-from-source">Build</a> ·
  <a href="#license">License</a>
</p>

**Film Camera X9** is a fork of [Film Camera](https://github.com/ngocthanhgl/film-camera) by [ngocthanhgl](https://github.com/ngocthanhgl), adapted to the **OPPO Find X9 Ultra** and its four rear lenses. The original is built for vivo X series phones with triple-camera systems.

Pick a film stock, tap the shutter, and your frame is developed from the RAW capture by a physical, spectral film simulation. There are no look-up filters and no "vintage" overlays.

The camera app, the film engine and the look of the films are the original author's work. This fork is currently based on version 1.3.50 of the original.

> This is an independent, unofficial fork. It is not affiliated with or endorsed by OPPO, Hasselblad or vivo.

## What this fork adds

- **All four lenses:** 14&nbsp;mm ultra-wide, 23&nbsp;mm main, 70&nbsp;mm tele and 230&nbsp;mm periscope tele. The original has three lens slots, so on this phone it would skip one.
- **Hasselblad teleconverter:** with the optional converter from the Find X9 Ultra photography kit on the 70&nbsp;mm lens, tap **TC** at the end of the lens selector. You shoot at 300&nbsp;mm, and the upside-down image from the converter is turned the right way up. The other lenses are locked while TC is on, because the converter can cover them.
- **Film picker with live previews:** tap the film name to see every film at once, as a grid or a list, applied to your current viewfinder image or to a test chart. The previews show colour and tone; grain and halation only appear in the developed photo.
- **A clear copy of every photo:** each shot is also saved without film, in `Pictures/FilmCamera Clear`. Hold-to-compare in the viewer uses it, so comparing works even with *Keep RAW* turned off.
- **Installs next to the original:** the fork has its own app IDs (`com.filmcamera.x9ultra`, and `com.filmcamera.x9ultra.debug` for test builds), so you can keep it and the original on one phone.
- **Its own update check:** Settings → *Check for updates* looks for new builds of this fork, not of the original.

## Device support

> [!WARNING]
> **This fork is made for the OPPO Find X9 Ultra. Every build so far is a debug build for testing.**
>
> All four lenses have been confirmed working on a real Find X9 Ultra in an early build. The teleconverter mode has not been tested with the actual converter yet.

The changes are meant to leave other phones alone: the four-lens layout is only used when a phone has both a normal tele and a periscope beyond 150&nbsp;mm, and TC only shows up with a 60–80&nbsp;mm tele. This fork is not tested on vivo phones, though. If you have one, use the [original app](https://github.com/ngocthanhgl/film-camera).

The app opens each physical lens directly through Camera2 and captures `RAW_SENSOR` frames from that sensor. Whether another phone allows this depends on its camera software.

**Requirements:** Android 8.0+ (API 26), an arm64 device, and camera permission.

## Before you shoot

> [!IMPORTANT]
> **This app shoots RAW only.** Make sure that at least one of your phone's cameras is capable of RAW capture.

> [!TIP]
> **Shoot in good light.** Film Camera physically simulates how real film behaves, so it works best with proper lighting. Sunny, bright conditions give the best results.

## Features

- **Four real lenses:** 14, 23, 70 and 230&nbsp;mm on the Find X9 Ultra (35&nbsp;mm equivalent). Each lens is opened as its own physical Camera2 session, and the labels come from each sensor's real focal length and size.
- **Eighteen film stocks, plus Portra 800 pushed one and two stops:** negatives developed onto print paper (colour negatives onto RA-4 paper; movie negatives onto Kodak Vision 2383 print film) and positive (slide) scans, simulated from measured film curves (see the table below).
- **RAW-first pipeline:** every shot starts as a full-sensor DNG. Keep it (Settings → Keep RAW) to re-develop the same frame on another stock later.
- **Real exposure compensation:** the EV chip (±2.0 EV, ⅓-stop steps) drives the camera's own AE compensation, with haptic ticks and double-tap reset.
- **Tap to focus:** a slim square outline reticle sets focus and metering at the tap point. Pinch to zoom.
- **Phone-native interface:** an immersive full-bleed viewfinder, iOS-style glass controls, and grid overlays (thirds, golden ratio, 4×4, crosshair). The film roll has a paged viewer, pinch and double-tap zoom, hold-to-compare against the version without film, and re-develop.

## Screenshots

These screenshots come from the original app on a vivo X200 Pro. This fork looks the
same apart from the additions listed above.

The camera — physical lenses (three on the X200 Pro, four on the Find X9 Ultra), EV chip, flashlight toggle (top-left) and
grid quick-switch (top-right); tap anywhere in the frame to focus there:

<p align="center">
  <img src="docs/screenshots/camera.jpg" alt="Camera viewfinder" width="300">
</p>

The roll — every frame at its true aspect ratio, VSCO-style, with a slim
film-colour bar naming the stock and the focal length it was shot at:

<p align="center">
  <img src="docs/screenshots/roll.jpg" alt="Film roll gallery" width="300">
</p>

Re-develop a kept RAW on any stock — exposure rescue, colour space, rotation
override, halation and grain amounts (the current build adds bloom and
chromatic aberration sliders below grain):

<p align="center">
  <img src="docs/screenshots/redevelop.jpg" alt="Re-develop panel" width="300">
</p>

One frame, two ways to see it — developed on Kodak Gold 200, and the plain
neutral RAW render that hold-to-compare flips to in the viewer:

<table>
  <tr>
    <td><img src="docs/screenshots/developed-gold200.jpg" alt="Photo developed on Kodak Gold 200" width="100%"></td>
    <td><img src="docs/screenshots/neutral-raw.jpg" alt="Neutral RAW render of the same frame" width="100%"></td>
  </tr>
  <tr>
    <td align="center"><em>Kodak Gold 200 — developed from RAW</em></td>
    <td align="center"><em>Neutral RAW render</em></td>
  </tr>
</table>

## Demo photos

Real frames from the original project, shot on a vivo X200 Pro:

<table>
  <tr>
    <td><img src="docs/screenshots/c200-spektra.jpg" alt="Fuji C200 developed with Spektra" width="100%"></td>
    <td><img src="docs/screenshots/classic-chrome-digital.jpg" alt="Classic Chrome developed with Digital" width="100%"></td>
  </tr>
  <tr>
    <td align="center"><em>Fuji C200 — Spektra</em></td>
    <td align="center"><em>Classic Chrome — Digital</em></td>
  </tr>
</table>

## Film stocks

| Stock | Film profile | Type |
|---|---|---|
| Portra 400 | Kodak Portra 400 | Negative → print |
| Gold 200 | Kodak Gold 200 | Negative → print |
| Fuji C200 | Fujifilm C200 | Negative → print |
| Ektar 100 | Kodak Ektar 100 | Negative → print |
| Portra 800 (also +1 and +2) | Kodak Portra 800 | Negative → print |
| Pro 400H | Fujifilm Pro 400H | Negative → print |
| Provia 100F | Fujifilm Provia 100F | Positive scan |
| Velvia 100 | Fujifilm Velvia 100 | Positive scan |
| Kodachrome 64 | Kodak Kodachrome 64 | Positive scan |
| Portra 160 | Kodak Portra 160 | Negative → print |
| X-Tra 400 | Fujifilm X-Tra 400 | Negative → print |
| Ultramax 400 | Kodak Ultramax 400 | Negative → print |
| Ektachrome 100 | Kodak Ektachrome 100 | Positive scan |
| Vision3 50D | Kodak Vision3 50D | Cine negative → 2383 print film |
| Vision3 250D | Kodak Vision3 250D | Cine negative → 2383 print film |
| Vision3 200T | Kodak Vision3 200T | Cine negative → 2383 print film |
| Vision3 500T | Kodak Vision3 500T | Cine negative → 2383 print film |
| Verita 200D | Kodak Verita 200D | Cine negative → 2383 print film |

These are the films of the default *Spektra* engine. Settings → Engine also offers *Digital*, which currently has one look, Classic Chrome.

Film and paper names are plain descriptive labels. Their trademarks belong to their respective owners. No logos or box art are used.

## How it works

1. **Capture:** Camera2 opens the selected physical lens and records a `RAW_SENSOR` frame as a DNG (full sensor, never cropped, with orientation taken from the motion sensor).
2. **Develop:** a native C++ engine reads the DNG (white balance, demosaic, color matrix). It then runs the film chain: layer curves and LUTs, halation, DIR effects, and grain, followed by print-paper or positive-scan rendering.
3. **Save:** the result is written as a JPEG (quality 95) with built-in EXIF data (capture time, film, lens, focal length, exposure compensation) to `DCIM/FilmCamera`, and the copy without film to `Pictures/FilmCamera Clear`. Developing runs in the background, in shot order, so the shutter is never blocked.

The film tables are baked offline from the [spektrafilm](https://github.com/andreavolpato/spektrafilm) reference, pinned at `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`. CI validates them against the reference with a ΔE gate before they are allowed into a build.

The core film and paper responses are factorized film physics, validated pointwise against the pinned reference. Runtime exposure placement, grain/scan defaults and the scanner-mode finish are additional calibrated stages and are **not** covered by that bake-time ΔE gate. Real-film scans supplied during development are look references (unknown stock/process), not matched ground truth; exact reproduction of an unknown film and scanner is not claimed.

## Install

There is no signed release of this fork yet, only debug builds. They are published automatically as pre-releases named `debug-<number>`.

1. Open the [releases page](https://github.com/mumblemood/film-camera-oppo-x9-ultra/releases) and take the build with the highest number. Download `app-arm64-v8a-debug.apk`.
2. Sideload it on your phone (allow installs from your browser or file manager).
3. Open the app, read the one-time introduction, and allow camera access when asked.

To update, install a newer test build over the old one. Your settings and photos stay.

Builds after `debug-26` are called **Film Camera X9 Test** on the home screen and are a separate app with their own data. They do not replace `debug-26` or older, which appear as "Film Camera", the same name as the original. Keep an old build installed if you want to carry its photos and settings over: the planned signed release, **Film Camera X9**, is designed to install over builds up to `debug-26` on Android 9 and later. Uninstalling an old build deletes its kept RAW files and settings.

Photos are saved to `DCIM/FilmCamera`. If you enable *Keep RAW* in Settings, the DNG stays on your device, so you can re-develop any photo on another stock from the viewer.

## Building from source

**Requirements:** JDK 17+, and the Android SDK with `platforms;android-37.1`, `build-tools;37.0.0`, and `cmake;3.22.1` (see `.github/workflows/ci.yml`).

The film packs are generated artifacts. CI bakes them from the pinned spektrafilm reference (`bake/bake_tables.py`, then `bake/validate.py`) before compiling. To build locally, replicate the bake step from `.github/workflows/ci.yml`, then run:

```bash
./gradlew assembleDebug
```

If you don't want to build locally, run the **CI** workflow from the Actions tab. It publishes the finished debug APK as a pre-release. Every push to `master` does the same.

<details>
<summary><strong>Python packages needed for the bake step</strong></summary>

<br>

- `numpy`
- `scipy`
- `colour-science`
- `scikit-image`
- `matplotlib`
- `opt-einsum`
- `numba`
- `OpenImageIO`
- `exiv2`
- `Pillow`
- `rawpy`
- `lensfunpy`
- a checkout of spektrafilm at the pinned commit

</details>

Debug builds are signed with the fixed test key in `app/debug.keystore`, so they install over each other. Signed releases of this fork are made by hand with the **Release X9 (signed)** workflow; see [docs/RELEASE-X9.md](docs/RELEASE-X9.md). `release.yml` belongs to the original project and is not used here. **Never commit a release keystore.**

Pure-Kotlin domain tests (no Android SDK needed):

```bash
bash tools/run_core_tests.sh
```

## Updates from the original

`.github/workflows/sync-upstream.yml` looks once a day for a new stable version of the original and merges it into `master`. Beta versions are skipped. If a version can't be merged automatically, the workflow opens an issue so it can be merged by hand (this needs Issues to be turned on in the repository settings).

Fork changes live in their own files where possible, to keep these merges simple. The main ones are `LensRoles.kt`, `Teleconverter.kt` and `ForkBuild.kt` in `domain/`, `FilmPicker.kt` in `ui/camera/`, `FilmPreviewLut.kt` in `engine/`, `ClearCopy.kt` in `work/`, and `preview.cpp` in the native engine.

## Project layout

Kotlin sources live in `app/src/main/java/com/filmcamera/`:

| Path | Purpose |
|---|---|
| `capture/` | Camera2 per-lens controller, DNG capture |
| `domain/` | Film stocks, exposure and orientation math (pure Kotlin) |
| `ui/` | Camera, roll, viewer, settings, onboarding |
| `work/` | Background develop queue, JPEG and MediaStore saving |

Other top-level folders:

| Path | Purpose |
|---|---|
| `app/src/main/cpp/` | Native film engine and DNG develop |
| `bake/` | Offline film-table bake and ΔE validation (CI) |
| `docs/` | Spec, verification notes, ADRs |
| `branding/` | Logos, banners, colors, store graphics |

Background and design history live in `PLAN.md`, `docs/VERIFY.md`, and `docs/adr/`.

## License

Like the [original](https://github.com/ngocthanhgl/film-camera), this fork is licensed under the **GNU GPL v3** (see `LICENSE` and `NOTICE`).

Film simulation is powered by [spektrafilm](https://github.com/andreavolpato/spektrafilm), pinned at `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc` (see the upstream `CITATION.cff`). Its code is GPLv3 and its film profiles and data are CC BY-SA 4.0.

Icons in the app are from [Lucide](https://lucide.dev) (ISC License), vendored as vector drawables. Brand artwork in `branding/` comes from the original project.

> OPPO, Hasselblad, vivo and ZEISS are trademarks of their respective owners. This fork is not affiliated with or endorsed by any of them.
