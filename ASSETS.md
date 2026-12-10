# Assets

Every file shipped in the app that is not code (icons, images, fonts, map styles, sounds), with its source and licence.
Allowed: original work, CC0, CC BY (with attribution shown in the app), OFL for fonts, Apache-2.0 (e.g. Material Symbols).

| File | What it is | Source | Licence | Attribution needed |
| --- | --- | --- | --- | --- |
| `app/src/main/res/drawable/ic_launcher_foreground.xml`, `mipmap-anydpi/ic_launcher.xml` | Placeholder launcher icon (winding route on orange) | Original artwork, drawn as a vector for this app | GPL-3.0 (same as the app) | No |

## Remote content (not bundled, but shown in the app)

| What | Source | Licence / terms | Attribution shown |
| --- | --- | --- | --- |
| Map data | OpenStreetMap | ODbL | "© OpenStreetMap contributors", always visible on the map |
| Map tiles and "liberty" style (loaded from `tiles.openfreemap.org`, not bundled) | OpenFreeMap public instance; style forked from OSM Liberty / OSM Bright | [OpenFreeMap ToS](https://openfreemap.org/tos/); style code BSD, design CC BY 4.0 (OpenMapTiles) and CC BY 3.0 (OSM Bright) per [osm-liberty LICENSE](https://github.com/maputnik/osm-liberty/blob/gh-pages/LICENSE.md) | "© OpenMapTiles", "© OpenStreetMap contributors" and "OpenFreeMap", drawn by the app in the map corner (the style JSON has no attribution) |
| `tracking/src/main/res/drawable/ic_stat_run.xml` | Notification icon (route mark, monochrome) | Original artwork, drawn as a vector for this app | GPL-3.0 (same as the app) | No |
| Dark map style "dark" (loaded from `tiles.openfreemap.org`, used when the phone is in dark mode) | OpenFreeMap; unmodified fork of OpenMapTiles Dark Matter, derived from CartoDB Basemaps | Code BSD-3-Clause; design CC BY 4.0, derived from CartoDB Basemaps (CC BY 3.0), per [styles/dark/LICENSE.md](https://github.com/hyperknot/openfreemap-styles/blob/main/styles/dark/LICENSE.md) | Same map-corner credits as liberty. The app changes some colours at runtime for contrast (`DarkStyleTweaks`), which CC BY allows with the credit kept; the licences screen should mention the change. The design credit (Stamen, Paul Norman, CartoDB) "should be reasonably accessible": on the About screen, with a note that the app changes some colours |
| Map glyphs (fonts) and sprites (icons) | OpenFreeMap: Noto Sans; Maki icons | OFL-1.1; CC0-1.0 | Not required; named on the About screen anyway |
| Offline map areas | The same OpenFreeMap tiles, style, glyphs and sprites, saved on the phone by MapLibre after a user-started download; never bundled in the APK | As above; OpenFreeMap ToS allows offline downloads up to 50 MB each | Same map-corner credits; nothing extra |
| Built-in offline fallback style (`map/StyleFallback.kt`) | A one-layer plain background written in code | GPL-3.0 (app code) | No |

Beep signals are generated in code; the app ships no audio files.

Badge medals are drawn in code (`gamification/BadgeUi.kt`: a circle with a short text symbol such as "5K" or "×10"); the app ships no badge images.

## Repository files (not in the app)

| File | What it is | Source | Licence |
| --- | --- | --- | --- |
| `fastlane/metadata/android/en-US/images/icon.png` | 512 px store icon | Rendered from the app's own launcher vector (`rsvg-convert`) | GPL-3.0 (same as the app) |
| `fastlane/metadata/android/en-US/images/phoneScreenshots/1.png`, `2.png`, `3.png`, `6.png`, `7.png` | The five store screenshots, also shown in the README | Taken from the app in the emulator (27 Nov 2026) with generated test runs and simulated sensors; status bar in Android's demo mode | App UI GPL-3.0; the map parts show OpenStreetMap data and OpenFreeMap/OpenMapTiles styles with their credits visible in each image |

