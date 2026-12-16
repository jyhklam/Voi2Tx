# Voi2Tx

Voi2Tx is an Android app for capturing thoughts by voice or text with as little effort as possible.
It saves everything on your phone first and organises it with AI later.
The full product plan is in the `Voi2Tx_*_v1.0.md` documents, and `AGENTS.md` holds the engineering rules.

**Status:** early development (build phase 1 of 10). Not production ready.

## What works in this build

- **Voice notes:** tap the big mic and talk. Recording continues with the screen locked, shows a notification with Stop and Pause, and is saved on the phone as you speak.
- **Typed notes:** tap **Type** to write a note.
- **Just captured:** shows your latest notes and recordings. Tap a voice note to play it back.
- **Recovery:** if the app is killed while recording, the audio recorded so far is kept and marked "interrupted".
- **Storage:** separate private folders for recordings, models, backups, logs and so on (Database and Storage spec §3).

Not built yet: speech-to-text, AI sorting, topics, tasks and reminders, search, the assistant, backup, and settings.
Those tabs say so in the app.

## Install on your phone

1. Open the repository's **Releases** page (right-hand side of the repository's main page) and download the latest `Voi2Tx-…apk`.
2. Open the file on your phone. If Android asks, allow your browser or file manager to install unknown apps.
3. A **pre-release** with `-dev` in the name is a development build. It installs as a separate app and is signed with a temporary key. A newer development build may need the old one uninstalled first, which deletes its notes.

## Build it yourself

Requirements: JDK 17 or newer and the Android SDK (platform 35, build tools 35).

```bash
./gradlew lintDebug testDebugUnitTest assembleDebug
```

Tests use Robolectric, which downloads an Android runtime from Maven Central on first run. If your network rate-limits Maven Central, set `ROBOLECTRIC_REPO_URL` to a Maven Central mirror. To save Home-screen layout renders as PNG files, set `VOI2TX_SCREENSHOT_DIR` to a folder.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Releases

GitHub Actions builds every push (`.github/workflows/ci.yml`).
`.github/workflows/release.yml` publishes an APK on the Releases page whenever `main` has a `versionName` (in `app/build.gradle.kts`) that has no release yet. It creates the matching tag, such as `v0.1.0`, itself.
To publish a new version, raise `versionName` and `versionCode` and merge to `main`. The workflow can also be run by hand from the **Actions** tab.

### Signed releases (one-time setup)

Without a signing key the workflow publishes development pre-releases. To publish signed releases that update in place:

1. Create a keystore on your own computer and keep a backup somewhere safe. If it is lost, existing installs can never be updated.
   ```bash
   keytool -genkeypair -v -keystore voi2tx-release.jks -alias voi2tx -keyalg RSA -keysize 4096 -validity 10000
   ```
2. In the repository, open **Settings → Environments**, choose **release**, and add these secrets:
   - `VOI2TX_KEYSTORE_BASE64`: the output of `base64 -w0 voi2tx-release.jks`
   - `VOI2TX_KEYSTORE_PASSWORD`, `VOI2TX_KEY_ALIAS` (`voi2tx`), `VOI2TX_KEY_PASSWORD`
3. Confirm the production app ID in `app/build.gradle.kts`, which is currently the placeholder `com.jyhklam.voi2tx`. It cannot change after people install signed builds.

Never commit the keystore or its passwords.
