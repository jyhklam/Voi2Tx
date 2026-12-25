# Changelog

## 1.2.2

- Editing or typing a note: Cancel and Save are now at the top right, next to the heading, so a long note never pushes them off the screen. A long note scrolls inside its box.

## 1.2.1

Long transcriptions carry on after you leave the app.

- Progress is saved every two minutes of audio (was five), so when the phone stops the app it loses at most one short piece.
- Meetings shows a card while a transcription runs: "Allow background use" asks Android to leave Voi2Tx running, and on Honor and Huawei phones "Open App launch" goes to the page where Voi2Tx can be set to Manage manually.

## 1.2.0

Who said what in meetings, worked out on the phone.

### Added
- **Speakers on meeting transcripts.** After a meeting is transcribed, the phone tells the voices apart and puts a name over each change of speaker: "Speaker 1", "Speaker 2"… until you name them. A short "OK, agreed" between two longer turns gets its own speaker. Download "Speaker voices" (about 35 MB) once, from the meeting's Transcript tab or Settings › Models. Nothing leaves the phone.
- **Naming speakers.** Tap a name: choose someone from this meeting or People, "New person…" or "This is me", for "Just this line" or all of that speaker's lines. Merge two speakers into one, or see who talked how much (for example "Mr Tan 42% · Me 30%").
- **Voice memory.** Once you name someone, the phone remembers their voice (as numbers, never audio) and names them in later meetings by itself; the speaker list marks those "recognised" so you can check.
- **People.** Settings › People lists everyone with how many meetings they are in: rename, merge, delete a person (their past lines show "Speaker N" again), or "Forget all voices". Settings › Speakers turns "Tell speakers apart" on or off.
- **Names in summaries, Tasks and slides.** The summary and slides use real names for to-do owners; "Add to Tasks" marks someone else's to-do "For Amy"; the slides' details list the speakers; search finds a meeting by a speaker's name.
- **Split here.** When correcting a line, split it at the cursor, then give the second half another speaker.
- **Find speakers for older meetings.** Meetings recorded before this update can be given speakers with "Find speakers"; "Find speakers again" (optionally "about N people") redoes it while keeping your corrections and the names you set.
- A tip on the Meetings and new-meeting screens: online calls recorded in Teams, Zoom or Meet and imported give clearer speakers.

### Changed
- **Decisions show who agreed.** Summary decisions and slides say "agreed by Mr Tan, Amy" when the meeting has speakers.
- Backups include people, voice memory and the "Tell speakers apart" setting; text exports never include voice data.

## 1.1.1

Meeting summaries and slides, written on the phone.

### Added
- **Meeting summaries.** After a meeting is transcribed, the phone's own AI model writes an overview, the main points and the to-dos (for a meeting: key points, decisions, to-dos, open questions; for a lecture: key ideas, definitions, revision questions). Nothing leaves the phone. Long meetings are summarised in parts and the progress shows "Writing summary · part 2 of 5"; a quick note recorded meanwhile goes first, and the summary carries on afterwards.
- **In the meeting's language.** English, Chinese (Simplified) or both mixed are written as spoken; choose English or 中文 under Summary language to have it written in one language.
- **Edit the summary.** Change, add or remove any point. "Write again" replaces it (asking first if you changed it), and you are told when the transcript was corrected after the summary was written.
- **To-dos to Tasks.** "Add to Tasks" per to-do, or "Add all to Tasks"; the owner and the meeting go in the task's notes and a spoken due date ("Friday", "下周三") becomes the task's date. A to-do is never added twice.
- **Editable PowerPoint slides.** "Make slides" writes a .pptx with the title, overview, a mind map, one slide per section, a to-dos table, bookmarks, photos and details. Every word is real text you can edit in PowerPoint or WPS; the file is saved in Documents › Voi2Tx › Meeting Notes, so it shows up when the phone is connected to a PC, and Share sends it to WhatsApp, email or Drive.
- Search finds meetings by their summary, and backups and exports include summaries.

### Changed
- **"Download & Update".** On the update page one tap now downloads the update, checks it and opens Android's install prompt (Android still asks you to confirm). "Install update" stays in case you want to finish later.

## 1.1.0

Meetings: long recordings and lectures get their own section, separate from quick notes.

