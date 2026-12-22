# Build and test WearDots

For a normal installation use [the signed kit](SETUP.md). Development uses a separate package, inbox and watch link.

| Directory | Purpose |
| --- | --- |
| `app` | Native Wear OS UI, notes, messages, audio, reply checks and complication providers |
| `face` | Resource-only Watch Face Format v1 face and action shortcuts |
| `portraits` | Seven still images shared by the app and watch face |
| `docs/rigs` | Layered character WebPs shared by the app and browser preview |
| `tools` and `setup.py` | Install, check, configure and pair a watch, prepare a private Site |
| `relay` | Private Site Worker, database migration, plugin events, optional speech adapter and tests |
| `mac` | Optional Chrome extension, native messaging host, HTTPS bridge and call routing |
| `docs` | Standalone interactive demo and emulator captures with fictional messages |

## Android

Use a Gradle-compatible JDK with Java 17 support, Android SDK 36 and the checked-in wrapper. Set `ANDROID_HOME` or configure a private `local.properties`. The release build used JDK 25, Gradle 9.3.1, Android Gradle Plugin 9.1.1 and Build-Tools 36.0.0.

```sh
./gradlew :app:assembleDebug :face:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:lintDebug :face:lintDebug
./tools/check-core.sh
python3 -B -m unittest tools.test_setup tools.test_portrait
```

On Windows use `gradlew.bat` and `py -3`. Run the shell suites in a compatible POSIX environment. For local debug APKs run `python3 setup.py install --dev --offline --serial SERIAL`. This uses the outputs in `app/build/outputs/apk/debug` and `face/build/outputs/apk/debug`. Use `--dev` on each subsequent watch command. Debug packages end in `.dev` and do not replace the signed release. The app runs on Wear OS 3+ and the face on Wear OS 4+.

For an unsigned release build run `./gradlew :app:assembleRelease :face:assembleRelease`. The repository contains no release signing material. The installer accepts only the hashes in [tools/release.json](tools/release.json) for the public packages.

### Offline emulator suite

Use a **disposable, unlocked Wear OS emulator** with API 33+, a clean debug inbox and no microphone grant. Turn off its network. Install Platform-Tools and Node.js 24.12+ on the host. Replace `SERIAL` with the emulator identifier from `adb devices`.

```sh
./tools/check-emulator.sh SERIAL en
./tools/check-emulator.sh SERIAL es
```

The script checks for an offline watch emulator, sets the debug app's locale, drives the UI and passes synthetic Android requests to an in-memory channel. This exercises pairing, reading, recovery, local storage, duplicate delivery, reply access and a 20-second voice note. It never needs a live dot.

### Site and Mac checks

Use Node.js 24.12+ for native TypeScript and SQLite support. To test the Worker alone, run `node --test relay/tests/channel.test.mjs`. For speech, `python3 setup.py site ../weardots-speech-test --speech --get-zig` builds the optional engine in a new folder and runs the additional tests. Review [speech licensing and downloads](relay/speech/README.md) first. The overlay command needs no live Site. Keep all generated private projects outside this repository.

On macOS with Python 3.12–3.14, use a disposable virtual environment. These tests use simulated browser, device and audio state. They do not register the host in your Chrome profile.

```sh
cd mac
python3 -m venv .venv
.venv/bin/python -m pip install --only-binary=:all: -r requirements.txt -r calls.txt
PYTHONPATH=.:coreaudio .venv/bin/python -B -m unittest discover -s tests
node tests/selection.cjs
node tests/input.cjs
node tests/solo.cjs
```

### Artwork and preview

The checked-in WebP assets are ready to build. Optional regeneration uses `node tools/portraits.cjs` with Sharp 0.34+ available to Node. This rewrites the derived character images and watch-face preview. Run `node tools/rigs.cjs` for animation layers. Open `docs/index.html` to try the demo. It uses local assets, synthetic messages and animation. Its setup picker generates a prompt in the selected language and never provisions an account. Test both languages at phone and desktop sizes, including the no-clipboard fallback.

