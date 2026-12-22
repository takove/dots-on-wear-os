# Dots on Wear OS

I wanted to talk to my dot from my Galaxy Watch4 while my laptop was closed. I can send a voice note, lower my wrist and tap the reply to hear it in English or Spanish. Live calls still need my Mac.

**[Try a silent call](https://takove.github.io/dots-on-wear-os/?demo=call&look=lime&lang=en)** · [Dots portraits](https://takove.github.io/dots-on-wear-os/?look=alfred) · [Use your own](https://takove.github.io/dots-on-wear-os/?look=mine) · [Download the kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.4.0/Dots-on-Wear-OS-0.4.0.zip) · [APKs and checksums](https://github.com/takove/dots-on-wear-os/releases/tag/v0.4.0) · [Español](README.es.md)

<p>
  <img src="docs/screens/home.png" width="22%" alt="Home on a round watch with the Lime character">
  <img src="docs/screens/listening.png" width="22%" alt="Lime listening with green bars beside its face">
  <img src="docs/screens/speaking.png" width="22%" alt="Lime answering with an open mouth and purple bars">
  <img src="docs/screens/chat.png" width="22%" alt="Two sample messages about meeting for coffee">
</p>

These Wear OS emulator captures show a simulated call and sample messages. The browser demo is silent and uses no microphone or account.

## See who’s talking

Try the call above and switch between the seven WearDots characters while it runs. Watch Lime lean in as you speak. Green bars show your voice. When the bars turn purple, your dot is talking. The mouth follows the volume of the reply and closes in the gaps. The browser simulates both sides.

On the watch, try this with a local voice note. The same reactions work in live calls, in-app dictation and read-aloud replies. The watch face stays still. Photos and the six linked Dots portraits use the listening and playback indicators only.

## Put your dot on your wrist

- **[Dots](https://takove.github.io/dots-on-wear-os/?look=felipe)** shows Felipe, Blossie, Iggy, Todd, Alfred and Jojo. Choosing a Dots look in setup downloads the six original portraits from OpenAI’s image host for your watch. Hold the character to switch between them offline.
- **[My own](https://takove.github.io/dots-on-wear-os/?look=mine)** lets you paste a screenshot of your dot, crop a photo or preview your pet listening, talking and thinking. Leave **Keep animation** checked to save the pet’s poses. For a single picture, uncheck it and choose a still. Save the PNG, then choose **Set up with Codex**. If you already use WearDots, choose **Just change my picture**.
- **Use my current pet with Codex** asks your agent to use a permitted ChatGPT Work pet export or an installed Codex pet. For a custom ChatGPT dot, bring a picture. WearDots cannot automatically read your dot’s appearance from your account.

**Upgrading from 0.3?** Import your pet sheet once more for motion. The earlier version kept only a single picture. Built-in characters animate automatically.

You decide what reaches your watch. Confirm the preview there. A picture changes how your dot looks, never who receives your messages. [Picture and watch face setup](SETUP.md#pictures-and-pets) · [Artwork credits](THIRD_PARTY.md)

## Connect your own dot

1. [Pick a look](https://takove.github.io/dots-on-wear-os/), choose **Set up with Codex** and select the features you want.
2. Paste the prompt into Codex on the computer you’ll use to pair your watch. The installer checks your devices, verifies the signed downloads and applies your choices. No Android Studio or code changes needed.
3. Check the pairing details on your watch. For messaging away from your computer, connect the private plugin and send the setup message to your own dot once.

Prefer to start here? Copy this into Codex.

> Set up WearDots from https://github.com/takove/dots-on-wear-os/tree/v0.4.0 on my own Wear OS watch. Read AGENTS.md and SETUP.md. Run python3 setup.py doctor --json, then use the included installer. Prioritize messages and voice notes with the computer off. Keep codes and credentials out of chat. Check with me before creating a private Site, changing audio settings or sending anything. Verify each feature and tell me what still needs my attention.

## What works where

| What you want | What you need |
| --- | --- |
| Save the last 12 text or audio notes, play them back, try the reader and change your look | The watch app. Local notes stay on the watch. |
| Message your dot with the computer off | Internet on the watch, a private ChatGPT Site and a dot that can subscribe to its plugin. |
| Send the original recording, up to 20 seconds | The optional English and Spanish speech build on that Site. You can preview the note before sending. |
| See and reply to recent messages from your existing ChatGPT conversation | The optional [Mac bridge](mac/README.md), with your dot open in one Chrome tab on the same Wi-Fi. |
| Make a two-way call | That Mac bridge with calls enabled, a visible call button, BlackHole 2ch and SwitchAudioSource. The Mac stays awake. |
| Add the matching face | Wear OS 4 or later. Choose it in the watch face picker after installation. |

**Watch and ChatGPT are separate conversations.** Tap the time in the chat to switch. The Watch route uses the private plugin. The ChatGPT route shows the recent conversation visible in Chrome. The app never merges the two histories. Changing the character only changes its appearance.

## Install it yourself

Use Wear OS 3 or later, Python 3.10+ and a computer on the same trusted network. Extract the [release kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.4.0/Dots-on-Wear-OS-0.4.0.zip) and open a terminal in its folder.

```sh
python3 setup.py start
```

On Windows use `py -3` in place of `python3`. If you already have WearDots, install over it to keep your notes. The app and face use the same community signing key. You decide whether to switch faces and grant microphone or notification access.

[Step-by-step guide](SETUP.md) · [Private Site](relay/README.md) · [Mac and calls](mac/README.md) · [Build and tests](DEVELOPMENT.md)

## On your wrist

- Hold the character or swipe up for the picker. Use the top button to switch sets or swipe sideways on the home screen to cycle through installed looks.
- Tap the character to connect or open chat. In Watch chat with speech enabled, tap the mic for an audio note and hold it for dictation. You can swap the two in Settings.
- Tap a message to read or hear it. **Hear reply** plays a voice-note response with an installed voice. **Sound & alerts** has separate controls for reading and calls, plus a one-hour Night mode.
- With alerts enabled, the watch checks for a reply for up to 90 seconds after sending. Hold the chat heading to refresh later. If a message says **Unconfirmed**, refresh before sending another copy.
- The phone button opens call controls. Press the green button to start. Change the level during a call with the speaker control or a supported rotating bezel.

WearDots is an independent, sideloaded test build. It includes original artwork. There’s no shared account, relay or API key. Private Sites, plugin events, voices and call availability depend on your account and devices. The Chrome bridge can stop working when the website changes.

[Privacy and verification](SECURITY.md) · [Credits](THIRD_PARTY.md) · [MIT license](LICENSE)
