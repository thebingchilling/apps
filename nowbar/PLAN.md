# Nowbar plan

The design decisions behind the widget. The [README](README.md) covers building and using it.

## Principles

- **Minimal:** a widget and its settings, nothing else. No launcher icon, no app screen.
  Settings open from the widget's long-press menu.
- **Readable at a glance:** a clear visual hierarchy, transparent on the wallpaper.
- **Cheap:** the clocks never wake the app. Weather follows you while travelling without
  background GPS or polling.

## Layout

There are two columns, like At a Glance. Each right-hand item shares a baseline with the left-hand
item on the same row.

```
┌────────────────────────────────────────────────────────────────┐
│  14:32                                                  ☁ 7°   │
│  Tuesday, 15 December 2026                        Headingley   │
│  ⌂ 09:32 Tue                                           Leeds   │
└────────────────────────────────────────────────────────────────┘
```

Only one-row sizes exist: 4×1, and wider (5×1 and up). The widget can't be made taller.

### Visual hierarchy

| Level | Element | Size | Weight | Opacity |
|---|---|---|---|---|
| 1 | Time | T | Light 300, opsz 72 | 100% |
| 2 | Temperature and icon | ⅔T | Regular 400, opsz 48 | 100% |
| 3 | Date, place | 0.4T (min 12sp) | Medium 500, opsz 14 | 80% |
| 4 | Home time | same as 3 | Medium 500, opsz 14 | 70% |

The sizes step T, ⅔T, 0.4T. The small rows are kept large enough to read at a glance; rows two
and three share one size, so the text on each row matches; the home time steps down by opacity
alone. The weather condition ("Drizzle", "Cloudy"…) isn't written out: the icon shows it, and
TalkBack still reads it.

- Everything is in the phone's own font, the one picked in system settings. Widgets are drawn
  in the launcher with a restricted context that can't load an app's bundled fonts (a bundled
  `@font` silently fell back), and drawing text as bitmaps would look soft and stop the clock
  ticking for free. Each level sets a weight and optical size through `fontVariationSettings`,
  which take effect when the system font is variable.
- `T = clamp(0.46 × height, 28, 72)` sp. The text-size setting (×0.85 / 1 / 1.15) is applied,
  T is rounded to 2sp, and it's capped so the time takes at most ~55% of the width.
- Spacing is proportional too: top and bottom 0.05T, column gap 0.33T. Side padding is a fixed
  12dp, the same as the to-do widget's, so the two line up when stacked in one column.
- Rows are spaced by what you see, not by line boxes, using typical sans metrics (ascent 0.966,
  descent 0.286, cap height 0.716 em, measured on Google Sans Flex): baseline to the next cap top is 0.7× the small size under
  every row, so the gaps between the three lines are equal.
- Optical corrections: the block is centred from the clock's cap top to the last baseline, and
  the clock moves left by the digits' side bearing, and the home row by the icon's inset, so all
  three left edges line up with the date's.
- A small row with a non-Latin script (CJK, Cyrillic, Thai…) is budgeted 0.25 em taller,
  because Android grows the line to fit the fallback font.
- Icons are 0.9× their text size, so their drawn area matches the cap height, with a gap of
  0.2× (weather) or 0.3× (home) the text size.
- The home row is the home icon and the time and day there, nothing else.
- Numbers are tabular (`tnum`). Seconds, if on, are 0.4T on the time's baseline.
- In 12-hour time both clocks carry AM/PM: the main clock's is 0.4T on its baseline, after the
  seconds (each 0.15T after what's before it); the home time's is inline ("9:32 AM Tue").
- One RemoteViews is built for each size the launcher reports, each with its own scale.

Typical results (from `TypeScale`):

| Size | ~dp | T | Shows |
|---|---|---|---|
| 4×1 | 290×80 | 32 | small text 12.8sp; all three rows, full date, both place lines (AM/PM too) |
| 5×1 | 360×96 | 38 | small text 15.2sp; same |

The place is shown in detail on two lines, specific over general: district over city
("Headingley" / "Leeds") for where you are, or place over region for a fixed place. The first
line shares the date's row, the second the home time's. A place that doesn't fit is cut with "…".

**Drop order when space runs out.** The time is never cut.
1. Shorter date, down to Medium ("Tue, 15 Dec")
2. Place on one line ("Leeds")
3. Numeric date ("15/12/26")
4. Home time
5. Place
6. Date

To keep all three rows, T first shrinks by 2sp down to 80% of its starting size. Past that, rows
drop in the order above, and only then does T shrink further, down to 20sp. A larger system font
makes parts drop sooner rather than overflow.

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
| Moved ≥ 5 km | balanced location updates (fused `PRIORITY_BALANCED_POWER_ACCURACY`, ≥ 150 m, ~15 min, to a `PendingIntent`) trigger a refresh | low |
| Moved ≥ 150 m | the same updates trigger a new place name only | one geocoder lookup |
| Timezone changed | `ACTION_TIMEZONE_CHANGED` triggers redraw and refresh | free |
| Clock or 12/24-hour setting changed | `ACTION_TIME_CHANGED` triggers a redraw | free |
| Back online | every refresh needs a network connection, so it waits and runs once online | free |
| Backup | periodic WorkManager: 30 min by day, 120 overnight or Battery Saver | low |
| Double-tap weather | new high-accuracy location (readings averaged until 3 are within 15 m or 3 s after a street-level one, 8 s at most; may use GPS), then refresh now; a spinner replaces the icon until done (max 60 s, online only; more taps meanwhile are ignored) | on demand |

- One wake-up does location, then the place name (cached per ~10 m cell, newest 200 kept) alongside nearby station
  reports (given up on after about 3 s) and weather (one ~2 KB request per place), then redraw.
- No background GPS, foreground service, exact alarms or polling.
- Without Play Services it falls back to `LocationManager`'s passive and network providers.
- Fixes are dated by when they were measured. An older fix never replaces a newer one (unless that one is dated in the future: the clock was set back), and a vague one
  (over 1 km) doesn't replace a precise one under 30 min old unless it shows you've moved.
- A fix vaguer than 1 km names only the city, since it can't tell suburbs apart; one vaguer than 50 m
  never names a street.
- A name stays while the new fix could be jitter: within its own accuracy (at least 40 m, at most 100 m)
  of where the name was found. A fix at least twice as accurate always renames.
- Where there is no suburb, or it has the city's own name (Melbourne's CBD, and many places outside the
  UK), the street takes its line. The region shows only when there is neither. No per-country rules.
