# Film Camera: Brand Guidelines

Film Camera is a point-and-shoot film-simulation camera app for Android, built for **vivo X series** phones with triple-camera systems.

The brand is deliberately small: one lens mark, three colors, one custom wordmark, no text on the app icon.

---

## 1. Name

- Write it as **Film Camera** (two words, title case) in sentences, titles and store listings.
- `FILM CAMERA` in capitals only appears inside the drawn wordmark. Don't type it in capitals as body text.
- Platform line: *Android, built for vivo X series (triple camera)*.

## 2. The mark

The mark is a camera lens seen head-on.

| Part | Meaning |
|---|---|
| Ivory ring | Lens barrel |
| Teal gap | Depth of the lens |
| Gold disc | Lens glass, the "exposure" |
| Small ivory dot | Highlight on the glass, upper left |

### Versions

| File | Use it for |
|---|---|
| `logo/*/mark-tile` | App icon, store listing, avatars, anywhere the logo needs its own container |
| `logo/*/mark-on-dark` | Dark backgrounds (Film Teal, Film Ink, photos with dark areas) |
| `logo/*/mark-on-light` | Light backgrounds (Film Ivory, white, Mist) |
| `logo/*/mark-black` / `mark-white` | One-color printing, stamps, embossing, watermarks, GitHub badges |
| `logo/*/lockup-horizontal-*` | README headers, websites, slide titles |
| `logo/*/lockup-stacked-*` | Square or portrait spaces, posters, splash screens |
| `logo/*/wordmark-*` | When the mark already appears nearby |
| `logo/*/triple-lens-motif-*` | Decorative graphic for the triple-camera story (see section 5) |

`on-dark` means "for use on a dark background", not "dark logo".

### Clear space
Keep empty space around the mark equal to **one quarter of the ring's diameter** on all sides. The same rule applies to lockups, measured from the ring.

### Minimum size
- Mark: **16 px** wide on screens, **6 mm** in print.
- Wordmark: **90 px** wide on screens (the letters get too thin below that).
- Horizontal lockup: **140 px** wide. Below that, use the mark alone.

### Don't
- Don't recolor the mark outside the palette, or swap the gold for another color.
- Don't stretch, rotate, outline, add shadows or gradients.
- Don't put the ivory ring on a light background, or the teal ring on a dark one. Use the matching `on-dark` / `on-light` file.
- Don't add text to the app icon.
- Don't retype the wordmark in a font. Use the supplied files.

## 3. Color

| Name | Hex | RGB | Use |
|---|---|---|---|
| Film Teal | `#123C3A` | 18, 60, 58 | Primary. Backgrounds, app icon, text on light. |
| Film Ivory | `#F5F3EE` | 245, 243, 238 | Lens ring, text on dark, light backgrounds. |
| Exposure Gold | `#F5B93A` | 245, 185, 58 | Accent only. The lens glass; never large fills. |
| Film Ink | `#0A2523` | 10, 37, 35 | Deepest dark. Camera-island pill, dark surfaces. |
| Teal Soft | `#2B5F5B` | 43, 95, 91 | Secondary lenses, subtle UI surfaces. |
| Mist | `#DDE6E2` | 221, 230, 226 | Dividers, borders, quiet light surfaces. |

**Proportions.** About 70% Film Teal / Film Ivory, 20% Film Ink / Teal Soft / Mist, and **no more than 10% Exposure Gold**. Gold is the spark. It marks the one thing that matters on a screen.

### Contrast (WCAG)

| Pair | Ratio | Rating |
|---|---|---|
| Film Ivory on Film Teal | 10.9:1 | AAA |
| Film Teal on Film Ivory | 10.9:1 | AAA |
| Exposure Gold on Film Teal | 6.9:1 | AA |
| Exposure Gold on Film Ink | 9.1:1 | AAA |
| Film Ivory on Film Ink | 14.5:1 | AAA |
| Film Teal on Exposure Gold | 6.9:1 | AA |

Never set body text in Exposure Gold on Film Ivory. The contrast is too low.

Machine-readable versions: `colors/colors.css`, `colors/brand_colors.xml` (Android), `colors/tokens.json`.

## 4. Typography

- **Wordmark:** custom-drawn geometric capitals. Supplied as vector artwork only.
- **In the app:** use the device system font so Film Camera feels native on vivo phones.
- **Docs, site, social:** Inter or any clean geometric sans. Light-to-regular weights. Sentence case for headings.
- **Small labels:** all caps with generous letter-spacing echo the wordmark.

## 5. Triple-lens motif

The pill with three lenses stands for the triple-camera system on vivo X series phones.

- The **gold lens is always the main camera**. The other two use Teal Soft.
- Use the pill in Film Ink on dark backgrounds, and in Film Teal on light backgrounds.
- It's decoration. It never replaces the logo and never sits next to the logo at the same size.
- Don't copy any phone maker's real camera module layout, and don't add device brand logos.

## 6. GitHub usage

| Where | File |
|---|---|
| Top of the repo README | `github/banner-dark.png` and `github/banner-light.png` (see `github/README-snippet.md`) |
| Repo social preview (Settings, General, Social preview) | `github/social-preview-1280x640.png` |
| Organization or profile picture | `github/avatar-500.png` |
| Docs site / GitHub Pages favicon | `favicon/` |

GitHub's social preview must be uploaded by hand in the repository settings. It can't be set from a file in the repo.

## 7. Store listing (Google Play)

- Icon: `store/app-icon-512.png` (512 x 512, full square, Play applies the mask)
- Feature graphic: `store/feature-graphic-1024x500.png`

## 8. Voice

Short, calm, a little dry. Lead with what the photo looks like, not with specs.

Tagline ideas (pick one or write your own):
- *Point. Shoot. Develop.*
- *Film looks for your vivo X camera.*
- *Three lenses. One roll.*

## 9. Legal note

vivo and ZEISS are trademarks of their respective owners. Film Camera is an independent project unless you have an agreement saying otherwise. Don't use their logos in this brand, and keep a line like this in the README:

> Film Camera is an independent app and is not affiliated with or endorsed by vivo.