### Added
- **Meetings section.** Tap Meetings on the home screen. New meeting asks the type (Meeting, Lecture or Other) and an optional title; without one it is called, for example, "Meeting · 20 Dec, 2:15 pm". Meetings never show in "Just captured" or the Inbox, and AI sorting leaves them alone.
- **Bookmarks and photos while recording.** Tap Bookmark to mark a moment, or Photo to take a picture with the phone's camera; both are placed at that moment in the recording (pauses not counted). Add or change a bookmark's note, or delete it, afterwards. A one-time tip reminds you to turn off Moving picture in the camera so the sound keeps recording while you take photos.
- **Import audio.** Bring in a recording made elsewhere (m4a, mp3 and other audio files, up to 2 GB). It is copied into Voi2Tx and transcribed in the background.
- **Listen back.** Each meeting has a player with speeds 0.8×, 1×, 1.1×, 1.25×, 1.5× and 2× (the last one chosen is remembered), and −10 −5 ▶ +5 +10 +20 second buttons. It carries on from where you stopped, keeps playing with the screen off with controls in the notification, and tapping a transcript line or bookmark plays from there.
- **Transcript by time.** The transcript shows the time of each line, with bookmarks and photos in place. Correct a line (or empty it to remove it); "Restore original" brings back what speech-to-text wrote. Copy or share the whole transcript with its times. Meetings keep up to 400,000 characters of transcript.
- **Search finds meetings** by title, bookmark notes and transcript.
- A Summary tab is in place; summaries arrive in the next update.

### Changed
- **Quick notes are transcribed first.** A meeting being transcribed pauses at the end of its current 5-minute piece when a quick note is waiting, then carries on from where it stopped. The meeting shows "Waiting · 63%" meanwhile.
- **Backups always include meeting recordings**, whatever "Include recordings" is set to, and their audio is never removed by the "keep audio for" setting. The Backup screen shows how much space they take.

## 1.0.5

### Fixed
- **Crash when opening a file chooser, the camera or a permission prompt.** "Save a diagnostics report" closed the app, and so could taking or picking a photo, backup, restore, export, importing a model and permission requests. The library behind fingerprint unlock was too old for the rest of the app; it is now current. Found with the crash details added in 1.0.4.

## 1.0.4

### Added
- **Crash details.** When Voi2Tx crashes, it now saves where in its code the error happened (never what you said or typed). Settings → Diagnostics shows the latest one under "Why the app last closed", with "Copy crash details" to paste it to whoever is helping you. The last three are kept, and the diagnostics report includes them.

### Fixed
- "Why the app last closed" said "while open" when the app was really in the background with its transcription or recording notification showing. It now says "while on screen", "in the background, notification showing" or "in the background".

## 1.0.3

### Fixed
- **Transcription time.** A recording whose transcription began in 1.0.1 showed an impossible time such as "499354 h 25 min so far". It now counts from when 1.0.3 picked it up.

### Added
- **Why the app last closed.** Settings → Diagnostics shows the last three times Android closed Voi2Tx and why (for example "Closed by the phone to free memory", "The app crashed" or "Stopped by the phone"), when, whether it was open or in the background, and how much memory it used. The saved diagnostics report includes the same, with any text that is not a system word removed. Needs Android 11 or later.

## 1.0.2

Housekeeping for quick capture.

### Added
- **Delete by swiping.** Swipe a recording, note or photo in "Just captured" from right to left to delete it. "Deleted · Undo" shows for 5 seconds; after that its audio or photo is removed from the phone. If notes or tasks were already made from it, you are asked whether to delete them too (they are kept unless you tick the box). TalkBack users get the same Delete as an action on the row.
- **Play or read.** Tap a voice recording to open it: play and pause with a position bar, and read its transcript, which you can select, copy or share.
- **Stop and restart transcription.** "Stop transcribing" in the same panel cancels it and keeps the recording; "Transcribe" starts it again and reuses the pieces already done. "Try again" appears if transcription failed.

### Changed
- **Transcription progress on Home.** A transcribing recording shows a small spinner, and under it the progress and time so far, for example "40% · 12 min so far". The time counts from when its transcription first started, even across restarts.

## 1.0.1

Long recordings now finish transcribing even when you leave the app.

