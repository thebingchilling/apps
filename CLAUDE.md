# Working in this repo

- **Push straight to `main`.** No feature branches, no pull requests.
- **No local Android SDK.** Don't install one. Android projects build only on GitHub Actions
  (`.github/workflows/`). Push, then check the run with `gh api`.
- **Every successful build on `main` publishes a GitHub Release** with the APK. Keep that true
  for any new Android project (give it its own workflow and tag prefix, e.g. `<project>-v…`).
- **Minimal:** the least code, files and dependencies that do the job. Widget-style apps have no
  launcher screen unless asked.
- Each top-level folder is its own project with its own README. See also `root/README.md` for
  rules on root modules.
