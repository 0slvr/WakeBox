# Play Store build — what changed

- Removed in-app self-update (`Updater`, `UpdateReceiver`, `REQUEST_INSTALL_PACKAGES`). Updates now come only from Google Play. Version is shown in Settings (`AppInfo`).
- Removed the hide-icon feature (`Stealth`, launcher alias). The launcher intent filter is on `MainActivity`.
- `WakeActivity` is no longer exported. Widget and pinned shortcut (Android 8+) still work. The old pre-Android-8 shortcut broadcast was dropped, and so was `INSTALL_SHORTCUT`.
- `targetSdk`/`compileSdk` 36, AGP 8.9.1 (needs Gradle 8.11.1 or newer). Edge-to-edge insets handled in `Ui.insets`.
- Not changed yet: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, camera/Data safety declarations, foreground-service declaration in Play Console.
