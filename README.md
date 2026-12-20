# Dots on Wear OS

I wanted to talk to my dot from my Galaxy Watch4, so I built **WearDots**. You can record notes offline, read replies in English or Spanish, and connect your own dot through a private relay.

**[Try the live demo](https://takove.github.io/dots-on-wear-os/)** · [Test APK and checksums](https://github.com/takove/dots-on-wear-os/releases/tag/v0.1.0) · [Install](#install-the-test-apk) · [Connect your dot](#connect-your-own-dot) · [Español](README.es.md)

<p>
  <img src="docs/screens/home.png" width="215" alt="WearDots home with a lime character, keyboard, microphone and inbox">
  <img src="docs/screens/review.png" width="215" alt="A four-second recording with discard, play and save controls">
  <img src="docs/screens/reader.png" width="215" alt="A bilingual sample reply on the round watch">
</p>

These are captures of the Android app on a round Wear OS emulator. The recording is a test signal. The reply is a sample.

## Try it

**In a browser**, [open the demo](https://takove.github.io/dots-on-wear-os/). Choose **See a sample chat** under the watch for a scripted exchange. For local notes, tap the mic, stop the animation, then tap ✓ and open the inbox. Tap the little character for a bilingual example. This is a silent simulation. It never opens a microphone, sends a note or keeps anything after reload.

**Offline**, [download the full kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/Dots-on-Wear-OS-0.1.0.zip), unzip it and open `Demo.html`. The kit includes the APK, source code and setup guides.

**On a watch**, the microphone records real audio for up to 20 seconds. Listen back before saving, or use the keyboard. Your first launch needs no account, computer connection or API key.

| What you want to do | What you need |
| --- | --- |
| Write, record, play back and delete notes | The watch app |
| Hear English and Spanish text | Compatible offline voices installed on the watch |
| Send text to your dot and check a reply | Your own private relay, an active subscription to its event and internet access |
| Send the original recording with an experimental transcript | The optional speech build of that relay |

This test release does **not** provide live calls, import ChatGPT history or connect to the author's account. A reply is tied to a particular watch message. It uses the installed reader voice when you tap the speaker.

## Install the test APK

Use a watch running Wear OS 3 or later (Android API 30+) and a computer with [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools). This is a sideloaded test build. You can also [build it yourself](#build-and-test).

1. Get [WearDots-0.1.0.apk](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/WearDots-0.1.0.apk) and [SHA256SUMS](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/SHA256SUMS) from the same [test release](https://github.com/takove/dots-on-wear-os/releases/tag/v0.1.0). Compare the file hash with the one in the release before installing. On macOS run `shasum -a 256 WearDots-0.1.0.apk`. On Linux run `sha256sum WearDots-0.1.0.apk`. On Windows use `Get-FileHash .\WearDots-0.1.0.apk`.
2. On a trusted network, [enable wireless debugging on the watch](https://developer.android.com/training/wearables/get-started/debugging). If it needs pairing, select **Pair new device**, run `adb pair WATCH_IP:PAIRING_PORT` and enter the code at the prompt. The main wireless debugging page usually shows a **different port** for connecting.
3. Connect to the main port and identify the watch. Replace the uppercase placeholders with the values from your watch and ADB.

```sh
adb connect WATCH_IP:CONNECT_PORT
adb devices -l
adb -s SERIAL shell pm list features
adb -s SERIAL install -r WearDots-0.1.0.apk
```

Check for `android.hardware.type.watch` in the features before installing. The package is `dev.takove.wristdots`. The signing certificate's SHA-256 fingerprint is recorded in [SECURITY.md](SECURITY.md).

4. Open **WearDots**. Tap the character for a sample, the keyboard to type, the mic to record or the list for saved notes. If you are finished with setup, turn off wireless debugging.

## Connect your own dot

This part is optional and requires access to Dots, a private ChatGPT Site, a service token for that Site and MCP event subscriptions. [Set up the relay](relay/README.md) on your own account. Use a computer for initial pairing. Once linked, watch messages go to your Site over the internet. Your computer can be off.

Review a note, then choose **Save here** or **Send to dot**. Saving locally never queues an upload. The watch checks for the reply for up to 90 seconds. If you allowed notifications and left the app, an alert can tell you a reply arrived without showing the text. Open a pending item and tap refresh for a later check. Check the delivery state before sending anything again.

## Build and test

Use JDK 17 or a compatible newer JDK, Android SDK 36 and the included Gradle wrapper. Set `ANDROID_HOME` to your SDK. Run from the source root.

```sh
./gradlew :app:assembleDebug :app:lintDebug
./tools/check-core.sh
(cd relay && node --test tests/channel.test.mjs)
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk` with package suffix `.dev`. It has a separate inbox. On Windows use `gradlew.bat` for Gradle. The relay tests use Node.js 24.12 or newer with built-in SQLite and TypeScript support. No real Site or API key is needed for the tests.

For the full device suite, start a disposable Wear OS API 33+ emulator with an empty debug inbox. Turn off its network, leave it unlocked and leave mic permission ungranted. Run `./tools/check-emulator.sh SERIAL en` or replace `en` with `es`. This installs the debug app and tests only on the selected emulator. It sets the debug app's locale and feeds Android's synthetic requests to an in-memory copy of the relay. It does not contact a dot.

## What I tested

The signed APK was installed on a round API 36 emulator. The debug suite covered 320, 396 and 450 pixel screens, including Spanish and English at 396. Tests cover local storage, one-time pairing, mixed-language reading, interrupted recording, duplicate delivery and a maximum-length recording through a simulated channel. A fresh live account connection and physical speaker quality are still unverified for this build.

If you try it, the most useful feedback is the watch model, Wear OS version, language and the first step that surprised you. Keep messages, recordings, account details, setup addresses, tokens and pairing codes out of reports.

[Privacy and security](SECURITY.md) · [Third-party notices](THIRD_PARTY.md) · [License](LICENSE)

Independent community project. No affiliation with or endorsement by OpenAI, Google or Samsung. WearDots uses original artwork.