## Portrait import and verification

The release has no OpenAI portrait binaries. Keep [docs/dots.js](docs/dots.js) in JSON-compatible declaration form. The preview, Python allowlist and Android digests use the same order. After changing any entry, check the source, digest and artwork rights. A changed digest must stop import. Keep browser crops and sample sheets outside Git.

The optional editor takes a single image or a transparent 8-column sheet with 192 × 208 cells and 9 or 11 rows. The eleven-row format can provide a neutral pose at column seven of the first row. The browser offers a still or four sets of poses. The watch stores a still plus a bounded, encrypted 6 × 4 sheet for animation. It never needs the original filename. To test, use synthetic art and a disposable emulator. Check cancel, confirmation, same-slot replacement, swipe order, removal, the watch face permission and the offline fallback.

## How the motion works

- `tools/rigs.cjs` draws a body, a moving detail, three eye strips and sixteen mouth shapes per character. The Android renderer reads only the selected 800 × 800 WebP, off the UI thread. `PosePainter` composes it on a 400-unit grid with no per-frame bitmap allocation. `Reaction` sets the posture, eye direction and jaw opening. `docs/motion.js` uses the same geometry with a synthetic envelope. Try `?demo=call&look=pip`.
- For live calls `SpeechMeter.Output` tracks 20 ms windows of 16 kHz output. The playback cursor includes priming and padding, so queued speech cannot light up the meter early. The reader samples a short window behind its own playback cursor. Note previews reuse the levels recorded by `VoiceClip`. No extra mic session is opened. Facial movement follows loudness. There is no phoneme analysis.
- `PetFrames` uses zero-based rows 0, 6, 7 and 8 for rest, listening, replying and thinking. Each contributes up to six frames. Missing rows reuse idle, and missing cells hold the previous pose. Shared bounds preserve intentional shifts. A single still stays static. The private complication can use the resting image with explicit permission. The face APK has no animation code.
- `ReactionChecks` draws every rig with synthetic levels. `CompanionChecks` exercises the call UI with an isolated in-memory model. It never starts the call service. The emulator saves test captures to the debug package’s private files. Check `companion-listen.png`, `companion-muted.png`, `companion-reply.png` and `companion-pause.png`. Run `./tools/check-core.sh` for deterministic volume, silence, stale-signal, timing and motion tests.

## Evidence for 0.4.0

- The installer suite checks source hashes, single-use transfer, hostile filenames, offline choices and repeated previews. Both languages were exercised across the setup choices and dictation preferences.
- The round emulator suite covers 320, 396 and 450 pixel displays. Portrait checks include both sheet layouts, blank and malformed data, replacement, face consent and encrypted persistence. The Watch Face Format 1 XML was validated. The always-on design is unchanged from version 0.3.
- The optional relay, simulated Mac bridge and browser demo tests run independently. Live calls, real account pet export and physical watch performance remain separate checks.

## Evidence for 0.2.0

- The signed release installed on an API 36 round emulator. Updating from 0.1.0 retained an encrypted test note. Repeating setup verified the installed app and face, preserving a customized profile.
- The debug suite passed 159 device checks per run on 320, 396 and 450 pixel displays, including English and Spanish at 396. The corresponding relay tests passed with synthetic watch traffic. The bilingual speech build passed its additional tests.
- The Mac test rig connected an emulator over pinned HTTPS, delivered a single draft to a simulated Chrome conversation and exercised both directions of a synthetic audio session, mute and hangup. The browser checks cover duplicate tabs, navigation, the selected document and input recovery.
- Both Android lint tasks completed with warnings, including custom-view accessibility, recents and resource detection. Watch Face Format validation passed. The demo was checked on desktop and small mobile layouts in both languages.

This release still needs feedback on real watch speakers, accessibility, other watch models and first-time account activation. An emulator cannot establish the quality of a live call. Keep reports free of private messages, audio, credentials and raw logs. See [SECURITY.md](SECURITY.md).
