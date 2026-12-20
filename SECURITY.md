# Privacy and security

## Check the test build

WearDots 0.1.0 uses Android package `dev.takove.wristdots`. The signer is **WearDots Community Test**. The SHA-256 fingerprint of its signing certificate is

```text
d28a0d40c3a74b097ed4346ad4a543019237302f9530f901a2356eaeae721b79
```

The SHA-256 digest of the signed test APK itself is

```text
469a9a1e4564ebea90e6ae14ea45ee1d8fd22dcffbf612ce267b56b12303dab7
```

Compare the first value with [apksigner](https://developer.android.com/tools/apksigner) using `apksigner verify --verbose --print-certs WearDots-0.1.0.apk`. Compare the second with your file hash. A locally compiled debug build has a different signer and application ID ending in `.dev`. Only install trusted code. This test build has not had an independent security audit.

## Before pairing

- The interactive site is a browser simulation. It loads local fonts and code. It asks for no microphone permission and keeps state in memory until reset or reload. Your browser and the static file host can still keep ordinary request logs.
- The Android app starts with no configured server. It asks for the microphone when you choose to record. Capture stops on dismissal, screen loss or the 20-second limit. Review before saving. Unconfirmed recordings are discarded when you leave review.
- Typing uses your selected system keyboard, which has its own privacy settings. Text playback uses compatible installed voices that report offline support. Check your device and voice provider settings before using private content.
- The app retains the 12 most recent items. The text, WAV data, replies and pairing profile are encrypted using Android Keystore. Item IDs, timing, duration, delivery state and the voice capability flag are local metadata. Clearing notes deletes their database rows. It does not guarantee forensic erasure. App backup and device transfer are excluded in the manifest and extraction rules.

## When paired

Use a dedicated owner-only Site. The Site credential can authorize access to that Site. Never put another application's data behind the same token. The Worker depends on the Sites gateway to authenticate the caller. Browser access to a copy of the Worker without that gateway is unsafe.

The pairing tool verifies the installed APK before accepting credentials and again before handing them to the watch. Only pair from a trusted computer, on a trusted network and with the correct watch selected. ADB has powerful device permissions. The watch accepts one offer during a two-minute setup window and asks you to confirm the Site domain. Turn off wireless debugging when done.

**Save here** never queues a future upload. **Send to dot** sends text or a recording to your Site over HTTPS. The Site delivers a message to the subscribed dot. In the speech build the dot can request the original recording and the automatic transcript. The Site and ChatGPT necessarily process the content. Their respective privacy and retention settings apply. This is not end-to-end encryption between the watch and the dot.

- The relay seals its callback details and pending audio or answer at rest. It stores a keyed digest of the request and operational metadata for duplicate detection. The relay does not persist a separate transcript.
- The recording can be read for up to five minutes while the request is pending. An answer replaces it. A stored reply can be fetched for one hour from the original request. Cleanup of expired content and day-old receipt metadata happens on subsequent activity. Idle databases and provider backups can retain expired data longer.
- The watch checks for replies for up to 90 seconds after sending. Manual refresh reads the existing receipt. It does not repeat Send. A reply alert omits the message body. Notification settings belong to the watch.
- Unlinking on the watch stops checks and removes the saved connection. It keeps local notes. Deleting a note on the watch does not delete anything already delivered to a dot. To revoke a lost device's access, revoke its Site service token, rotate the device secret and cancel the subscription. The relay is designed for one watch and one owner.

## Reporting a problem

Use private vulnerability reporting on the repository when available. If unavailable, request a private contact without posting details. Keep any public report limited to the app version, watch model, OS version, language and steps with invented examples. Never include tokens, service addresses, private chat content, voice notes, pairing codes or raw device logs.