### Fixed
- Transcription runs with a pinned "Transcribing recordings" notification showing its progress, so Android keeps it going after you leave the app. (Before, Android could stop it after a few minutes, and on phones with strict battery management, such as Honor, a long recording could keep starting again and not finish.)
- Progress is saved after every 5-minute piece of a recording. If the transcription is stopped anyway (phone restart, battery saver, the app being closed), it continues from the last finished piece instead of starting again from the beginning. Saved progress is only reused with the same speech model, language setting and audio, and is deleted once the transcript is stored.
- After the phone closes the app in the middle of a transcription, it resumes as soon as the app runs again, instead of waiting 30 minutes.
- 3 new tests: continuing a long recording after a stop, not reusing progress after the language changes, and resuming after the app was killed.

A recording that was already stuck resumes after you update: open the app once, and it continues in the background with the notification.

## 1.0.0

The first production release. Same features as 0.10.0, now as the real app.

### Changed
- Signed with the project's release key, and published as a full release instead of a development pre-release. Every later version is signed with the same key, so it installs over the previous one and keeps your notes, and the in-app update check can install it.
- The app ID `com.jyhklam.voi2tx` is now fixed. The production app installs alongside the old development app (`com.jyhklam.voi2tx.dev`); move your notes across with Backup and Restore (see README, Install on your phone).
- The release workflow refuses to publish a 1.x version without the signing key, rather than falling back to an unsigned development build.

### Known limitations
- Not yet tested on a phone; the open on-device checks are listed in docs/RELEASE_READINESS.md.
- Asking the assistant by voice is not built yet.
- Backups are not encrypted.

## 0.10.0 (development build)

Build phase 10 (release preparation). Accessibility and build-safety polish, and an honest list of what is left before V1.0.

### Added
- Accessibility checks on Home (T23): every action is labelled for screen readers and is at least 48 dp, at double font size and in dark mode, and the record button stays on screen.
- docs/RELEASE_READINESS.md: each acceptance case (T01 to T25) with its automated tests and the on-device checks still needed, the release blockers and the known limitations.

