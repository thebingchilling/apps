# Nowbar plan

The design decisions behind the widget. The [README](README.md) covers building and using it.

## Principles

- **Minimal:** a widget and its settings, nothing else. No launcher icon, no app screen.
  Settings open from the widget's long-press menu.
- **Readable at a glance:** a clear visual hierarchy, transparent on the wallpaper.
- **Cheap:** the clocks never wake the app. Weather follows you while travelling without GPS
  or polling.

## Layout

There are two columns, like At a Glance. Each right-hand item shares a baseline with the left-hand
item on the same row.

```
┌────────────────────────────────────────────────────────────────┐
│  14:32                                                  ☁ 7°   │
│  Tue, 15 Dec  ⌂ 09:32 Tue  New York       Headingley, Leeds    │
└────────────────────────────────────────────────────────────────┘
```

Only one-row sizes exist: 4×1, and wider (5×1 and up). The widget can't be made taller.

### Visual hierarchy

| Level | Element | Size | Weight | Opacity |
|---|---|---|---|---|
| 1 | Time | T | Light 300, opsz 72 | 100% |
| 2 | Temperature and icon | 0.7T | Regular 400, opsz 48 | 100% |
| 3 | Date, place, condition | 0.32T (min 11sp) | Medium 500, opsz 14 | 80% |
| 4 | Home time and label | 0.28T (min 11sp) | Medium 500, opsz 14 | 70% |

- Everything is Google Sans Flex (variable, bundled under the OFL, `OFL-GoogleSansFlex.txt`).
  Each level sets its own weight and optical size through `fontVariationSettings`.
- `T = clamp(0.46 × height, 28, 72)` sp. The text-size setting (×0.85 / 1 / 1.15) is applied,
  T is rounded to 2sp, and it's capped so the time takes at most ~55% of the width.
- Spacing is proportional too: padding 0.25T, column gap 0.33T, line gap 0.08T.
- Numbers are tabular (`tnum`). Seconds, if on, are 0.4T on the time's baseline.
- One RemoteViews is built for each size the launcher reports, each with its own scale.

Typical results (from `TypeScale`):

| Size | ~dp | T | Shows |
|---|---|---|---|
| 4×1 | 290×80 | 36 | time, "Tue, 15 Dec", home time, "Headingley, Leeds" |
| 5×1 | 360×96 | 44 | same, larger |
| 6×1 | 430×96 | 44 | + home label |

The place is shown in detail: district and city ("Headingley, Leeds") for where you are, or
place and region for a fixed place, with the city alone as the shorter form.

**Drop order when space runs out.** The time is never cut.
1. Condition
2. Shorter date, down to Medium ("Tue, 15 Dec")
3. Home label
4. Place in its short form ("Leeds")
5. Numeric date ("15/12/26")
6. Shorten the place with "…", then hide it
7. Home time
8. Date

Only then does T shrink, by 2sp down to 20sp; it shrinks all the way before the date (the whole
second row) is dropped. A larger system font makes parts drop sooner rather than overflow.

### Colour

- Transparent background. All text and icons are white or black, plus a soft shadow:
  - white text: black shadow at 35% (subtle) or 55% (strong)
  - black text: white shadow at 25% (subtle) or 45% (strong)
- Text colour setting: **Auto**, White, Black or Follow dark mode. Shadow: Off, **Subtle** or Strong.
- **Auto** reads the wallpaper's colour hints (`WallpaperManager.getWallpaperColors`, no
  permission). `HINT_SUPPORTS_DARK_TEXT` gives black, otherwise white. With no hints it uses the
  primary colour's luminance (> 0.5 gives black). In dark mode the threshold is 0.65, since One UI dims the
  wallpaper. Apps can't see the part of the wallpaper behind the widget, so this judges the whole
  one. The manual options cover split wallpapers.
- Light-mode and dark-mode colours are both sent with `RemoteViews.setColorInt`, so switching
  dark mode updates the widget instantly. Wallpaper changes are picked up at the next redraw,
  which happens at least hourly.
- Shadows can only be set in XML, so there is one generated layout per tone and strength
  (`tools/gen_widget_layouts.py`). The "auto" layouts switch shadow colour through `values-night`.
- A unit test checks that every opacity level reaches 3:1 contrast against the worst wallpaper
  each tone is chosen for.

## Updates and battery

| What | How | Cost |
|---|---|---|
| Time, date, seconds, home time | `TextClock`, ticked by the launcher; follows timezone changes | none |
| Hourly temperature | `updatePeriodMillis` = 1 h redraws from the cached 12 h forecast | no network |
| Moved ≥ 5 km | low-power location updates (fused `PRIORITY_LOW_POWER`, ≥ 3 km, ≥ 15 min, batched, to a `PendingIntent`) trigger a refresh | free (fix already arrived) |
| Timezone changed | `ACTION_TIMEZONE_CHANGED` triggers redraw and refresh | free |
| Back online | every refresh needs a network connection, so it waits and runs once online | free |
| Backup | periodic WorkManager: 30 min moving, 60 still, 120 overnight or Battery Saver | low |
| Tap weather | refresh now | on demand |

- One wake-up does location, then place name (cached per ~1 km cell), then weather (one ~2 KB
  request), then redraw.
- No GPS, foreground service, exact alarms or polling.
- Without Play Services it falls back to `LocationManager`'s passive and network providers.
- "Moving" means the last two fixes are more than 2 km apart and the latest is under 1 h old.
- Temperature display: `7°` fresh, `7°·` over 2 h old, `≈7°` estimated (forecast window over, or
  over 25 km from where it was fetched), `--°` estimated for over 6 h or anything over 12 h.

## Settings

All settings are per widget, open from long-press → Settings, and save instantly. The window is
transparent, so the live preview (the real RemoteViews) sits over the real wallpaper.

- **Time:** System / 12h / 24h, seconds
- **Date:** Full / Long / Medium / Short / Custom pattern / Off
- **Weather:** where I am / fixed place (city search), °C / °F, place name, condition
- **Home time:** on/off, timezone, label, hide when in the same timezone
- **Look:** text colour, shadow, text size
- **Status rows:** location access, and the Samsung battery restriction if it applies

## Tech

- Kotlin. The widget uses plain `RemoteViews`, because Glance can't draw text shadows. The settings
  screen uses Jetpack Compose (Material 3). WorkManager and Play Services location. `SharedPreferences`
  for storage.
- minSdk 31 (Android 12: responsive sizes, `setColorInt`, reconfigurable widgets); target 36.
- Weather: Open-Meteo forecast and geocoding APIs. Place names come from Android's `Geocoder`.
- Built only on GitHub Actions (no local SDK).

## Privacy

- Location is approximate (coarse) and rounded to ~1 km (2 decimals) before going to Open-Meteo.
- Nothing is backed up or transferred to another device (`allowBackup=false` plus data-extraction
  rules that exclude everything).
- Settings only open for this app's own widget ids.

## Not done / later

- **Toolchain upgrade:** AGP 9, Kotlin 2.5, current AndroidX, and targetSdk 38 (lint's remaining
  warnings). Held at AGP 8.13 / targetSdk 36 on purpose: AGP 9 is a migration, not a bump.
- **Refresh broadcast:** the widget provider must be exported, so another app could send it
  "refresh". The worst case is one extra weather fetch, deduplicated, so this is accepted.

- Real-device testing on One UI 8.5: resizing, dark mode, whether the launcher shows
  "Settings" on long-press, and Samsung background limits.
- Icons are hand-drawn line icons. They may be worth replacing with a proper set.
