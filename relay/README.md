# Connect your own dot

[Español](README.es.md) · [Back to the watch app](../README.md)

**You can try the watch app without doing any of this.** This is an experimental setup for one person, one private ChatGPT Site, one watch and one dot. There is no shared relay. A computer is needed for setup. It can be off when you send a message.

You need access to [Dots](https://learn.chatgpt.com/docs/dots/channels), Sites with a private plugin, [MCP event subscriptions](https://developers.openai.com/plugins/build/mcp-events), an owner-only Site origin under `chatgpt.site` and a service token for that Site. Availability varies. If any capability is unavailable, leave the app in local mode. Do not open up your Site, copy a browser session or use an OpenAI API key as a substitute.

## 1. Prepare the files locally

Use Python 3.10+ and Node.js 24.12+ from the source root. Choose a new directory outside the repository. These commands never deploy anything.

```sh
python3 relay/prepare.py ../weardots-private
(cd ../weardots-private && node --test tests/*.test.mjs)
```

This default build sends text. Recording and playing a voice note still work locally. If you want to send a recording as well, read the [speech notes](speech/README.md), install Zig 0.15.2, and use a different output directory.

```sh
python3 relay/prepare.py ../weardots-voice --speech
(cd ../weardots-voice && node --test tests/*.test.mjs)
```

The speech build downloads pinned Oído sources and models, verifies their hashes and compiles WebAssembly. The assets belong in your own private Site. Keep the output directory out of Git.

## 2. Set up one private Site

Start with a **new, empty, owner-only** ChatGPT Site using the supported Sites workflow in your account. The generated directory is an overlay. It contains neither a project identity nor credentials. Give the Sites assistant access to the overlay locally. You can use this prompt.

> Set up a new private ChatGPT Site for my WearDots watch. Keep access restricted to me alone. Use the supplied overlay and retain the starter's tooling and project ID. Enable MCP, a D1 database bound as DB, and the supplied SQL migration. Use worker/index.ts as the Worker entry. Copy db/schema.ts and the drizzle directory. If the overlay includes public/oido and worker/voice.wasm, serve those weights through the Site's ASSETS binding and import the WASM module. Keep the Site owner-only. Never display secrets, put them in files, or send them in chat. Stop if private access or the required service token is unavailable. Verify the build, migration, MCP tools and access before connecting anything.

For a manual setup in the Sites workspace, keep the generated project ID, build scripts and package files. Merge `"d1": "DB"` and `"capabilities": ["mcp"]` into the existing hosting configuration. Use only the overlay's `worker/`, `db/schema.ts`, `drizzle/` and optional `public/oido/` files. The overlay's package.json and tests are for local checks. Apply the migration once to the empty database using the starter's migration workflow.

Provision two **different** random 32-byte values encoded as standard Base64, each 44 characters including padding. Use the Site's secret management and a private password manager or secret handoff.

| Value | Where it belongs |
| --- | --- |
| `WRIST_VAULT` | Site secret only. Never put it on the watch. |
| `WRIST_DEVICE` | Site secret and the hidden watch credential prompt during pairing. |
| Site service token | The hidden service token prompt. Use only the credential issued for this private Site. |

The service token authorizes access to this Site. Isolate the relay from other apps or data. The Worker trusts identity set by the private Sites gateway at `/mcp`. **Never host it as an unauthenticated public Worker.** The watch uses a separate signed POST to `/wrist/watch`. It never needs your ChatGPT password or a public tunnel.

Publish with access restricted to yourself. Confirm the identity gate is active, the D1 migration is applied and the Site plugin exposes `watch_status` and `reply_to_watch`. The speech build also exposes `read_watch_audio`. Install or connect the private plugin in your own ChatGPT account. The code does not configure permission prompts for you.

## 3. Ask your dot to subscribe

Send this once to your own dot, with the private plugin connected.

> Connect WearDots to my watch. Subscribe to wrist.message. For each message, reply in my language with reply_to_watch using the same request_id. For voice notes, use read_watch_audio only for that message if available. Ask me if the recording is unclear. Ask for confirmation before taking any outside action. Check watch_status when ready.

Review the permission card if one appears. A subscription can expire or be disconnected. Ask the dot to refresh it if the link stops working. Do not send secrets to the dot.

## 4. Pair the installed app

1. Use a computer and ADB transport you trust. Check the watch identity with `adb devices -l`. From the source root, run `python3 tools/pair.py --serial SERIAL --verify-only` after replacing SERIAL. The release APK must match this version. If you built the debug APK locally, add `--dev` and keep the matching build on disk.
2. In WearDots, tap **On watch ⚙ → Connect my dot**. Leave that screen visible. There is a two-minute, single-use window.
3. Run `python3 tools/pair.py --serial SERIAL`. Enter the exact HTTPS Site origin without a path, the value of `WRIST_DEVICE` and the Site-specific service token. Both secret prompts are hidden. Never paste a token in a command, an issue or a chat. A trusted setup tool can instead pipe one JSON object with fields `origin`, `device` and `service` to `--stdin`. Do not use shell history or a file for this.
4. Verify the full hostname on the watch, then tap **Connect**. The watch checks the subscription before saving the link. Reply alerts are optional. Turn off wireless debugging when finished.

## 5. Check one message

Tap the keyboard, type a harmless request such as “Please reply with Watch ready”, tap ✓ and choose **Send to dot**. Check the inbox for the matching answer. You can now turn off the computer and try again. If you added speech, test a short recording with harmless content.

| What you see | What to check |
| --- | --- |
| Connect refuses the offer | Reopen Connect and run the helper once. Check the selected device, installed version and foreground screen. |
| Subscribe first | Confirm the plugin and subscription in the receiving dot. |
| Unconfirmed | Check the pending item with refresh. A lost acknowledgement can still mean delivery. |
| Voice stays local | Use **Settings → Check link** after deploying the speech build. The text build has no audio tool. |
| No reply alert | Check watch notification permissions. The app checks for up to 90 seconds after sending. |

**Disconnect** stops future checks and removes credentials from this watch. To revoke remote access, also unsubscribe the dot, revoke the service token and rotate the device secret. Deleting local notes does not recall messages already sent. See [privacy and retention](../SECURITY.md).
