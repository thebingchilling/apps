# apps

A bundle of random projects I'm building. Each top-level folder is its own
self-contained area.

| Folder | What's in it |
| ------ | ------------ |
| [`root/`](root/) | LSPosed and root modules for any temp-rooted Android device |
| [`nowbar/`](nowbar/) | Minimal 4×1 home-screen widget: time, date, local weather, home time |

## Building

There's no local Android SDK. Android projects here are built on **GitHub Actions**
(`.github/workflows/`), and the APKs are downloaded from each run's *Artifacts*.
