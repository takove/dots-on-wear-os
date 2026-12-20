# Set up WearDots

[Español](README.es.md#instalación-manual) · [Interactive setup picker](https://takove.github.io/dots-on-wear-os/) · [For Codex](AGENTS.md)

Start on the computer that can reach your watch. Use the [full 0.2.0 kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.2.0/Dots-on-Wear-OS-0.2.0.zip) or the [tagged source](https://github.com/takove/dots-on-wear-os/tree/v0.2.0). The full kit includes both APKs. A source checkout fetches them from the same GitHub release and checks their hashes. Neither path needs Android Studio.

## 1. Install once

Extract the kit, open its folder in a terminal and run the command for your computer. Use Python 3.10 or later.

| Computer | Command |
| --- | --- |
| Mac or Linux | `python3 setup.py start` |
| Windows | `py -3 setup.py start` |

Only the optional Mac bridge needs a particular Python range. The watch installer uses the standard library. Run it as yourself. The installer can download [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) into your home folder if ADB is missing. Read [Google’s license](https://developer.android.com/studio/terms) and make that choice yourself. On an unsupported CPU, install the platform tools for your computer first.

### Wireless pairing

Skip this section if ADB already sees your watch. On a trusted network, keep both devices on the same Wi-Fi and the watch unlocked.

1. In **Settings → About watch → Software information**, tap **Software version** repeatedly until Developer options appear. On some watches the item is **Build number**. [Android's Wear OS instructions](https://developer.android.com/training/wearables/get-started/debugging) cover other models.
2. Enable **ADB debugging** and **Wireless debugging**. Open **Pair new device**. Keep that screen open and run `start` if you haven't already.
3. Match the address. Enter the temporary code in your own terminal. The characters stay hidden. Never paste it into a chat. If automatic discovery misses your device, type the temporary address and port shown on the pairing screen.
4. Return to the main **Wireless debugging** page. The connection port usually differs from the pairing port. If asked, enter the main address and port. Confirm the correct watch before installing.

For multiple watches, run `adb devices -l` locally and choose the one you recognize. Add `--serial SERIAL` to each device command. A phone alone cannot pass the Wear OS check. If the computer is paired but the connection has expired, run `python3 setup.py wireless --connect IP:PORT` with the current main address.

### What you should see

The app opens with a character and four buttons. Tap the lower-left button to try a local note. Without a connection the lower-right mic records locally. Nothing is queued for upload. Use **Settings → Notes & inbox** to return to these notes after pairing.

Wear OS 3+ can run the app. The installer adds the matching face on Wear OS 4+ unless you pass `--no-face`. Hold the current watch face and choose **WearDots** in the face picker. The face has its own look setting. It opens the app, chat, microphone prompt and call controls. You can also add WearDots complications to another compatible face.

Updating from 0.1.0? Keep the old app installed. The installer updates the same package in place and verifies its bytes on the watch. If Android refuses a signature change, stop and check [the certificate](SECURITY.md). Uninstalling would erase your notes.

## 2. Pick your connection

| Goal | What to do next |
| --- | --- |
| Notes, reader, watch face | You're ready. Try the sample and turn off debugging. |
| Use my own dot without a computer nearby | [Prepare a private Site](relay/README.md), approve the link on the watch, then activate the plugin with your dot. This can include 20-second English and Spanish voice notes. |
| See my regular ChatGPT conversation | [Connect one Chrome tab on a Mac](mac/README.md). Chat works without installing audio drivers. |
| Make calls | [Enable calls on the Mac](mac/README.md#add-live-calls). The bridge temporarily changes the Mac input during an explicit watch call. |

You can connect both routes. Each has its own draft, status and recent history. Tap the time inside chat to switch. Watch messages go to the dot subscribed to your plugin. The ChatGPT route talks to the selected browser conversation. You can check or disconnect either under **Settings → Connections**. After setup, turn off Wireless debugging and ADB debugging if you enabled them for this.

## 3. Make it yours

You can include an initial look, name and dictation preference in the first install. Running `start` again preserves an existing setup profile.

```sh
python3 setup.py start --look bloom --name Luna --language auto
```

To change that profile later, send a new preview. Confirm the name, character and language on the watch.

```sh
python3 setup.py personalize --name Luna --look nova --language es
```

- `--look` accepts `lime`, `pearl`, `tide`, `bloom`, `ember`, `nova` or `pip`. You can also hold the character on the watch.
- `--name` is a local display name of up to 18 characters. It does not choose or rename a dot in ChatGPT. Omit private details from command lines.
- `--language` accepts `auto`, `en` and `es`. The watch's installed recognition service determines dictation support. Voice notes sent to the speech-enabled Site support Spanish and English separately from system dictation. The interface follows the watch or per-app language.
- **Settings → Sound & alerts** controls alerts, reading volume, call volume and a one-hour Night mode. Check installed voices if a message won't play.
- In a chat, tap a bubble to read it. If you minimize a draft, tap **Continue draft** to review, then tap the text to edit. The keyboard stays out of the way until you need it.
- Recording and dictation have separate purposes. With speech enabled in **Watch**, tap the mic to record or hold to dictate. Reverse that preference in Settings. **Mic · Watch** lets the home or face shortcut use Watch even if you last opened ChatGPT.

## If you get stuck

Run `python3 setup.py doctor`. The JSON form omits addresses, serials, secrets, names and message content. It reports local capabilities and the last known link state. It cannot inspect ChatGPT plan access.

| Symptom | First check |
| --- | --- |
| No watch found | Keep the watch awake. Reopen Wireless debugging, use the new main port and check that Wi-Fi doesn't isolate clients. |
| Already paired but waiting for your dot | Connect the private plugin and send the result of `python3 setup.py prompt` to the intended dot. Run `python3 setup.py check` for a fresh status request from the watch. |
| I want to dictate but the mic records | Hold the mic in Watch chat, or change **Watch · Audio** to **Dictate** in Settings. |
| Only dictation is available | Use Watch chat with the speech build active and run `check`. Local notes can record independently. |
| No alert after sending | Allow notifications for WearDots. Check Night mode and watch settings. Hold the time in the chat to refresh after 90 seconds. |
| My regular messages are missing | Tap the time in chat and choose **ChatGPT**. The Mac must be awake with one copy of the chosen conversation open. |
| A call button is unavailable | Run `python3 setup.py doctor --goal calls` on the Mac. Check Wi-Fi, the selected Chrome tab, call availability and the input recovery indicator. |
| Unconfirmed delivery | Refresh the chat and check the chosen route. The app looks up the original receipt without re-sending. |

For the separate lower-level commands use `python3 setup.py --help`. Run `python3 setup.py install --offline` to install from the extracted kit on an already connected watch. It verifies both APKs before installing. The watch can be offline for this step if ADB is already connected.

[Privacy](SECURITY.md) · [Build from source and test](DEVELOPMENT.md)
