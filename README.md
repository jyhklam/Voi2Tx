# Voi2Tx

Voi2Tx is an Android app for capturing thoughts by voice or text with as little effort as possible.
It saves everything on your phone first and organises it with AI later.
The full product plan is in the `Voi2Tx_*_v1.0.md` documents, and `AGENTS.md` holds the engineering rules.

**Status:** version 1.0.0, the first production release, signed with the project's release key. All 10 build phases are done. It has not yet been through on-device testing; what is verified and what is still open is in [docs/RELEASE_READINESS.md](docs/RELEASE_READINESS.md).

## What works in this build

- **Capture:** a big record button in the middle of Home. Recording continues with the screen locked and is saved as you speak. Typed notes, photos (camera or gallery) and places. A home-screen widget, a Quick Settings tile and app-icon shortcuts for one-tap capture.
- **Speech-to-text on the phone:** choose a Whisper model in Settings, Speech-to-text. It downloads once (checked against a checksum built into the app) and then transcribes offline. Recordings never leave the phone. Transcripts stay in the spoken language; your corrections are saved as new versions and the original is kept.
- **Topics:** topics and subtopics, notes, ideas, decisions, questions, events and progress, filed by hand or by recording or typing inside a topic. One entry can sit in several topics. Rename, move, merge, archive, with Undo and a change history.
- **AI sorting (optional, off by default):** on the phone with a downloaded Qwen3 model, or with your own Anthropic, Gemini or OpenAI-compatible provider. Clear notes are filed for you; unclear ones wait in the Inbox as suggestions to accept, edit or dismiss. Private topics never leave the phone.
- **Inbox:** captures not yet in a topic, with AI suggestions when there are any, or to file by hand.
- **Tasks and reminders:** due dates, priorities, subtasks, repeating tasks, and reminders with Done and Snooze from the notification. Reminders are set again after a restart or time-zone change.
- **Search:** the magnifier on Home finds notes, tasks, topics and transcripts by their words, in any language, with filters for type, date, task status and topic. An optional search model (Multilingual E5 Small, on the phone) also finds notes by meaning across languages.
- **Assistant:** ask about your notes. Answers come only from your own records and list the records they used; when the notes do not say, it tells you. It uses your AI choice (phone or provider) and keeps Private topics on the phone.
- **Storage and retention:** see what uses space, folder by folder. Processed recordings are removed after 7 days by default (choose right away, 1, 7, 30, 90 days or never; topics and single recordings can keep audio longer). Audio is only removed once its transcript is saved and nothing about it is pending, failed or waiting for review; transcripts, notes and photos are never removed.
- **Backup, restore and export:** a ZIP backup to a place you pick (photos included, recordings optional, unencrypted, with a checksum for every file). Restore checks the whole file first, shows what it holds, and keeps your current data until the restored data opens. Export to Markdown, JSON or CSV.
- **Updates:** Settings, About checks GitHub for a newer version when you ask, verifies the download, and hands it to Android's installer for you to approve.
- **App lock (optional):** asks for your fingerprint, face or screen lock when you open Voi2Tx and after it has been in the background for the time you choose. You can still record a quick note while it is locked.
- **Diagnostics (optional, off by default):** local-only performance numbers, logs, usage counts and technical details, each with its own switch. Only numbers and short codes are recorded, never your notes or keys; nothing is sent anywhere. Save a report to share if you want help, clear it at any time, and run a speed benchmark of your installed models.
- **Settings:** permissions, storage, backup, privacy and app lock, diagnostics, the processing queue, speech-to-text models, AI sorting, search and updates.

Not built yet: asking the assistant by voice.
Those parts say so in the app.

## Install on your phone

1. Open the repository's **Releases** page (right-hand side of the repository's main page) and download the latest `Voi2Tx-…apk`.
2. Open the file on your phone. If Android asks, allow your browser or file manager to install unknown apps.
3. From 1.0.0 every release is signed with the same key, so each new version installs over the old one and keeps your notes. You can also update from inside the app: Settings, About, Check for updates.

**Moving from a development build (0.x, the app called Voi2Tx with `-dev` versions):** the production app is a separate app and does not replace it. In the development app open Settings, Backup and save a backup (with recordings if you want them). Install 1.0.0, open Settings, Backup, Restore and choose that file. Download your speech-to-text and AI models again, and re-enter an AI provider key if you use one. When everything is there, uninstall the development app.

## Build it yourself

Requirements: JDK 17 or newer and the Android SDK (platform 35, build tools 35, NDK 27.3.13750724, CMake 3.22.1).
The native libraries build [whisper.cpp](https://github.com/ggml-org/whisper.cpp) v1.9.6 and [llama.cpp](https://github.com/ggml-org/llama.cpp) v1.1.1 (both MIT licence), fetched from GitHub at pinned commits during the first build.

```bash
./gradlew lintDebug testDebugUnitTest assembleDebug
```

Tests use Robolectric. Its Android runtime jars are ordinary Gradle test dependencies, so they download and cache with the rest of the build. To save Home-screen layout renders as PNG files, set `VOI2TX_SCREENSHOT_DIR` to a folder.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

`WhisperHostTest` checks the real engine on your computer and is skipped unless you opt in: build the JNI library for the host with `cmake -S app/src/main/cpp -B build-host && cmake --build build-host`, then set `VOI2TX_HOST_WHISPER_LIB` (the built `libvoi2tx_whisper.so`), `VOI2TX_WHISPER_MODEL` (a downloaded `ggml-*.bin`), `VOI2TX_JFK_WAV` (whisper.cpp's `samples/jfk.wav`) and, to test a real download, `VOI2TX_NETWORK_TEST=1`.

`LlamaHostTest` does the same for on-phone AI: build `llm/src/main/cpp` for the host, then set `VOI2TX_HOST_LLAMA_LIB` (the built `libvoi2tx_llama.so`) and `VOI2TX_LLM_MODEL` (a catalog GGUF file such as `Qwen3-0.6B-Q8_0.gguf`). `RetrievalHostTest` also uses `VOI2TX_EMBED_MODEL` (`multilingual-e5-small-q8_0.gguf`) to measure cross-language search on a synthetic set, and the LLM model to check a cited answer.

## Releases

GitHub Actions builds every push (`.github/workflows/ci.yml`).
`.github/workflows/release.yml` publishes an APK on the Releases page whenever `main` has a `versionName` (in `app/build.gradle.kts`) that has no release yet. It creates the matching tag, such as `v0.1.0`, itself.
To publish a new version, raise `versionName` and `versionCode` and merge to `main`. The workflow can also be run by hand from the **Actions** tab.

### Signed releases (one-time setup)

Releases from 1.0.0 must be signed: without the key the release workflow fails instead of publishing (0.x versions published unsigned development builds). The app ID is `com.jyhklam.voi2tx` and must never change.

1. Keep the release keystore (`voi2tx-release.jks`) and its password backed up somewhere safe, offline as well as online. If it is lost, installed copies can never be updated again.
2. In the repository, open **Settings → Environments**, choose **release** (create it if it is missing), and add these secrets:
   - `VOI2TX_KEYSTORE_BASE64`: the keystore as base64 (`base64 -w0 voi2tx-release.jks`)
   - `VOI2TX_KEYSTORE_PASSWORD` and `VOI2TX_KEY_PASSWORD`: the keystore password (the same for both)
   - `VOI2TX_KEY_ALIAS`: `voi2tx`
3. Run **Release APK** again from the **Actions** tab, or push a new version to `main`.

Never commit the keystore or its passwords.
