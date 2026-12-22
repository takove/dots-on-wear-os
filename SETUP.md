# Set up WearDots

[Español](README.es.md#instalación-manual) · [Interactive setup picker](https://takove.github.io/dots-on-wear-os/) · [For Codex](AGENTS.md)

Start on the computer that can reach your watch. Use the [full 0.4.0 kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.4.0/Dots-on-Wear-OS-0.4.0.zip) or the [tagged source](https://github.com/takove/dots-on-wear-os/tree/v0.4.0). The full kit includes both APKs. A source checkout fetches them from the same GitHub release and checks their hashes. Neither path needs Android Studio.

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

Updating an earlier release? Keep the old app installed. The installer updates the same package in place and verifies its bytes on the watch. If Android refuses a signature change, stop and check [the certificate](SECURITY.md). Uninstalling would erase your notes.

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

- The seven built-in choices for `--look` are `lime`, `pearl`, `tide`, `bloom`, `ember`, `nova` and `pip`. See [Pictures and pets](#pictures-and-pets) for the six optional Dots portraits and custom images.
- `--name` is a local display name of up to 18 characters. It does not choose or rename a dot in ChatGPT. Omit private details from command lines.
- `--language` accepts `auto`, `en` and `es`. The watch's installed recognition service determines dictation support. Voice notes sent to the speech-enabled Site support Spanish and English separately from system dictation. The interface follows the watch or per-app language.
- **Settings → Sound & alerts** controls alerts, reading volume, call volume and a one-hour Night mode. Check installed voices if a message won't play.
- In a chat, tap a bubble to read it. If you minimize a draft, tap **Continue draft** to review, then tap the text to edit. The keyboard stays out of the way until you need it.
- Recording and dictation have separate purposes. With speech enabled in **Watch**, tap the mic to record or hold to dictate. Reverse that preference in Settings. **Mic · Watch** lets the home or face shortcut use Watch even if you last opened ChatGPT.

## Pictures and pets

Open [the picker](https://takove.github.io/dots-on-wear-os/?look=mine) or `Demo.html` in the kit. Choose one source. You can do this before connecting an account.

| What you want | How to get it |
| --- | --- |
| [A Dots portrait](https://takove.github.io/dots-on-wear-os/?look=alfred) | Choose **Dots** and a portrait. The six `--look` values are `felipe`, `blossie`, `iggy`, `todd`, `alfred` and `jojo`. Preview and installation need internet on the computer for these pictures. The watch can switch between them offline. |
| Your own ChatGPT dot | Open your dot’s profile in ChatGPT. Copy its picture or take a screenshot. Use **My own** to paste, drop or choose it. Zoom in to leave out messages. Try **Remove plain background** if the picture has a solid border. Inspect the crop and choose **Save crop & preview**. |
| A photo, avatar or exported pet | The editor accepts PNG, JPEG and WebP up to 20 MiB and 60 megapixels. Drag or use arrow keys to position. For a photo, save a 384 × 384 crop. For a transparent pet sheet at 1536 × 1872 or 1536 × 2288, preview **Idle**, **Listen**, **Talk** and **Think**. Leave **Keep animation** checked and choose **Save pet & preview**. Uncheck it to save one still. |
| An active ChatGPT Work pet or local Codex pet | Choose **My own → Use my current pet with Codex**. When your agent has the official pet tools, it can resolve the active pet and use its export if available. Otherwise select a local pet or give it an image. A Work pet is separate from the dot in your ChatGPT conversation. |

Choose **Set up with Codex** and your route. The prompt for a saved PNG refers only to its random filename. If you saved it on another device, move just the PNG to the computer running setup. For an existing installation use **Just change my picture**. No new Site, extension or chat connection is required.

### Try the reactions

[Try a silent call](https://takove.github.io/dots-on-wear-os/?demo=call&look=pip). You can change the character while the preview plays. In the app, a voice note also works offline. The seven WearDots characters blink, lean in and move their mouths during playback. Imported pets use their own poses, so the exact gesture depends on the sheet. Single pictures and the optional Dots collection have moving level bars. The watch face uses a still. Android’s animation setting and your browser’s reduced motion setting are respected.

Version 0.3 saved one pose. Update the app and use **Just change my picture** to import your sheet once more. After confirmation, `python3 setup.py doctor --json` reports `animated_pet` for the stored pet. You can switch to another character without losing the pet.

### Terminal option

Each command below is a separate example. Use `start` for a new installation. On an older release, run `python3 setup.py install` from the new kit before `personalize`. Keep the watch awake and unlocked, off the charger if it shows a charging screen.

```sh
python3 setup.py start --look felipe --language auto
python3 setup.py personalize --look alfred
python3 setup.py personalize --avatar "/path/to/my-picture.png" --offline
python3 setup.py pets
python3 setup.py personalize --pet my-pet --offline
```

- Use only one of `--look`, `--avatar` and `--pet` at a time. For example, replace `my-pet` with an ID from `pets`. Local Codex pets live in the `pets` folder inside `CODEX_HOME`, which defaults to `~/.codex`. An agent can pipe one authorized image as binary stdin to `--avatar -`. Do not paste a link or credentials there.
- Direct file import sends the selected file to the watch for processing. For screenshots with other content, use the editor first. For direct pet sheets, WearDots keeps four sets of poses and uses the neutral still or first idle frame for the watch face. Single-pose sheets remain still. The watch keeps one personal slot, plus any imported Dots collection and all built-in looks.
- Check the preview on your watch and tap **Confirm**. Canceling leaves the current picture in place. A picture-only import keeps your name and dictation language. A repeated `start` preserves an existing profile. To replace a picture, use `personalize`. The watch does not sign into ChatGPT or track subsequent avatar changes.
- Hold the character to open the picker. Tap the top button to change sets. Swipe left or right on the home screen to cycle through all installed pictures. **Settings → Connections → Pictures & pets** lets you remove your picture or the Dots collection.
- On Wear OS 4+, edit the WearDots face. Under **Look**, select **From app**. Use the crown or bezel on supported watches. If needed, select **WearDots · Portrait** under Complications. Other faces need a photo slot. Personal pictures default to hidden on faces. Use **Pictures & pets → Show on faces** to share the current picture with compatible faces. Replacing it resets this choice.

See [Privacy and verification](SECURITY.md) and [Artwork credits](THIRD_PARTY.md).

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
