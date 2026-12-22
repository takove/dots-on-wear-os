# Privacy and verification

## Verify the test build

Compare the downloaded files with `SHA256SUMS` in the [0.4.0 release](https://github.com/takove/dots-on-wear-os/releases/tag/v0.4.0). Use `shasum -a 256` on macOS, `sha256sum` on Linux or `Get-FileHash` in PowerShell. The installer also checks each signed APK against [the release manifest](tools/release.json) and checks the installed copy on your watch.

| Signed file | SHA-256 |
| --- | --- |
| `WearDots-0.4.0.apk` | `7a3436346c417f7e3fb611dd1a90e63d37daaba698b28357da801c16aa109546` |
| `WearDots-Face-0.4.0.apk` | `12e4d1605c213724ced435695129ede68def8bce996ab3d5cc75e2329c7c6159` |

Both `dev.takove.wristdots` and `dev.takove.wristdots.face` use the **WearDots Community Test** signer. The same certificate was used for 0.1.0, 0.2.0 and 0.3.0. With Android SDK Build-Tools, run [apksigner](https://developer.android.com/tools/apksigner) on each APK, for example `apksigner verify --verbose --print-certs WearDots-0.4.0.apk`. The certificate SHA-256 fingerprint should be

```text
d28a0d40c3a74b097ed4346ad4a543019237302f9530f901a2356eaeae721b79
```

A locally built debug APK has a different signer and a package ending in `.dev`. Inspect the release and scripts before running them. Checksums on the same host help detect file damage and version mix-ups. These test builds have not had an independent security audit.

## Pictures and pets

- **My own** decodes the selected picture in the browser. It saves either a crop or the four animation rows and optional neutral pose as a PNG. It strips the source metadata and gives the download a random name. Review the visible area first. Remove unwanted downloads yourself, including copies synced by your operating system. The preview does not place the picture, its original filename or a pet ID in the URL.
- **Dots** and direct Dots preview links request public images from `images.ctfassets.net` without credentials or a referrer. This exposes ordinary connection information, including your IP address, to the image host. The installer requests the set only for an explicit Dots import. It refuses redirects and verifies all six hashes. The app checks those hashes again. Local pet and file imports need no image service.
- The helper checks the installed package before transfer. The Android shell sends one framed offer over ADB to a foreground setup screen. The ticket ties the offer to the current preview. The Android shell permission and device pairing control access. No filename or source path goes to the watch. File and pipe imports send the selected file in full. For sensitive screenshots, send only a reviewed crop. There is no picture upload to GitHub, a relay or your dot by WearDots.
- After confirmation the app stores the public collection or one normalized personal picture. For an animated pet it also keeps a smaller sheet of 24 frames. The personal picture and frames are encrypted with Android Keystore keys. Only the resting picture can be shared with a watch face. The watch keeps no original pet sheet or full-resolution photo on disk. Imported pictures remain until replaced, removed in **Pictures & pets**, or erased with app data. An appearance change never changes a message destination.
- Reactions use short-lived loudness values from the audio already used for a call, recording or playback. They add no recording, permission, network request or saved audio. The browser uses simulated levels.
- A watch face is visible to others. **Show on faces** allows compatible faces using **WearDots · Portrait** to display and cache the current personal picture. Previews use a built-in look. **Hide on faces**, removal and replacement stop new sharing. A watch face or system cache may retain previous images.

## On the watch

- The browser preview uses sample content, keeps state in memory, and asks for no microphone or account access. The browser and static file host can keep ordinary request logs. The kit includes an offline version.
- Use wireless debugging on a trusted network with a computer you control. ADB has broad device access. Check the selected watch. The app accepts a single offer from the Android shell during an open setup window. Compare the full Site origin or all 12 Mac fingerprint characters before confirming. Turn debugging off afterward.
- Local notes stay on the watch. **Save here** queues no future upload. Recordings are limited to 20 seconds. Review before sending. Keyboard and dictation services have their own privacy settings. Reading a message uses a compatible installed voice. Consider who else can hear the speaker when enabling **Hear reply**.
- The watch encrypts note contents, saved drafts, recent conversations and connection secrets using Android Keystore keys. The library keeps the latest 12 notes. Each conversation has a separate cache of up to 20 recent entries. The watch drops stale history on access after 24 hours. IDs, timing, lengths, states, appearance and other preferences can remain as metadata. App backup and device transfer are excluded. Deleting an item cannot guarantee forensic erasure.
- A reply alert omits message content. After sending, the watch can check for a reply for up to 90 seconds. Optional Mac message alerts can run longer with a visible service notification. Refresh reads existing state. It never resends an unconfirmed message.

## Private messaging

Use one dedicated, owner-only ChatGPT Site per watch. The Site service token can authorize access to that Site. Keep other apps and data separate. The Worker relies on the Sites gateway for caller identity. Never mount it on a public Worker, shared proxy or static host.

When you send a message, the watch uses HTTPS with the Site credential and a signed request. The Site and receiving dot process your content. Their own retention policies apply. This path does not provide end-to-end encryption between you and the dot.

- The Site seals the subscription callback, pending audio and replies at rest. It stores request metadata and keyed digests to detect duplicates. The Site vault secret stays on the Site.
- If you send a recording, the speech build permits the subscribed dot to request the original WAV and a transcript for up to five minutes while the note is pending. The Site keeps no separate transcript. A reply replaces the audio and is retrievable for one hour from the initial request. Cleanup of expired payloads and day-old receipts runs on subsequent activity. Idle databases and backups may retain them longer.
- **Disconnect** removes the watch link. For a lost watch also revoke its Site service token, rotate the device secret and redeploy privately. Cancel the dot subscription. Deleting a note or disconnecting never recalls a delivered message. Keep owner credentials out of support requests, source, shell history and chat.

## Optional Mac connection

The [Mac add-on](mac/README.md) installs a Chrome native host and a local HTTPS listener. The watch pins the Mac certificate. The Mac keeps the private key and pairing token in the login Keychain. Chrome stores the chosen conversation URL locally. Chrome's site permission covers ChatGPT. The extension restricts its actions to one matching Dots tab. Inspect that tab and account before use. Recent visible messages can travel to the watch. Local delivery receipts include an identifier, a content digest, state and time.

The calls option permits an explicit live call to stream watch microphone audio to that tab and return audio to the watch. During a call, temporary changes to the Mac's default input can affect other apps. Avoid concurrent recordings. Pause or remove the extension to stop the bridge. For a lost device, reset the Mac pairing as described in the guide. Never forward this port to the Internet.

## Reporting a problem

Use private vulnerability reporting on the repository when available. Otherwise request a private contact without posting details. Public reports should use invented examples. Include the version, watch model, OS, language and reproduction steps. Leave out tokens, addresses, private chat content, audio, codes and raw device logs.
