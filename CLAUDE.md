# apps

A bundle of separate projects, one per top-level folder. Each folder's README holds the
rules for that project; read it before changing anything there (`root/README.md` for root
and LSPosed modules).

## Working rules

- Always commit and push to `main`. No feature branches, no pull requests unless asked. If
  a session starts on another branch (its own `claude/...` branch included), move its
  commits onto `main` straight away and keep working there.
- A new app or module copies an existing one's layout, naming, build file, workflow and
  README shape, and changes only the names. For LSPosed modules these are written down in
  `root/README.md` ("Every LSPosed module is built the same way") and checked by CI.
- The request sets the scope. A bug, cleanup or refactor nobody asked for is a follow-up in
  the summary, not part of the change. Edit files surgically.
- Comments must carry something the code can't say: a hidden constraint, a platform quirk
  being worked around, a reason the next reader would get wrong. Never restate the code or
  narrate the change. `tools/hooks/comment_density.sh` (run after every edit by
  `.claude/settings.json`) flags files whose added lines are over 5% comments (15% for
  root module scripts, which often have to explain why a step is safe).
- Don't credit a coding agent in a `Co-authored-by` trailer.
- GitHub Actions: nothing runs on a schedule, never add a `schedule:` trigger.
  `cleanup.yml` keeps one run per workflow after each successful build; don't work around
  it. Artifacts get `retention-days` of 7 or less, and nothing a release already holds is
  uploaded as an artifact.

## Building

GitHub Actions builds the apps. Never build an APK in a session, not even to check that it
compiles: push and let the workflow do it.

Never test with an emulator in a session (Android emulator, QEMU or similar). Real behaviour
is tested on the phone.

- Each app gets its own workflow (`.github/workflows/<app>.yml`, named `Build <app>`),
  triggered only by pushes to `main` that change that app's folder, plus a manual start.
  Never one shared workflow that builds everything.
- Every successful build on `main` publishes a GitHub Release with the APK (`--latest=false`),
  so each app's newest build is always on the Releases page. Keep that true for new apps.
- Add each build workflow's name to the `workflows:` list in `cleanup.yml`.
- When an app is finished, delete its workflow (its releases stay), so it no longer builds.
