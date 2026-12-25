# HiOS Helper

Debloater + keep-alive helper for Tecno HiOS phones (works on any Android 8+). Uses Shizuku for ADB-level access, no root.

- **Debloat**: lists every package with ratings/descriptions from the Universal Android Debloater lists (GPL-3.0, bundled in `app/src/main/assets/uad.json`). Disable (`pm disable-user`), uninstall for user (`pm uninstall -k --user N`), enable, restore (`cmd package install-existing`). Success is judged by re-reading the real package state. Protected: itself, Shizuku, core system UI/settings/phone, package installer, permission controller, current launcher and keyboard. Unsafe-rated apps need an extra acknowledgement.
- **Keep alive**: `cmd deviceidle whitelist +pkg` and `cmd appops set pkg RUN_ANY_IN_BACKGROUND/RUN_IN_BACKGROUND allow` (Undo reverts). HiOS-only switches (Phone Master auto-start, per-app battery, Battery Lab, lock in recents) can't be set by other apps, so they're a checklist with shortcuts; the "HiOS screens" finder lists exported battery/auto-start activities found on the phone.
- **History**: every change logged (`files/history.json`) with undo, Restore all, and an ADB-script export.

Build: JDK 17, `./gradlew assembleRelease`. Signed with the Sky Widgets key (`keystore.properties` points at `/home/agent/work/sky-widgets/keystore/skywidgets-release.jks`); future updates must use the same key.
