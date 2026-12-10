# YouTube Adblock

Vector (LSPosed) module. Removes YouTube's ads by having YouTube's requests
describe the client as **Android Automotive**: YouTube's servers send no ads to
cars, so there are no ads to block. The occasional ad that still gets through,
such as YouTube's own Premium promo in the ad slot, is stopped before it starts.

Built for general Android 12+ (API 31+); nothing in it depends on the phone's
brand. The trick comes from [Morphe](https://github.com/MorpheApp/morphe-patches)
and [NexAlloy](https://github.com/NexAlloy/NexAlloy) (both GPL-3.0), which
ship it today.

## Install

1. Install `youtube-adblock.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **YouTube** and **YouTube Music**.
3. Force-stop YouTube (or YouTube Music) and open it again.

## How it works

YouTube's code is obfuscated: class and method names change with every
YouTube version. So on the first launch of each YouTube version the module
reads YouTube's own dex files once and, in a single pass, finds the constructor that builds each
request's client details: the one that picks between `"Android Wear"`,
`"Android Automotive"` and `"Android"`, and the small `boolean (Context)`
check it calls just before `"Android Automotive"`. It also finds the two methods
that turn fired ad triggers into ad slots: the ones that log
`"TriggerBundle doesn't have the required metadata specified by the trigger "`
and `"Server trigger activated when slot is not registered"`. Each must match
exactly one method, taking one `List` and returning nothing; anything else is
treated as not found and left alone. The names it finds are
saved in YouTube's cache folder (`cache/youtube-adblock`), whether found or
not, so later launches skip the scan; a YouTube update or clearing YouTube's cache makes it scan again.

## What it changes

| Hook | Where | Why |
| --- | --- | --- |
| The `boolean (Context)` "is this a car" check returns `true`, **only** when called from the client-details constructor | YouTube / YouTube Music process | The requests' OS name becomes `Android Automotive`; everywhere else the app still sees a phone |
| The two ad-trigger methods (client and server triggers) return at once | YouTube / YouTube Music process | No ad slot is ever entered, so no video ad or Premium promo starts playing. Both are blocked so an ad can't start through one and then be unable to exit through the other |

That client-details constructor is deoptimized so the check isn't inlined past
the hook. Every hook runs in `PROTECTIVE` mode: if it throws, YouTube runs the
original method. Each part is hooked on its own: if one isn't found (for
example after a big YouTube change), the rest still apply, and the log says
which part is missing. It
holds no permissions and writes only the one small cache file above.

## Limits

- It depends on YouTube's servers sending no ads to car clients. If Google
  changes that, ads come back; nothing on the phone can prevent it.
- Every request says "car", which may change a few screens (Morphe keeps the
  navigation menu's request as a phone for that reason). Report anything odd.
- YouTube Music: Morphe and NexAlloy don't use this trick for Music, so it's
  untested there. If Music lacks the same constructor, the module does nothing
  in Music.

## Tested on

Not yet tested on a device. The dex scanner finds all three targets in
YouTube's own APK (base APK from APKMirror, tested December 2026) in about
250 ms on a desktop JVM (about 500 ms when a target is missing and every dex
is read), and in a dex built by Google's `d8`.