- Station correction: 75% of the forecast's error at the nearest station, falling with distance, gone
  after 3 h. Stations over 25 km away, 150 m higher or lower, or with a report over 90 min old are
  ignored. On 848 station pairs (US, UK, Germany and Japan, over 18 h in December 2026), each predicted from its neighbour, mean
  error fell from 0.87 to 0.75 °C, and from 0.93 to 0.64 °C within 10 km. Taking the icon from the
  station wasn't clearly better than the forecast (134 against 129 right of 154), so it isn't done.
- Temperature display: `7°` fresh, `7°·` over 2 h old, `≈7°` estimated (forecast window over, or
  over 25 km from where it was fetched, or fetched for a location already over 2 h old), `--°` estimated for over 6 h or anything over 12 h.

## Settings

One set of settings is shared by every Nowbar and To-do widget. It opens from either widget's
long-press → Settings and saves instantly (settings saved per widget by older builds are taken
over from the first one found). Opened from a to-do widget, it adds that list's name and
**Clear completed** at the top. The window is transparent, so the live preview (the real RemoteViews) sits over the real wallpaper.

- **Time:** System / 12h / 24h, seconds
- **Date:** Full / Long / Medium / Short / Custom pattern / Off
- **Weather:** where I am / fixed place (city search), °C / °F, place name
- **Home time:** on/off, timezone, hide when in the same timezone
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

- Location is rounded to ~100 m (3 decimals) before going to Open-Meteo, so the ground height is right.
  The Aviation Weather Center gets only a box around you, in 0.1° steps.
- Nothing is backed up or transferred to another device (`allowBackup=false` plus data-extraction
  rules that exclude everything).
- Settings only open for this app's own widget ids.

## To-do widget

A second, independent widget (`TodoWidgetProvider`): a title and **+** over a list, one list per
widget, stored as JSON per widget id. Rows are a `RemoteCollectionItems` list, so there's no
service. A collection has one click template, so the circle and the row each fill the task id
(and, for the circle, a tick flag) into one mutable template aimed at `TodoTapActivity`: a
non-exported activity with no window (`Theme.NoDisplay`). A tick toggles and redraws there;
a row tap opens the edit bar, which needs an activity, so a broadcast receiver wouldn't do.
Text colour, shadow and text size follow the shared settings, so it has a generated layout for
each tone and shadow strength (nine, since the scrollbar colour can only come from XML). Its
edges match the bar's 12dp: the title, the circles' drawn edge and the **+** glyph's drawn edge. The title sits close over the list: the list is pulled 4dp up into the
title row. The list shows a 3dp scrollbar in the text tone (`fadeScrollbars=false`, so it
stays while the list overflows and is absent otherwise).

`TodoActivity` is a see-through window over the launcher with one rounded bar above the keyboard:
Leaving it any way saves, Home included, so an old bar never comes back for another task.
- edit (row tap): the task's text, a delete button and a save button.
- add (**+**): an empty field and a done button. Enter adds and keeps the bar open.

## Not done / later

- **Toolchain upgrade:** AGP 9, Kotlin 2.5, current AndroidX, and targetSdk 38 (lint's remaining
  warnings). Held at AGP 8.13 / targetSdk 36 on purpose: AGP 9 is a migration, not a bump.

- Real-device testing on One UI 8.5: resizing, dark mode, whether the launcher shows
  "Settings" on long-press, and Samsung background limits.
- Icons are hand-drawn line icons. They may be worth replacing with a proper set.
