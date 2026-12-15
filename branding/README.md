# Film Camera: Brand Pack

Everything needed to brand the **Film Camera** repository and Android app: logos, GitHub graphics, store graphics, colors and the approved Android launcher icon.

Open `brand-overview.png` for a one-glance preview. Read `BRAND.md` for the rules.

```
branding/
  BRAND.md                      guidelines
  brand-overview.png            preview of the whole system
  logo/svg/  logo/png/          mark, wordmark, lockups, triple-lens motif
  github/                       banner (dark + light), social preview, avatar, README snippet
  store/                        Play Store icon + feature graphic
  favicon/                      favicon.ico / .svg, PNGs, apple-touch-icon
  colors/                       css, android xml, json tokens, palette.png
  android/res/                  launcher icon resources (drop-in)
  android/cross-platform/       1024px PNGs for Expo / Flutter
```

---

## Instructions for the coding agent

Do not redraw, recolor, stretch or re-type any artwork. Use the files as they are.

### 1. Place the folder
Put this `branding/` folder at the **root of the repository**.

### 2. Repo README header
Open `branding/github/README-snippet.md` and paste its contents at the very top of the repository `README.md`.

### 3. Things only the repo owner can do (tell them, don't try to automate)
- Settings, General, Social preview: upload `branding/github/social-preview-1280x640.png`.
- Organization or profile picture: upload `branding/github/avatar-500.png`.

### 4. Android app name
Set the app name to **Film Camera**:

```xml
<!-- res/values/strings.xml -->
<string name="app_name">Film Camera</string>
```

Make sure `<application android:label="@string/app_name" ...>` in `AndroidManifest.xml` uses it.

### 5. Android launcher icon
1. Find the app's `res` folder (usually `app/src/main/res`; Flutter and React Native use `android/app/src/main/res`).
2. Delete every existing launcher icon resource, in any extension (`.png`, `.webp`, `.xml`), to avoid duplicate-resource build errors:
   - `mipmap-*/ic_launcher*` and `mipmap-*/ic_launcher_round*`
   - `mipmap-*/ic_launcher_foreground*` and `mipmap-*/ic_launcher_background*`
   - `drawable*/ic_launcher_foreground*` and `drawable*/ic_launcher_background*`
   - `values*/ic_launcher_background*`
3. Copy the contents of `branding/android/res/` into the app's `res/` and merge.
4. Check the manifest has `android:icon="@mipmap/ic_launcher"` and `android:roundIcon="@mipmap/ic_launcher_round"`.
5. Expo / Flutter: use the PNGs in `branding/android/cross-platform/` instead. Background color is `#123C3A`.

`branding/android/res/values/brand_colors.xml` adds the brand colors (`film_teal`, `film_ivory`, `exposure_gold`, ...) for use in app themes.

### 6. Docs site (optional)
If the repo has a GitHub Pages or docs site, add `branding/favicon/favicon.ico` and `favicon.svg` as its favicons.

### 7. Verify
Build the app. Confirm the launcher icon and the name "Film Camera" on a device, and that Themed icons (Android 13+) show the monochrome lens.
