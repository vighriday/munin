# Privacy

Munin exists to remember what you watched, so it has to read your screen. This document explains exactly what it reads, what it never reads, what may leave the phone and when, how stored data is protected, what you control, and where the current code falls short. It describes the code as it is today. Anything unproven or incomplete is marked as such.

## Summary

- Munin reads only the Reels player in Instagram and the Shorts player in YouTube, and only while you have capture switched on.
- It never acts inside another app: no taps, typing, scrolling or gestures. A build check enforces this.
- In Sealed mode, the default, it contacts nothing. In Balanced or Boost it talks to Firebase, and a creator's public caption may be sent to Gemini through Firebase AI Logic for a summary, a card or a translation, but only when its topic is known not to be sensitive. Your searches, your watch history, your habits and every image stay on the phone in every mode. When you ask for an on-device model, it also contacts that model's host.
- Every request that may leave the phone is written to an encrypted ledger first, with the exact text, its size and its SHA-256 digest. If that record can't be written, the request isn't made.
- Memories are kept in an encrypted database whose key is protected by the Android Keystore.
- You can stop capture, switch either app off, set a retention window, delete memories, lock the app and make encrypted backups.

## What Munin reads

### The mechanism

Munin reads the screen through an Android accessibility service, the same API that screen readers use. Its configuration (`recorder/src/main/res/xml/accessibility_service_config.xml`) limits it to two packages:

- `com.instagram.android`
- `com.google.android.youtube`

The system only delivers events from those two apps: window content changes, window state changes and scrolls. The service may read window content and view ids. It does not declare `canPerformGestures`, so the system wouldn't let it dispatch gestures even if code tried.

### When it reads

- **Off until you turn it on.** Capture starts only after you grant the accessibility permission *and* press Start capture. Granting the permission alone reads nothing.
- **Stop means stop.** After Stop capture, the service stays bound, because Android has no per-app accessibility switch, but it returns from every event without reading anything. The one exception exists only in debug builds: a structure dump that a developer arms by hand records the layout of the next few windows, with all text redacted.
- **Per-app switches.** Turning an app off in Settings makes the service ignore that app's events before it reads anything, so nothing from that app is read at all. Until the saved setting has loaded, no app is read.
- **Visible while running.** A notification with a Stop button is shown for as long as capture is on. Capture won't start while Android is blocking that notification, stops if it gets blocked later, and puts the notification back if you swipe it away.
- **After a reboot or a restart of the app's process**, capture resumes only if it was on before, and only with its notification. If Android refuses, capture stays off and Munin posts a "Capture paused" notification you can tap to resume. A reboot never switches it on.

### Which screens

Inside the two apps, every screen is off-limits unless Munin can prove it is looking at a Reels or Shorts player. Each snapshot goes through these checks, in this order:

1. Comment-sheet markers: denied.
2. Chat, DM and inbox markers: denied. This covers a reel shared inside a DM, which reuses the player's widgets.
3. Story markers: denied. On Instagram these are the story viewer's ids; in either app, the story viewer's own wording ("name's story, 1 of 27"). A caption that merely mentions a story is not a marker.
4. Text shaped like chat: a node that is only a chat status ("Seen", "Seen 2h ago", "Typing…", "You sent a reel"), a line ending in a chat time ("· 5m"), or two "name: message" lines. A status word inside a caption, or a single caption like "Ingredients: 2 eggs", is not chat.
5. Feed markers: denied. YouTube's browse labels ("Subscriptions", "Search YouTube") count only when no Shorts player is on screen, because the Shorts tab shows the nav bar beside every Short.
6. On YouTube, an open text-input field or comment-box wording next to the Shorts player: treated as a comment sheet and denied.
7. Positive proof of a player. On Instagram that is the clips media container plus the clips author component; on YouTube, the Shorts progress bar plus a channel reference. Only this passes.
8. Anything else: denied.

Because the deny checks come first, a screen showing both a player and a chat marker is denied. The same classifier runs twice, once in the service and again inside each app's adapter.

More rules apply on top of the classifier:

- Only nodes the system reports as **visible** are considered. Instagram keeps its other tabs, including the inbox, mounted off-screen, and those are ignored.
- Even on a confirmed player, the window is skipped if any field is a password field, a keyboard or a text-entry widget, or contains the words "password", "OTP" or "CVV" (as whole words, so "hotpot" is not a code) or phrases such as "card number". Instagram's resting comment box, which shows only its hint until you type, does not count as a text-entry widget; once anything is typed in it, the window is skipped.
- After a chat screen, the player is refused until you swipe to another reel, because a reel opened full-screen from a chat may show no chat marker. At worst one reel is missed.

