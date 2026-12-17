# Updates

In the Google Play build, updates come only through Google Play. The in-app updater was removed.

Release steps: raise `versionCode` for every upload, build an Android App Bundle (`./gradlew bundleRelease`), and upload the `.aab` in Play Console. Enrol in Play App Signing; keep your upload key (`wakebox-release.jks`) backed up and never commit it.