### Changed
- Dark mode no longer flashes a light screen while the app starts: the window theme follows the phone's dark setting.
- Choice lists (audio retention, topic privacy, a topic's keep-audio period) are announced as radio buttons with their selected state, and each row is one 48 dp target.
- Small tappable rows (storage folders, the topic summary) are at least 48 dp tall.
- CI and release workflows use GitHub Actions pinned to exact commits, and the Gradle download is checked against its published SHA-256.
- The test retry in CI is gone: tests no longer download anything while running, so a failure is a real failure.

### Known limitations
- Not a V1.0 release: the production app ID, a signing key and on-device testing are still needed (see docs/RELEASE_READINESS.md).

## 0.9.0 (development build)

Build phase 9 (controls). Lock the app, and see how it is running without anything leaving the phone.

### Added
- App lock (Settings, Privacy and app lock), off by default. When on, Voi2Tx asks for the phone's own fingerprint, face or screen lock at start and after it has been in the background for 30 seconds, 1, 5 or 15 minutes (1 minute by default). Turning it on first checks that the phone's lock works, and if the phone's screen lock is later removed the app lock turns itself off rather than lock you out. Turning or unfolding the phone does not lock it. (R15)
- While locked, the lock screen covers everything (also for screen readers) and offers only Unlock and quick capture: Record a quick note, or Stop and save while recording. On Android 13 and later the app's preview is hidden from recent apps while the lock is on. (R15)
- Diagnostics (Settings, Diagnostics): a master switch and one switch each for performance, logs, usage counts and technical details, all off by default. Each writes only to its own folder, only while both switches are on, and stops at once when turned off. Every value is filtered: only numbers, true/false and short codes such as model names and error types are kept, and anything that looks like a key is dropped, so notes, transcripts, prompts, places and keys cannot be recorded. Logs are capped at 20 MB; performance data at 7 days and 50 MB. (R16)
- Instrumented: speech-to-text (model load and transcription time, failures by category), AI sorting (time, failures by category), search (time, number of results), the assistant (time) and captures (counts).
- Save a diagnostics report: the app and Android versions, processor type, switch settings, folder sizes, saved benchmarks and what was collected, each line checked again on the way out. Clear removes everything collected and any saved benchmarks; notes, history and pending work are untouched. Nothing is ever sent anywhere. (R16)
- Speed benchmark: times each installed model on fixed made-up input (ten seconds of tones for speech-to-text, one fixed prompt for the language model, eight fixed sentences for meaning search). Speed only, never your notes. Results are forgotten unless you keep them or save a report.
- 7 new tests: nothing written while off, each category in its own folder, stopping when turned off, caps (T18); a provider key and note text never reach logs, backups, exports or reports (T17); report contents, clearing and the benchmark (T19); instructions inside a note cannot change records, with an invented topic, cut-off JSON or a new topic (T24); the app lock timing.

### Changed
- Tests no longer download Robolectric's Android runtime while running; it is fetched and cached by Gradle with the other dependencies. (A network failure there stopped the first 0.8.0 CI run.)

### Known limitations
- The app lock hides your notes from someone holding your unlocked phone; it does not add encryption. Your data is protected by Android's app sandbox.
- Not yet tested on a phone.

## 0.8.0 (development build)

Build phase 8 (maintenance). Keep the phone tidy, back everything up, move to another phone, export, and update the app.

### Added
- Audio retention (Settings, Storage and audio retention). Processed recordings are removed 7 days after processing by default; choose right after processing, 1, 7, 30 or 90 days, or until you delete them. A recording is only eligible once its original transcript is saved and nothing about it is recording, queued, failed, waiting for review or playing; queued AI sorting also keeps it while AI is switched on. Transcripts, notes, photos and topics are never removed. (R13)
- Each topic can keep its audio for its own period (topic menu, Keep audio); when a recording is in several topics, the longest period wins. Each recording can be kept on its own (Keep this recording, on the note's source). A removed recording keeps its record and shows when the audio was removed. Topic changes are recorded and undoable. (R13)
- Removal runs on start and once a day. It re-checks each recording in the same transaction as it marks it removed, then deletes the file; a file left behind by a crash is deleted on the next run. (R13)
- Storage explorer: space by folder (each byte counted once: storage folders, database with its log files, cache, other app data), drill-down into subfolders, the installed app reported separately, a temporary-cache clear that leaves files changed in the last 10 minutes, and "Remove processed recordings now" with a preview of how many and how much. Models are managed from their own screens and the database is never deleted from here. (R13, R16, T14)
- Backup: an unencrypted ZIP to a place you choose with Android's file picker, with a clear warning. It holds a consistent database snapshot (SQLite VACUUM INTO, or the file and its log copied while writes wait on older Android), photos (on by default), recordings (optional), non-secret settings, and a manifest with format and app versions, database version, counts and the size and SHA-256 of every file. Never included: models, search data (rebuilt after restore), caches, logs and the provider key. Running jobs are reset and leases cleared in the copy. (R14)
- Restore: the file is copied into app storage and checked before anything changes: it must be a Voi2Tx backup, not from a newer format or database version, every file must be listed in the manifest, have a safe name inside the photo or recording folders, and match its size and SHA-256. The database is checked without Room first (so a damaged file can never be replaced by an empty one), then opened in staging, where an older backup is migrated. You see what the backup holds before deciding. (R14, T16)
- Confirming restarts the app and swaps the data before the database is opened. A journal records each step; an interrupted swap, data that fails its check, or restored data that does not open after two starts are rolled back to your previous data, which is kept until the restored data opens. This phone's installed models are kept. Recordings and photos not in the backup are marked removed and their pending transcriptions cancelled. After the restore, search is rebuilt, reminders are set again and the provider key must be entered again. (R14, T15, T16)
- Export: topics, notes and history as Markdown; every record with its links as JSON; tasks and reminders as CSV (with formula-looking cells defused). All with dates and IDs. (R14)
- Updates (Settings, About): checks the GitHub releases only when asked, downloads the matching APK over HTTPS, checks its size and SHA-256 against the release's checksum list, then checks the package name, that the version is higher and that it is signed with the same key as the installed app, and opens Android's installer for you to approve. Development builds are signed with a temporary key each time, so Android cannot install one over another; the screen says so instead of failing. (Build and Release §3)
- 20 new tests: retention rules, topic and recording overrides, manual purge, crash clean-up (T13); storage counting, drill-down and cache clearing (T14); backup contents, restore onto another phone with counts, links, history, media and models, an older-version backup migrated in staging, eleven kinds of bad or hostile archives, an interrupted swap, restored data that never opens, a restore checked by another app version (T15, T16); upgrades from every earlier database version with records intact (T20); exports, version comparison and update checksum checks.

### Known limitations
- Backups are not encrypted (by design for V1.0); keep the file somewhere safe.
- There is no automatic backup; backups are made by hand.
- Development builds cannot update each other in place (different temporary signing keys). Signed releases can, once a signing key is set up.
- Not yet tested on a phone.

## 0.7.0 (development build)

Build phase 7 (search and the assistant). Find anything you captured, by its words or by its meaning, and ask questions about your own notes.

### Added
- Search, from the magnifier on Home: notes, tasks, topics (including their aliases) and your recordings' transcripts. Results appear as you type. Each result opens its record, and has the mic and type buttons to add to it directly. (R02, R10)
- Word search needs no model and works offline in every language. Chinese and Japanese are matched character by character, so "水管工" finds "打电话给水管工"; English and Malay words also match by their beginning ("plumb" finds "plumber"). If no record has every word, records with some of them are shown, and the screen says so. (R10)
- Filters: type (note, task, idea, decision, question, event, capture, topic), open or done tasks, last 7 or 30 days or year, and a topic (including its subtopics). (R10)
- Meaning search (optional): download the search model, Multilingual E5 Small (MIT licence, 132 MB, pinned and checked by SHA-256 like the other models) in Settings, Search. It runs on the app's llama.cpp library on the phone and finds notes by meaning across languages. Word and meaning results are merged; results found only by meaning are labelled Related. (R05, R10, R11)
- The index follows every change (new notes, edits, deletes, topic renames) and can be rebuilt from Settings without touching your notes. Meaning vectors are made in the background. Switching search model keeps the old vectors until the new model has indexed everything, so the two are never compared, and word search keeps working throughout. (R10, R11, T12)
- Assistant tab: ask about your notes by typing. Answers are written only from matching records, list the records they used as tappable sources (cited ones first), and say "Not found in your notes" when the records do not answer the question. The model can only cite records it was given; anything else is removed from the answer. Conversations are kept and can be reopened or deleted. The assistant only reads; it never changes anything. (R10, PRD Assistant)
- The assistant uses the AI choice from Settings, AI: this phone or your provider. With AI off it shows the closest notes instead of an answer. Private topics are never sent to a provider and Approved-server topics only to your own server; the answer says how many matching notes were held back. Notes are fenced as data, and the model is told never to follow instructions inside them. (R15)
- Sorting and the assistant take turns with the on-phone language model, so only one copy is ever in memory.
- Database schema version 7: search index (documents, full-text table, vectors) and assistant history, through a non-destructive auto-migration. (R17)
- 21 new tests: word search in English, Chinese and Malay, prefixes, edits and deletes, filters, broadening, capture/entry de-duplication, privacy data, meaning search across languages, stale vectors, model switches with an interrupted re-index, rebuild, passage splitting; and for the assistant, citation checking, "not found" answers, privacy for cloud, self-hosted and on-phone use, AI off, failed answers, conversation history and prompt fencing. Plus opt-in tests with the real E5 and Qwen3 models. (T10, T12)

### Measured
- On the build machine (x86-64, 4 threads, not a phone), through the app's own llama.cpp bridge:
  - The E5 search model matches the official ONNX export of the original model: cosine similarity 0.9986 to 0.9997 on seven test sentences in English, Chinese and Malay.
  - Embedding took about 11 ms per note and 14 ms per query.
  - On 16 synthetic notes and 16 queries in English, Chinese and Malay, the right note was first for 11 and in the top three for 13. English queries did best. Chinese or Malay questions about English notes ranked the right note third or fourth, because the model favours notes in the same language. Word search covers exact words in any language.
  - Qwen3 1.7B answered "When is the plumber coming?" from two notes in about 4.6 seconds, correctly, citing the right note. Asked for a passport number that no note has, it said the notes do not say (about 5.6 seconds).
- Phone speed has not been measured yet.

### Known limitations
- Questions are typed; asking by voice is not built yet.
- The assistant answers questions only. It cannot yet change records for you (for example "mark the plumber task done"); use the normal screens for that.
- Meaning search ranks same-language notes higher; mixed-language collections rely more on word search.

## 0.6.0 (development build)

Build phase 4 (AI sorting). Saved notes and transcripts can now be filed for you, on the phone or with a provider you choose.

### Added
- Settings, AI sorting, with three choices: Off (the default), This phone, or Provider. Nothing is sorted or sent anywhere until you choose. (R10, R15)
- On-phone AI with llama.cpp v1.1.1 (MIT licence), built into the app as a second native library. Three Qwen3 models (Apache-2.0) to download: 0.6B Lite (640 MB), 1.7B Balanced (1.1 GB, recommended) and 4B Advanced (2.5 GB). They are pinned and checked by SHA-256 like the speech models, and become active only after a short test run. (R10, R11)
- Providers: Anthropic, Gemini, or any OpenAI-compatible server (for example OpenAI, or Ollama behind HTTPS). You enter the model ID and API key; the key is encrypted with a key held in the Android Keystore. HTTPS only. A Test button checks the setup with a made-up sentence, never one of your notes. Switching to a provider asks for confirmation. (R10, R15)
- What the AI does: it splits a capture into entries (note, idea, task, decision, question, event, progress), picks topics from your existing ones, and reads dates such as "tomorrow at 10" relative to when you spoke. A reminder is set only if you asked for one. (R05, R06, R09)
- Strict checking: local models must answer in a fixed format (a grammar), providers in a fixed JSON schema, and every answer is checked again. The model sees topics only as short labels (t1, t2…), so it cannot invent or touch anything else. Bad answers are retried up to three times and never change anything. (R16)
- Applied by itself only when it is clearly right: every topic is one you already have, it is named in what you said (or you recorded inside it), and nothing was marked unsure. Otherwise the suggestion waits in the Inbox with the reason, to Accept, Edit or Dismiss. New topics are created only when you accept. Everything the AI adds can be undone. (R06, R07)
- Notes made inside a topic are already filed there; the AI only adds tasks it finds in them. Notes you filed by hand are never re-sorted. (R06)
- Privacy: topics marked Private are never sent to a provider, nor are notes recorded inside them; topics marked Approved server go only to a server you marked as your own. Recordings and photos are never sent. (R15)
- Database schema version 6: AI suggestions, through a non-destructive auto-migration. (R17)
- Tests for the validator, the provider request formats and error handling, the sorting rules, privacy filtering, retries, undo, and per-task model activation, plus opt-in tests that run a real Qwen3 model through the app's llama.cpp bridge. (T06, T07)

### Measured
- On the build machine (x86-64 CPU, 4 threads, not a phone), through the app's own llama.cpp bridge and prompt, for "Remind me to call the plumber tomorrow at 10am about the kitchen sink leak" with topics Home (alias kitchen) and Work:
  - Qwen3 1.7B Balanced answered in about 23–25 seconds: a task, due 17 December 10:00, with a reminder. Correct, except that it also picked Work.
  - Qwen3 0.6B Lite answered in about 13–18 seconds: a task with a reminder, but it missed the date and also picked Work.
  - Both answers passed the validator. Because Work is not named in the note, the safety rule held both back for review instead of filing them; small local models often add extra topics, so expect more Inbox suggestions on the phone than with a provider. Phone speed has not been measured yet.

### Changed
- Typed notes are now queued for AI sorting as soon as they are saved (they wait untouched while AI sorting is off).
- The APK is larger because of the second native library.

### Known limitations
- On-phone AI needs the same 64-bit ARM processor features as speech-to-text. Phone speed has not been measured yet.
- Small local models make mistakes, which is why unclear results wait for you. The Lite model is noticeably weaker than Balanced.
- Provider addresses must use HTTPS; a home server without HTTPS cannot be used yet.

## 0.5.0 (development build)

Build phase 3 (models and speech-to-text). Recordings are now transcribed on the phone.

### Added
- Speech-to-text on the phone with whisper.cpp v1.9.6 (MIT licence), built into the app as a native library for 64-bit ARM phones. Nothing you record is uploaded. (R03, R11)
- Settings, Speech-to-text models: Whisper Tiny, Base (recommended) and Small, multilingual, quantised (q5_1). Download, use, switch back to the previous model, or remove. The app has no models built in; you choose what to download. (R11)
- Trusted downloads: each model comes only from the Hugging Face repository ggerganov/whisper.cpp at a pinned revision, over HTTPS. Its size and SHA-256 must match values built into the app before it can be used. A mismatching file is deleted. (R11, R16)
- Downloads resume where they stopped, wait for Wi-Fi by default (can be turned off), check free space first, and continue in the background. (R11)
- A model becomes active only after a short test transcription works. If that fails, the previous model stays in use. Installed models are checked on every start and never downloaded again after an app update. (R11)
- Import a whisper.cpp model file you already have. A file identical to a listed model is recognised as that model; any other file is marked as of unverified origin and is used only after you confirm. Files that are not whisper.cpp models are refused. (R11)
- Recordings waiting from earlier versions are transcribed once a model is in use. Each recording is transcribed once, even if the app is closed mid-way; failures are retried three times (after 1, 4 and 16 minutes) and can then be retried by hand. The recording itself is never changed. (R03, R12)
- Language: Auto (detected per recording), English, Chinese or Malay. Transcripts stay in the spoken language and are never translated. (R03)
- Transcripts show on Home and on the entry page. Edit a transcript to correct it; the correction is saved as a new version and the original stays one tap away. (R03, R08)
- Recording inside a topic or entry fills that entry with the transcript once it is ready. Inbox filing uses the transcript. (R02, R06)
- Database schema version 5: model inventory and transcripts, through a non-destructive auto-migration. (R17)
- 31 new tests: model download, resume, restart, checksum failure, low disk, unsupported phone, activation, rollback, removal, import and start-up checks; the transcription queue (waiting, restart mid-job, stop, retry with backoff, editing, chunking long audio, missing audio); and the resampler. 79 run in CI, plus 3 opt-in tests that ran the real engine on the build machine. (T04, T05, T11)

### Measured
- On the build machine (x86-64, not a phone), Whisper Base transcribed whisper.cpp's 11-second English sample correctly in 4.3 seconds, after a round trip through the app's 44.1 kHz to 16 kHz resampler. Phone speed and Chinese/Malay accuracy have not been measured yet.

### Changed
- The app now has the INTERNET permission, used only to download the models you choose, and a data-sync foreground service type for downloads and long transcriptions.
- The APK is about 13 MB (was 10 MB) because of the speech-to-text library.

### Known limitations
- On-device speech-to-text needs a 64-bit ARM phone with ARMv8.2 half-precision and dot-product instructions (most phones from 2018 onward, including the Honor Magic V3). Other phones keep recordings but show speech-to-text as unavailable.
- Live (while-you-speak) transcription is not included yet.
- AI sorting of transcripts comes in the next phase; they wait in the queue until then. (Done in 0.6.0.)

## 0.4.0 (development build)

Build phase 6 (tasks and reminders). Everything works without AI.

### Added
- Tasks tab: Planned (overdue, today, upcoming, no date), By topic, and Completed views. Tick a task to complete it; Undo puts it back. (R09)
- Tasks have a title, notes, priority, topics, a due date with or without a time, subtasks, and a repeat rule: daily, weekdays, weekly on chosen days, monthly or yearly, every N. Completing a repeating task moves it to its next date. (R09)
- Reminders on a task or on their own. Each one fires as a notification with Done, Snooze 10 min and Snooze 1 h. Tapping it opens the task. Reminders less than 30 seconds in the future are refused. (R10)
- Reliable timing: exact alarms are used when Android allows them. Otherwise the Tasks tab says reminders may be a few minutes late and links to the setting. Settings shows the exact-alarm status. (R10, R16)
- Reminders survive restarts. After a reboot, app update, clock change or time-zone change, every alarm is set again. Reminders missed while the phone was off are shown once in a summary notification instead of firing late one by one. (R10)
- Times are stored with the time zone they were set in, so "9:00" stays 9:00 local time after travel. (R10)
- Contextual capture: typing inside a topic or a task can file the text as a task (as a subtask when typed on a task). The Inbox can file a capture as a task. (R02, R06, R09)
- Database schema version 4: recurrence, task and reminder tables, added through a non-destructive auto-migration. (R17)
- 23 new tests for recurrence rules (month ends, leap years, weekdays), due dates in the capture time zone, snooze, completion of repeating tasks, stale alarms, reboot reconcile, no duplicate alarms, undo, and filing a typed capture as a task. 51 tests in total. (T08, T09)

### Known limitations
- Notifications need the notification permission, which is asked when you first add a reminder.
- Honor's battery manager (MagicOS) can still delay or block alarms for apps it puts to sleep. If reminders arrive late, set Voi2Tx to "Manage manually" with auto-launch allowed in Settings, Battery, App launch.
- AI does not create tasks from recordings yet (phase 4).

## 0.3.0 (development build)

Build phase 5 (knowledge): topics, entries and the Inbox, all working by hand before AI arrives.

### Added
- Topics tab: a hierarchy of topics and subtopics with expand and collapse, Active, Completed and Archived filters, and a mic and type button on every row that records or types straight into that topic. (R02, R07)
- Topic page: your own summary, other names (aliases), subtopics, related topics, and everything in the topic, filterable by type (note, idea, decision, question, event, progress). A capture bar stays pinned at the bottom. (R07, R08)
- Topic actions: rename, move under another topic (moves that would create a loop are refused), pause, complete, archive, reactivate, privacy setting (flexible, approved server, or private), and merge with a preview of what moves. (R07, R08, R15)
- Entry page: text, type, source recording (playable), photo count and place, the topics it is in (add or remove), entries appended to it, and its change history. Edit keeps the old version; delete is a recoverable tombstone. (R08)
- Decisions: replace with a newer decision (the old one is kept and marked replaced), mark rejected, mark uncertain, or mark current. (R08)
- Contextual capture: recording or typing inside a topic files the capture there; recording or typing on an entry appends to it. The topic or entry is stored before any audio is written, so the link survives the app closing. (R02, R07)
- One entry can sit in several topics without being copied. (R07)
- Inbox: captures not yet in a topic, with a badge on Home only when there is something to sort. File each one as a type into one or more topics, or create a topic on the spot. (R06)
- Undo: every change shows Undo straight away, and History lists recent changes with Undo, including merges. (R06)
- Database schema version 3: topics, relations, aliases, entries, entry-topic links, decisions, revisions and activity, added through a non-destructive auto-migration. (R17)
- 11 new tests for hierarchy rules, renames, links, edits, deletes, decisions, merge and undo, contextual capture and the Inbox. 28 tests in total. (T06, T07)

### Known limitations
- Topic summaries are your own text for now. AI-generated summaries come with AI processing.
- Tasks and reminders are not here yet (phase 6).

## 0.2.0 (development build)

Build phase 2 (capture), completing it.

### Changed
- Home: the record button now sits in the exact centre of the screen, with "Tap to record" and the hint above it. Quick actions and recent captures sit below it. On short screens the button shrinks so the text still fits. (R01, R02)

### Added
- Photos: take one with the camera app or pick from the gallery, either on its own (Home, Photo) or attached to a recording you just saved. Photos are copied into Voi2Tx's private storage, so deleting the original does not lose them. No camera or storage permission is needed. (R05)
- Places: add where a capture was made after recording, as a typed label, a one-off approximate location, or both. Location permission is asked only when you tap "Use current location", and the app never tracks location in the background. (R05, R16)
- Quick capture from outside the app: a home-screen widget (Record and Type), a Quick Settings tile ("Record note"), and long-press shortcuts on the app icon. (R01)
- Settings: recording format, quick-capture help, permission status with a link to Android settings, measured storage use by category, the processing queue, and version information. Everything shown is real. (R13, R16)
- Processing queue: every saved recording and note gets a durable job (speech-to-text or AI sorting), with an idempotency key so it is never queued twice. Jobs wait safely until speech-to-text and AI arrive in later phases. (R06, R12)
- Database schema version 2: adds `location` and `job` tables through an automatic, non-destructive migration from version 1. (R17)
- Tests run on the JVM with Robolectric: saving before AI, crash recovery, discard, camera and gallery photos, places, the queue, the v1 to v2 upgrade with data intact, and the centred Home layout. 17 tests in total. (T02, T03, T14, T22, T23)

### Known limitations
- Still not tested on a physical device. Camera, gallery, location, widget and tile need checking on the Honor Magic V3.
- Development pre-releases are signed with a key that changes between builds, so Android refuses to install 0.2.0 over 0.1.0. Uninstall the old version first (this deletes its test data), or set up the signing secrets described in the README so future updates install in place.
- Photos and places can be added only right after recording or as a new photo capture. Adding them to older captures comes with the capture detail view.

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