### What it takes from a reel

From a confirmed player, the app's adapter takes:

- the creator's handle,
- the caption, fixed within the reel's first two seconds; after that it can only grow into the fuller text you reveal behind "… more", so a comment sheet or menu opened over the reel never becomes its caption,
- the music line,
- visible counts such as likes and comments,

plus timing: when the reel appeared and left, whether you replayed it, and how fast you scrolled away. From these, Munin builds the watch span (dwell bucket and attention score) and the memory (summary, topic, structured fields and a sensitivity category).

### What it never captures

- DMs, chats and message inboxes, including reels shared inside a conversation
- Stories
- Comment threads and comment boxes
- Feeds, search and browse screens, and profiles
- Regular YouTube videos, as opposed to Shorts
- Any other app
- Audio and images. The accessibility service sees text, not pixels.

### Optional: screen reading

A second capture source, built to read text that appears inside the video itself, is in the code but not offered in the app. The setup console shows no switch, consent row or stop button for it, because it can't read anything yet. When it is offered, it will be off by default, have its own switch, and ask for Android's screen-capture consent every session; declining will leave it off, and a notification will show while it runs.

Each frame first passes the same screen and sensitive-field checks. Blanked, DRM-protected surfaces are skipped. Frames are processed in memory and discarded, and only derived data (recognized text lines and a 512-dimension vector) is ever stored. No image is saved.

**Status:** OCR is still a placeholder that returns no text, the vision model has no install path, and this tier hasn't run on a phone. It stores nothing, and the app doesn't offer to turn it on.

## It never acts

The accessibility service only reads. There is no code in the app that taps, types, scrolls, performs a node action or dispatches a gesture in another app, and the service configuration doesn't ask for permission to perform gestures.

A Gradle task, `t3Guard`, enforces this. It runs with `check` and before every module's build, scans every Kotlin source file (comment lines excluded) and fails the build if it finds:

- `dispatchGesture` or `GestureDescription`
- `performAction(` called with an `ACTION_…` or `AccessibilityAction.…` argument

Lifting the ban would mean visibly editing that task, rather than slipping the capability into an unrelated change.

The God View screen lists the controls the current reel *advertises*, for example that a button can be clicked. Building that list reads each node's advertised actions and performs none of them. The list is plain data with no path back to the live screen, it is only built for screens that passed both capture checks, and any label longer than 48 characters is replaced by its length and a short fingerprint, so a message can't travel through it.

## What is sent, and when

### Permissions

These are the permissions in the app's merged manifest:

