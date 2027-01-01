# Releasing Film Camera X9

How signed releases of this fork are made. (`release.yml` belongs to the original project and is not used here.)

## Publish a release

1. GitHub > Actions > **Release X9 (signed)** > **Run workflow** > branch `master`.
2. The workflow builds, signs and publishes `x9-<upstream version>.<n>`, for example `x9-1.3.50.1`. `n` counts up by itself and starts again at 1 for each upstream version.

Releases are always started by hand. The daily upstream sync only publishes a new test build (`debug-<n>`).

## One-time setup

Add one repository secret under Settings > Secrets and variables > Actions:

- Name: `RELEASE_KEY_PASSWORD`
- Value: a random password of at least 24 characters (letters and digits), created and kept in a password manager

The first run creates the signing key, encrypts it with this password and stores it in a **draft** release named "Signing key - do not publish or delete". Drafts are visible only to people with write access to the repository.

**Backup:** after the first run, download `film-camera-x9-signing-key.p12` from that draft and keep it somewhere private. The file and the password together are the signing key. Without them, installed apps can never be updated again, only uninstalled and replaced.

**Restore:** create a draft release with the tag `signing-key` and attach the file under the same name. The workflow refuses to create a second key once a release exists.

## Updating from the older debug builds

Builds up to `debug-26` have the package id `com.filmcamera.x9ultra` and are signed with the public debug key in this repository. Releases keep that package id and carry a signing lineage (APK signature scheme v3) from the debug key to the release key, so on Android 9 and later a release installs over those builds and keeps photos, RAW files and settings. The old key cannot be used to replace an installed release.

Uninstalling instead would delete the app's private data (RAW originals, settings, imported looks). JPEGs in `DCIM/FilmCamera` would stay on the phone, but the Roll would no longer list them.

## Test builds

Later test builds are a separate app, "Film Camera X9 Test" (`com.filmcamera.x9ultra.debug`), installed next to the release with their own data. The in-app update check compares releases with releases and test builds with test builds.
