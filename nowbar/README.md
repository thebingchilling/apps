# nowbar

A one-row home-screen widget for Android 12+, in your phone's own font. A large clock sits over a
small full date and, under that, a mini clock for your home timezone; on the right are a large
temperature and weather icon over the place on two lines. It sits directly on the wallpaper, like
At a Glance.

```
2:32 PM                              ☁ 7°
Tuesday, 15 December 2026      Headingley
⌂ 9:32 AM Tue                       Leeds
```

There is no app to open and no launcher icon. You only see the widget and its settings.

## Building

**There is no local Android SDK. Everything is built on GitHub Actions.**

- Every push to `main` that changes `nowbar/` runs [`Build nowbar`](../.github/workflows/nowbar.yml):
  unit tests, lint, then a shrunk, non-debuggable release APK.
- Every successful build publishes a **GitHub Release**, `nowbar-0.1-<build>`, with `nowbar.apk`
  attached. Open the repo's *Releases* page on the phone and install the newest Nowbar.
- You can also start a build by hand: *Actions → Build nowbar → Run workflow*.
- Each APK installs over the previous one, because builds are signed with the repo's shared key
  (`.github/signing/debug.keystore`).

## Using it

1. Long-press the home screen → **Widgets** → **Nowbar**, and drop it in. It defaults to 4×1.
2. The settings open. Allow **precise** location (with approximate, only the city is
   named). To have the widget follow you
   while you travel, choose **Allow all the time**.
3. To change settings later, **long-press the widget → Settings** (or the launcher's widget
   settings). Nothing else opens them. Both widgets share one settings screen: the time, date,
   weather and look settings apply to every Nowbar and To-do widget.

Taps are ignored, except a **double tap on the weather**, which gets a fresh location and
refreshes the temperature. A spinner replaces the weather icon until it's done (offline, the
refresh waits for the network and no spinner shows). With TalkBack on, one activation of the
weather is enough.

Where the data comes from:
- **Location:** Android's cell and Wi-Fi location, through Google Play services' fused provider at
  balanced priority; without Play services, Android's own network and passive providers. Only a
  double tap on the weather may use GPS, averaging readings for a few seconds (8 at most).
- **Place name:** Android's built-in `Geocoder`: suburb over city, or street over city where there is
  no separate suburb ("La Trobe St" / "Melbourne"). The same rule applies in every country.
- **Weather:** [Open-Meteo](https://open-meteo.com), a free forecast API with no account or key.
  One small request fetches the next 12 hours; the widget then steps through them hourly.
  The position sent is rounded to about 100 m. Fixed places are found with Open-Meteo's geocoding search.

- **Station correction:** the latest report from the nearest airport within 25 km, from the US
  [Aviation Weather Center](https://aviationweather.gov) (worldwide, no account or key), shifts the
  forecast temperature by how far off it is there. It is only asked for a box of 0.1° steps around
  you. No usable station means the plain forecast. The icon always comes from the forecast.

It comes in 4×1 and can be stretched sideways (5×1 and wider), never taller. The text scales
with the size, and the least important parts drop out first when space runs short.

### To-do widget

A second widget, **Nowbar To-do**, is a plain list in the same font and text style, straight on
the wallpaper. Each widget is its own list.

- Tap a task's circle to tick it off; ticked tasks are struck through, dimmed and moved to the
  bottom.
- Long tasks wrap onto as many lines as they need (the widget shows the first 1,000 characters).
- Tap a task itself to edit it in a bar above the keyboard, with a **delete** and a **save**
  button.
- Tap **+** for the same bar, empty: type a task and press Enter to add it, and the bar stays
  open for the next one. Tap outside, Back or Home to
  save and close; a task cleared to nothing is left as it was, so only **delete** removes it.
- A long list scrolls, with a thin scrollbar that only shows when it doesn't all fit. Past 100 tasks, a
  last line says how many more there are.
- Long-press → **Settings**: the shared settings, with a **This list** section on top to rename
  the list and **Clear completed**. Text colour, shadow and text size follow the bar's.
- Both widgets keep 12dp from their sides, so stacked in one column their text lines up.

Kept small on purpose: no reminders, dates, sorting, multiple lists per widget or themes.

## Battery and accuracy

- The clocks cost nothing. Time, date, seconds and home time are `TextClock`s that the
  launcher ticks.
- Background location is cell and Wi-Fi only, checked about every 15 minutes. It also uses fixes other
  apps already asked for.
- A street is only named when the location is accurate to 50 m, and stays until you've clearly moved.
- The place name updates when you've moved 150 m, without downloading the weather.
- Weather refreshes when you've moved 5 km, when the timezone changes (you've landed
  somewhere), and on a backup timer: 30 min by day, 120 min overnight or in
  Battery Saver.
- Each refresh downloads the next 12 hours (about 2 KB), so the temperature keeps updating
  offline, blended between the hours. Markers: `7°·` means over 2 h old, `≈7°` is an estimate (forecast ran out, you're
  far away, or your location was over 2 h old),
  `--°` means no usable data.
- On Samsung, if settings shows "Background refresh may be delayed", set the app's battery to
  **Unrestricted**.
- **Fixed place** mode needs no location permission and uses the least battery.

Weather comes from [Open-Meteo](https://open-meteo.com/), free for non-commercial use with no key.

## Layout of the code

```
app/src/main/kotlin/app/nowbar/
  core/     pure logic, unit tested: type scale, forecast resolution, travel rules, contrast
  data/     settings, caches, Open-Meteo, location, place names
  widget/   widget provider, RemoteViews rendering, receivers
  work/     WorkManager refresh and scheduling
  config/   the settings screen
app/src/main/res/layout/nowbar_*.xml   generated by tools/gen_widget_layouts.py
```

The widget layouts are generated, because text shadows can only be set in XML. Edit
`tools/gen_widget_layouts.py` and rerun it instead of editing the XML.

The design decisions are in [PLAN.md](PLAN.md).

## Tested on

Nothing yet. The first test device is the reference Samsung (One UI 8.5).
