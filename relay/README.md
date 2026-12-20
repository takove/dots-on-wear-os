# Message your dot with the computer off

[Español](README.es.md) · [Watch installation](../SETUP.md) · [Instructions for Codex](CODEX.md)

Your watch sends messages to a private ChatGPT Site in **your account**. Your dot subscribes to that Site. Once paired, the watch only needs Internet access. This route gets its own conversation. For your existing ChatGPT thread or calls, use the [Mac option](../mac/README.md).

## Set it up with Codex

After installing the watch app, open the release folder in Codex on the same computer. Copy the following request. Delete the voice-note sentence if you prefer text only.

> Connect my watch to my own dot with my computer off. Follow AGENTS.md and relay/CODEX.md. Check that my account supports a private Site, an owner-only plugin, events and a service token first. Include English and Spanish voice notes. Ask before creating the Site or a token. Keep credentials out of chat and source. Show me which address to verify on my watch, give me the one message to send to my dot and check the connection afterward.

Codex can run the installer and prepare the Site. You approve the private deployment, compare the Site address on the watch, connect the plugin and send the subscription request to your own dot. Never send your password, session cookie, pairing code or Site secrets to any chat.

You need a [dot](https://learn.chatgpt.com/docs/dots/channels) that can receive [plugin events](https://developers.openai.com/plugins/build/mcp-events), private Sites with an owner-only plugin and a Site service token. Access varies by account. If an option is missing, you can still use local notes and the independent Mac connection. Keep the relay private even for testing.

## What happens during setup

1. **Prepare your Site.** Use the installed Sites workflow to create one empty, owner-only Vinext project outside the release directory. Keep its assigned project ID and install its dependencies. Run one of the commands below from the release root. Use Python 3.10+ and Node.js 24.12+. The speech build also needs Git and enough space for [Oído](speech/README.md). The installer runs the tests and checks the starter before applying the files. It never deploys by itself.

   ```sh
   # Text and system dictation
   python3 setup.py site ../my-watch-site --starter

   # Or include original voice notes in English and Spanish
   python3 setup.py site ../my-watch-site --starter --speech --get-zig
   ```

   Replace `../my-watch-site` with the actual new starter directory. For a standalone local build, omit `--starter` and use a new, unused output path. You can run the tests with no Site, credentials or watch.

2. **Configure and deploy privately.** The helper supplies the Worker, database schema, migration, plugin tools and optional speech engine. Follow [the handoff guide](CODEX.md) for the two separate Site secrets and a private deployment. Check the owner-only gate, database and plugin connection. The plugin has `watch_status` and `reply_to_watch`. With speech it also has `read_watch_audio`. There is no separate API key.

3. **Approve the watch.** Compare the full private Site address on the watch, then tap **Confirm**. A valid Site can pair before the dot subscribes. If you manage the secrets yourself, run `python3 setup.py link` in a private terminal. Enter the HTTPS origin, the watch credential and the Site service token when prompted. Only the origin is visible. Keep the vault secret on the Site.

4. **Connect your dot.** Connect the private plugin in the same ChatGPT account. Open the private Site or run `python3 setup.py prompt`. Send that one message to the dot you want to reach. It asks the dot to subscribe to `wrist.message` and reply to each watch request in your language. Review any permission cards yourself. You can keep approval prompts enabled.

5. **Verify and unplug.** Run `python3 setup.py check` with the watch awake. This refreshes the subscription and speech status without sending a message. Turn off wireless debugging. Send something harmless like “Reply with Watch ready” from **Watch** chat and wait for the answer. Close the laptop and try a short voice note if you enabled speech.

## When something changes

| Symptom | What to do |
| --- | --- |
| Paired, waiting for your dot | Check the plugin connection. Ask the same dot to subscribe or refresh its subscription, then run `check`. A subscription can last up to seven days before renewal. |
| Setup no longer sees the watch | Reconnect to the current wireless debugging address. Run `python3 setup.py doctor` before making a new offer. |
| No audio option | Verify the speech deployment, select **Watch** chat and refresh the link. System dictation sends text. |
| Unconfirmed | Hold the time in chat to look up the receipt. The message may already have arrived. |
| No alert | Check notification access and Night mode. The watch checks for up to 90 seconds after sending. |

Disconnecting on your wrist keeps local notes. To revoke access remotely, cancel the subscription, revoke the service token and rotate the device secret. See [privacy and retention](../SECURITY.md).
