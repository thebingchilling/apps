# apps

A bundle of random projects I'm building. Each top-level folder is its own
self-contained area.

| Folder | What's in it |
| ------ | ------------ |
| [`root/`](root/) | LSPosed and root modules for any temp-rooted Android device |
| [`nowbar/`](nowbar/) | Minimal 4×1 home-screen widget: time, date, local weather, home time |

## Building

There's no local Android SDK. Android projects here are built on **GitHub Actions**
(`.github/workflows/`). Every successful build on `main` publishes a GitHub Release with the
APK, so the newest version is always on the *Releases* page.

## Working here

- Work goes straight to `main`. No feature branches or pull requests.
- Keep things minimal: the least code, files and dependencies that do the job.
