# HiOS Helper

[Latest release](https://github.com/linkles-agent/hios-helper/releases/latest) · License: GPL-3.0

Debloater + keep-alive helper for Tecno HiOS phones (works on any Android 8+). Uses Shizuku for ADB-level access, no root.

- **Debloat**: lists every package with ratings/descriptions from the Universal Android Debloater lists (GPL-3.0, bundled in `app/src/main/assets/uad.json`). Disable (`pm disable-user`), uninstall for user (`pm uninstall -k --user N`), enable, restore (`cmd package install-existing`). Success is judged by re-reading the real package state. Protected: itself, Shizuku, core system UI/settings/phone, package installer, permission controller, current launcher and keyboard. Unsafe-rated apps need an extra acknowledgement. Sort by safety rating, name, size, last updated or package name (either direction); sizes are app + data + cache when usage access is granted (HiOS Helper grants it to itself via Shizuku), otherwise APK size.
- **Keep alive**: `cmd deviceidle whitelist +pkg` and `cmd appops set pkg RUN_ANY_IN_BACKGROUND/RUN_IN_BACKGROUND allow` (Undo reverts). HiOS-only switches (Phone Master auto-start, per-app battery, Battery Lab, lock in recents) can't be set by other apps, so they're a checklist with shortcuts; the "HiOS screens" finder lists exported battery/auto-start activities found on the phone.
- **History**: every change logged (`files/history.json`) with undo, Restore all, and an ADB-script export.
- **Quick alarm**: a Quick Settings tile pops up a panel of presets (default 15 min to 2 h, editable, plus a 5–240 min slider and optional sleep-cycle times) that sets a one-time alarm in the Clock app via `AlarmClock.ACTION_SET_ALARM` (hour/minute, label, vibrate, sound, skip UI). Launcher long-press shortcuts cover the first three presets.
- **Self-update**: checks `releases/latest/download/update.json` on launch (every 3 h at most) and every 12 h via WorkManager, downloads the APK, verifies size, SHA-256, package name, versionCode and signing certificate, then installs it with `pm install` through Shizuku (silent) or a PackageInstaller session (Android may ask to confirm). Toggles live in the App tab.

## Releasing

```sh
./release.sh 1.2.0 "What changed"
```

Bumps the version, runs tests, builds and verifies the signed APK, commits, tags, pushes and creates the GitHub release with the APK and `update.json`. Installed copies pick it up on their own.

## Build

JDK 17, `./gradlew assembleRelease`. Release signing reads `keystore.properties` (not in git). Every update must be signed with the same key, or installed copies refuse it.
