# Changelog

## 0.1.0 (development build)

Build phase 1 (foundation), plus the first part of phase 2 (voice and text capture), so there is something useful to install.

### Added
- Android project: Kotlin, Jetpack Compose, Material 3. Minimum Android 8 (API 26), target Android 15 (API 35). (R01)
- Capture-first home screen with a big record button, a Type button and a "Just captured" list with playback. (R02)
- Voice recording in a foreground service: works with the screen locked, has a notification with Stop and Pause, and saves the capture row before any audio is written. (R03, R12)
- Recovery of recordings cut short by the app being killed, kept and flagged as interrupted rather than lost. (R03)
- Typed notes saved immediately on the phone. (R04)
- Room database, schema version 1 (`capture`, `media_asset`), with the schema exported to `app/schemas/`. No destructive migration fallback. (R17)
- Segregated private storage folders, plus a path resolver that refuses paths escaping their folder. Unit-tested. (R13, T14 base)
- Android cloud backup and device transfer turned off: V1.0 backups are manual ZIP files only. (R14, R15)
- GitHub Actions: CI runs lint, unit tests and a debug APK on every push. The release workflow publishes the APK to GitHub Releases, signed if the signing secrets are set and a development pre-release otherwise. (R01, R17, T01)

### Pinned toolchain
Gradle 8.14.3, Android Gradle Plugin 8.7.3, Kotlin 2.1.0, KSP 2.1.0-1.0.29, Compose BOM 2024.12.01, Room 2.6.1, JDK 17 in CI.

### Known limitations
- No speech-to-text, AI sorting, topics, tasks, reminders, search, assistant, backup or settings yet. The tabs say so.
- Not tested on a physical device yet. Recording, notifications and recovery need checking on the Honor Magic V3.
- The production app ID `com.jyhklam.voi2tx` is a placeholder until confirmed.
- Development pre-releases are signed with a temporary key, so each may need the previous one uninstalled.
- Follow-ups: pin GitHub Actions to commit hashes and add the Gradle distribution checksum to `gradle-wrapper.properties`.