| Permission | Why |
| --- | --- |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | The capture service runs in the foreground while capturing |
| `FOREGROUND_SERVICE_DATA_SYNC` | A model download shows its progress |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | The optional screen-reading service |
| `POST_NOTIFICATIONS` | The capture notification |
| `RECEIVE_BOOT_COMPLETED` | Resuming capture after a reboot, if it was on |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | The optional app lock (added by AndroidX Biometric) |
| `WAKE_LOCK` | Background work (added by WorkManager) |
| `app.munin.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | A signature-level permission AndroidX adds to protect the app's own receivers |

Accessibility access is a separate grant that you give in system settings.

### Network

- Munin holds `INTERNET` and `ACCESS_NETWORK_STATE` for Firebase (AI Logic, App Check and Remote Config) and for downloading an on-device model when you ask. Firebase is initialized in code; its automatic startup provider is removed from the manifest, so nothing starts on its own.
- **Privacy modes.** Settings offers Sealed, Balanced and Boost.
  - **Sealed** is the default until you choose otherwise. In Sealed, no Firebase cloud app exists and nothing is contacted: choosing Sealed shuts down one that was running, and cancels a fetch in flight.
  - In **Balanced** or **Boost**, a build that carries a Firebase project fetches its AI settings from Firebase Remote Config (which cloud model to use, whether cloud and on-device AI are on, and the daily and input budgets), at most every 12 hours while online. Before the first fetch, Firebase registers an installation ID, a random identifier for this install of the app. These requests carry that ID, the app's package name, version and signing-certificate fingerprint, the store it was installed from, the Firebase library versions, and the phone's brand, model, Android version, language, region and time zone. They carry nothing from your memories.
- **AI requests.** Every AI task goes through one service that asks the privacy router where it may run. What leaves, by mode:

  | Request | Sealed | Balanced | Boost |
  | --- | --- | --- | --- |
  | Summary and card fields for a reel (`REEL_SUMMARY`, `CARD_EXTRACT`): the creator's caption and handle | Never | When the topic is known to be public and the cloud does the job better: no on-device model can run now, the caption is in a language Gemini Nano isn't validated for, or it is too long for the phone | Same as Balanced |
  | Translation of a caption (`TRANSLATE`): the caption | Never | When the topic is known to be public. Translation prefers the cloud and falls back to the phone offline | Same as Balanced |
  | A question you type, your history, your habits, quiz facts | Never | Never | Only when no on-device engine can answer: the typed question alone, or the totals behind a chart (numbers and category labels), never memory contents |
  | Anything about a sensitive or personal topic, or any image | Never | Never | Never |

  A caption in a language the keyword lists can't check has unknown sensitivity and is never sent until the on-device model has screened it. Cloud requests go to Gemini through Firebase AI Logic over HTTPS, carry an App Check token, and count against a daily budget set in Remote Config. In the background, with no on-device model, a request that could use the cloud waits for the next time you open Munin rather than spend mobile data.
- **Model downloads.** Outside Sealed mode, you can download Gemma 4 from Settings. The request goes to Hugging Face for a public file at a pinned revision and carries nothing from your memories. It waits for Wi-Fi unless you allow mobile data. On phones that support Gemini Nano, the system's AICore downloads it when you ask.
- **A ledger of what left.** Munin records each of these requests in its encrypted database before making it, and doesn't make a request it can't record. For an AI request the record holds the exact text of the prompt and its SHA-256 digest; the digest covers that logical prompt, not the HTTP body the SDK builds around it. Deleting a memory clears any text it sent from that record, and erasing the vault removes the record.
- **Flights.** Settings → Privacy mode → "See what left your phone" opens Flights, which reads that ledger. At the top it adds up, from the recorded rows, how many bytes of your history were sent whole (0 by design), how many images were sent (0 by design) and how many requests carried captions this week. Below is every request that left the phone, with its time, task, engine, model, Firebase AI Logic mode and the reasons it ran there. Tapping one shows the exact text recorded for it, with its UTF-8 byte count and SHA-256 digest. That text is the prompt Munin handed to Firebase AI Logic (the task's instructions, a blank line, then the request), not the HTTP body the SDK builds around it. AI work that stayed on the phone is listed separately.
- The telemetry transport components that the bundled ML libraries inject are removed.
- Cleartext traffic is disabled.
- There is no account, no server of Munin's own, no analytics library and no crash reporter. Crashes go to a local log.

### What can leave the phone, and only when you do it

| When you | What leaves | Protection |
| --- | --- | --- |
| Back up | A `.munin` file, saved through the system file picker wherever you choose | Encrypted with your passphrase (see [Backups](#backups)) |
| Choose Balanced or Boost | Firebase installation, App Check and Remote Config requests, as described under [Network](#network) | HTTPS |
| Choose Balanced or Boost, and a reel's card is filled in or translated | The creator's caption and handle, to Gemini through Firebase AI Logic, when the router allows it (see the table under [Network](#network)) | HTTPS, App Check, recorded in the ledger before it leaves |
| Choose Boost, and no on-device engine can answer | Your typed question alone, or the totals behind a chart | HTTPS, App Check, recorded in the ledger before it leaves |
| Download Gemma 4 or Gemini Nano in Settings | A request for the model file, to Hugging Face or through the system's AICore. Nothing from your memories | HTTPS. The Gemma file must match its pinned size and SHA-256 before it is used |
| Export the audit trail from the God View | A JSON file, handed to the system share sheet | Not encrypted. The audit trail records what components did (health changes, counts, refused screens) rather than memory content; attribute values pass an allowlist and numbers are scrubbed from messages before export |

### Model files

You can download Gemma 4 from Settings, or install a model file yourself through the system file picker or a staging folder. Files are kept in app-private storage and checked before use. Both Gemma 4 files must match their exact size and SHA-256 digest, including a copy you hand over. Any other model file is only checked for not being empty.

### On-device sharing switch

Settings has a switch, off by default, labelled "Allow on-device apps to ask for your context". The code behind it is an in-process API that, with consent on, returns only short, allowlisted interest fields from high-confidence, non-sensitive memories, with no link back to the source reel. Today no other app can reach it: Munin exports no service, content provider or other interface for it, so the switch has no effect outside the app.

## Encryption at rest

| Data | Where | Protection |
| --- | --- | --- |
| Memories, watch history, cards, vectors, memory graph, audit trail | SQLCipher database in app-private storage | Encrypted with a random 32-byte key |
| That database key | App-private file | Wrapped with AES-GCM by a non-exportable Android Keystore key |
| Media blobs | App-private files | AES-GCM with a separate Keystore key; nothing writes them today |
| Settings | Preferences DataStore, app-private | Not encrypted; switches and choices only, no memory content |
| Crash log | App-private text file | Not encrypted; exception type, up to 300 characters of message, stack frames |
| Model files | App-private `models/` folder | Not encrypted; public model weights |
| Structure dumps (debug builds only) | App-private files | Not encrypted; view ids and layout, with every text replaced by its length and a hash |

How the keys are handled:

- **The master key** is generated inside the Android Keystore and never leaves it. Munin asks for StrongBox where the phone has it and falls back to the TEE. On a phone without hardware-backed key storage, the key can end up protected only by software. The key works only while the phone is unlocked.
- **The database key** exists in plaintext only in memory while the database is open, and copies are zeroed after use. When the screen turns off, Munin zeroes its session copy at once. The database connection closes after 15 seconds without a query, which drops decrypted pages from memory. Until then, those pages and SQLCipher's native copy of the key stay in memory. The 15 seconds are counted while the phone is awake, so if it goes to sleep first, they can stay until shortly after it next wakes. Once closed, the connection can't reopen until the phone is unlocked. When you leave the app with capture off, the session copy is zeroed and the connection closes the same way. While capture is running, the connection stays open for as long as queries keep arriving. The database layer keeps one copy of the key so it can reopen the connection on demand.
- **Copies of the app's files are useless elsewhere.** Android app-data backup is disabled (`allowBackup="false"`). Even if the files were copied to another phone, the database couldn't be opened there, because the key that unwraps it stays in the original phone's Keystore.
- **Munin's own screens can't be captured, unless you allow it.** The app window sets `FLAG_SECURE`, so screenshots, screen recordings and the Recents thumbnail of Munin come out blank. Settings → Security → "Allow screenshots and screen recording" lifts this, for example to film the app. It is off by default, takes effect at once without a restart, and turning it off puts the protection back immediately.
- **App lock (optional).** You can require a biometric or your screen-lock credential before Munin opens. The unlock is tied to a Keystore key that needs user authentication, and until it succeeds the database key can't be unwrapped. After a lock (screen off, or leaving the app while capture is off) you are asked again.

## Sensitivity

Every memory gets a sensitivity category from an on-device keyword classifier. It checks short, conservative word lists in English, Hindi (in Devanagari and in Latin letters, as Hinglish) and Spanish, all at once because captions mix languages, and picks the most severe category that matches:

| Category | Level | Effect |
| --- | --- | --- |
| Minor | Excluded | Its content is not stored at all: no creator, caption, memory row, vector, graph entry or card. Only a record that a reel was watched remains |
| Sexual, Financial, Health | Sensitive | Stored, but filtered out of the screens listed below |
| Personal | Personal | Stored and shown |
| None | Public | Stored and shown |

The deferred extraction step re-checks the category over its fuller evidence. The category can only go up, and a memory that turns out to be excluded is deleted at that point. Telemetry records category names, never the text that triggered them.

Sensitive memories are filtered out of:

- Home: the recent-memories list and the fresh-cards strip
- Creator and topic pages, and the lists of creators and topics
- The Recall Challenge question pool
- The revisit queue
- Replay
- The on-device context API described above

They are not filtered out of:

- Recall results for a search you type
- Consumed, the full watch history
- Mirror and What Changed, which work from watch history (creators, times and counts) rather than memory text

Recall and Consumed show your complete record because you asked for it directly.

## Your controls

| Control | Where | What it does |
| --- | --- | --- |
| Start or stop capture | Setup console on Home | Nothing is read until you start; after you stop, every event is ignored |
| Per-app capture | Settings | Switch Instagram Reels or YouTube Shorts off; that app is then never read |
| Screen capture of Munin | Settings → Security | Off by default; on allows screenshots and screen recording of Munin's screens |
| Flights | Settings → Privacy mode | Lists every request that left the phone, with the exact prompt text, its size and SHA-256 |
| App lock | Settings | Require a biometric or your screen lock to open Munin |
| Retention | Settings | Keep everything (the default), or delete memories older than 30, 90 or 365 days |
| Delete a memory | The memory's card | Removes the memory and its dependent data, after you confirm |
| Mark a value as wrong | The memory's card | Hides that value everywhere it would appear; reversible |
| Erase everything | Settings | Removes all memories and their dependent data, after you confirm; settings are kept |
| Sample reels | The last onboarding step, or Settings | Loads about 40 synthetic reels written for Munin, each marked Sample and stored like any memory; Remove sample reels deletes them and their dependent data |
| Backup and restore | Settings | Encrypted export to a file you choose; restore merges into what is already there |
| On-device AI | Settings, or the setup console | Download Gemma 4 from Hugging Face (Wi-Fi only unless you allow mobile data, never in Sealed mode), ask the system for Gemini Nano where the phone supports it, or install a model file yourself |
| On-device sharing | Settings | Off by default; see [above](#on-device-sharing-switch) |

Retention deletes in the background with no further prompt, so it only runs if you choose a window. A missing or unreadable setting is treated as "keep everything", never as zero days.

## Backups

- A backup is one `.munin` file that you save through the system file picker. Munin never picks the location.
- It is encrypted with AES-256-GCM under a key derived from your passphrase (PBKDF2-HMAC-SHA256, 210,000 iterations by default, random 16-byte salt). The header that carries those parameters is authenticated too, so tampering with it makes the file refuse to open.
- The passphrase must be at least 8 characters. There is no recovery and no escrow: if you forget it, nobody can open the backup.
- A backup holds your memories and their per-field provenance. It does not include watch history, card fields, vectors, the memory graph, media, the audit trail or settings.
- Restoring merges into what is already on the phone. Memories that already exist are left alone; nothing is overwritten. Restored memories are searchable by keyword straight away, but they are not re-embedded for meaning-based search.
- A wrong passphrase and a damaged or tampered file give the same error, so the message can't help anyone guess the passphrase.

## Known limits

- **Excluded reels still leave a watch record.** When a reel is classified as excluded, no memory is created and its creator, caption and content hash are never saved. What remains is a record that a reel was watched, with its app and timing. It shows as an untitled row in Consumed, never appears in Replay, and is deleted by your retention window. Rows saved by older versions are cleaned by the next maintenance run.
- **The sensitivity classifier is a keyword list.** Its English, Hindi and Spanish word lists will miss sensitive content phrased differently or written in other languages, and they can mislabel harmless content.
- **Other apps own the screen structure.** The capture checks rely on view ids and layout signals inside Instagram and YouTube, which can change with any app update. Unrecognized screens are denied, so the usual result of a change is that capture stops, and with no update channel, fixing it takes a new build. Some secondary checks match English text; the primary ones use ids and class names, which don't depend on language. Non-English YouTube detection has only been tested with constructed fixtures.
- **`t3Guard` is a text scan, not a proof.** It catches the listed call shapes in Kotlin files under `src/`. A call written another way would get past it, and `performGlobalAction` isn't on its list. No such calls exist in the code today, and the service doesn't request gesture capability, but review still matters.
- **Keys sit in memory while the vault is open.** Anything that can read the app's memory on an unlocked phone, such as malware with root access, could recover the database key. On phones without hardware-backed key storage, the master key is software-protected.
- **A lost key means a fresh vault.** If the Keystore key becomes unusable (for example after the screen lock is removed) or the wrapped key file can't be read, the old memories can no longer be decrypted on this phone. Munin shows a screen that explains what happened and starts a fresh, empty vault only after you confirm it twice; Home then points you to restoring a backup. A recent backup is the only way back.
- **The audit export is plain text.** Once shared, it is out of Munin's hands. The allowlist and scrubbing reduce what it reveals, but scrubbing free text can't catch everything.
- **Model files aren't checked against known digests yet.**
- **Settings and the crash log aren't encrypted.** Neither holds memories, though a crash message can include up to 300 characters of text.
- **Device testing is narrow.** The capture filtering was verified on one phone running Android 12, against Instagram. YouTube capture, the screen-reading tier, the deletion paths against a real encrypted database, and the app-lock prompt have not yet been exercised on hardware.
