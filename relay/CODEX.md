# Connect a new owner's private Site

[Owner instructions](README.md) · [Español](README.es.md) · [Whole setup](../AGENTS.md)

The installer supplies all watch, Worker, database, speech and message code. Use the installed Sites workflow for account operations. The owner should have to decide what to enable, approve access and check the destination. They should never need to write code or give you a password.

## Preflight

- Confirm a local, trusted release and an installed watch using `python3 setup.py doctor --json --goal watch`. If already linked, use `python3 setup.py check`. Preserve an existing link. Never use this new-project recipe to take over a Site.
- Confirm that the owner has a dot and access to owner-private Sites, private plugins with events, and private service access. Check available capabilities instead of inferring them from a plan name. Ask for the owner's permission for the requested private Site, its two secrets and owner-only deployment. Creating or rotating a Site service token needs an explicit request. If a capability is missing, keep the working local install or offer the independent [Mac option](../mac/README.md).
- Use the installed Sites instructions for the current runtime, identity, storage, plugin connection and private publication. Keep the new Site in a separate private folder. Never include the release tree or watch APKs in the Site. Check tools before running the examples below. They assume a runtime that can pass sensitive results directly between trusted tools without displaying or recording them. Otherwise use the [manual path](#manual-path).
- No cookies, account sharing, public deployment, external relay, API key, paid transcription or permission changes are required. Never print a full Site response. It can contain both a service token and source credentials.

## Prepare once

1. From an empty private folder run `node <plugin-root>/scripts/project-setup.mjs` for a new Vinext Site. Register once with the native `create_site` tool. Immediately persist the returned ID in that folder using `node <plugin-root>/scripts/set-project-id.mjs --project-id ID`. Keep the Site unpublished. Use the supported source workflow and `node <plugin-root>/scripts/install-dependencies.mjs`. Resolve any interrupted registration before retrying.
2. From the **release root**, run `python3 setup.py site /absolute/new-starter --starter --speech --get-zig`. Omit both voice flags for text only. If a pinned compiler is already available, omit `--get-zig`. The command tests the relay, checks the exact starter files, installs the Worker and migration, and enables `DB` and `mcp`. It preserves the project ID. If rejected, inspect the mismatch. Never bypass the checks on an existing project.
3. In the **private folder** run `node <plugin-root>/scripts/build-site.mjs`. Keep the supplied SQL migration and Drizzle metadata together. The migration belongs on the empty private database once. Use the normal Site build and archive workflow. The two secrets are runtime settings and never belong in a build.
4. Confirm the new ID, ownership, private access and absence of unrelated data or collaborators. Keep the selected watch nearby. Get explicit approval for a service token now if one will be needed. If you cannot verify ownership, stop before transmitting a secret.

## Private handoff

These two snippets are for a Codex tool runtime with nested calls. Inspect them and use the equivalent current tool names. Use a dedicated local POSIX PTY with no session recording. Run each snippet inside a single private tool execution. Bind `root` to the trusted absolute release directory and `project_id` to the verified, newly created ID. Select a single watch first. For multiple devices add `--serial` with the validated local ADB serial to the fixed command, never arbitrary device text.

The first snippet starts a no-echo reader and provisions the fresh Site. The watch device value travels to the helper and the Site. The vault value goes only to the Site. Keep the session number for the second snippet. Never log, persist, return or interpolate secret values. If an operation times out, check its state before repeating it.

```js
const config = await tools.mcp__codex_apps__sites_get_environment_variables({project_id});
const before = config.structuredContent;
if (config.isError || before?.project_id !== project_id || before.entries?.length !== 0)
  throw Error("Use a new Site with no existing configuration.");
let p = await tools.exec_command({
  cmd: "exec python3 -B setup.py link --handoff",
  workdir: root, tty: true, yield_time_ms: 3000
});
let status = p.output;
for (let i = 0; i < 4 && p.session_id && !status.includes("DEVICE_READY"); i++) {
  p = await tools.write_stdin({session_id:p.session_id, chars:"", yield_time_ms:1000});
  status += p.output;
}
if (!p.session_id || status.trim() !== "DEVICE_READY")
  throw Error("Watch helper did not enter private mode.");
const r = await tools.exec_command({
  cmd: "python3 -I -c 'import secrets,base64; [print(base64.b64encode(secrets.token_bytes(32)).decode()) for _ in range(2)]'"
});
const [device, vault, extra] = r.output.trim().split(/\r?\n/);
const valid = x => typeof x === "string" && /^[A-Za-z0-9+/]{43}=$/.test(x);
if (r.exit_code !== 0 || !valid(device) || !valid(vault) || device === vault || extra !== undefined)
  throw Error("Could not prepare separate secrets.");
const waiting = await tools.write_stdin({
  session_id:p.session_id, chars:device + "\n", yield_time_ms:1000
});
if (waiting.session_id !== p.session_id || waiting.output.trim() !== "SITE_READY")
  throw Error("The private session stopped before Site setup.");
const change = await tools.mcp__codex_apps__sites_update_environment_variables({
  project_id, set_values:[
    {key:"WRIST_DEVICE", value:device, is_secret:true},
    {key:"WRIST_VAULT", value:vault, is_secret:true}
  ]
});
const after = change.structuredContent;
if (change.isError || after?.project_id !== project_id ||
    !["WRIST_DEVICE","WRIST_VAULT"].every(key =>
      after.entries?.some(e => e.key === key && e.is_secret === true)))
  throw Error("Check the Site environment names and secret flags before continuing.");
text({session_id:p.session_id, readyForPrivateDeployment:true});
```

Publish the matching source and archive **only to the owner** via the supported private path, such as `save_version_and_deploy_private`. Wait for success. Check the actual audience, the sign-in gate, the applied database migration, the plugin and the exact production origin. Do not infer the audience from an empty editor list. Account-wide or workspace-wide access is too broad. No public preview URL, development tunnel, custom domain or staging endpoint is suitable.

The helper waits up to 30 minutes after `SITE_READY`. Confirm that the same local session is still running and the selected watch is awake. Bind `session_id` to that session and `verifiedOrigin` to the verified production HTTPS origin, without a trailing slash. In the second snippet read the service token from the same Site. If absent, create it only on explicit request through the supported Sites service-token tool, then recheck. Never send it to a different origin.

```js
const result = await tools.mcp__codex_apps__sites_get_site({
  project_id, include_mcp_connection:true
});
const s = result.structuredContent;
const live = s?.platform_live_url || s?.current_live_url;
if (result.isError || s?.id !== project_id || s.current_user_role !== "owner" ||
    s.status !== "active" || !s.mcp_connection || s.access_mode === "public" ||
    s.access_mode === "workspace_all" || s.access_mode === "admins_only" ||
    typeof live !== "string" || live.replace(/\/$/, "") !== verifiedOrigin ||
    !/^https:\/\/(?:[a-z0-9][a-z0-9-]{0,62}\.)+chatgpt\.site$/.test(verifiedOrigin) ||
    verifiedOrigin.length > 93)
  throw Error("Verify the owner, private deployment, plugin and exact Site origin.");
const service = s.siwc_bypass_bearer_token;
if (typeof service !== "string" || !/^[!-~]{22,8192}$/.test(service))
  throw Error("The private Site service token is unavailable.");
const offered = await tools.write_stdin({
  session_id, chars:JSON.stringify({origin:verifiedOrigin,service}) + "\n", yield_time_ms:3000
});
text({waiting:!!offered.session_id, confirm:offered.output.includes("Tap Confirm"),
      review:offered.output.includes("RETRY_READY"), finished:offered.exit_code === 0});
```

Give the owner the expected Site address privately. They compare the **whole** address on the watch before tapping **Confirm**. Poll the same session with empty input. An offer is not a verified connection. If `RETRY_READY` appears, check `doctor` and the same device. Use the literal `RETRY` followed by a newline only after review, within 120 seconds. Otherwise send `STOP`. The helper retains credentials in memory only for that session. If it expires after provisioning, check the watch first. If still unpaired, get permission to rotate just `WRIST_DEVICE` and redeploy privately. Preserve `WRIST_VAULT` or existing sealed data will become unreadable.

## Finish on the owner's account

Use the plugin connection generated by Sites. If it is already installed, verify its read-only `watch_status` tool. Otherwise use the current Sites connection workflow with the published plugin ID. No second plugin or manual server configuration is needed. The speech build also offers `read_watch_audio`. The only reply tool is `reply_to_watch`.

Run `python3 setup.py prompt --lang en` or `--lang es`. Give the text to the owner to send once to the intended dot. The same instructions are on the private landing page. The owner reviews any permission cards. Leave all permission settings to them. Run `python3 setup.py check` after activation. Confirm the linked route and requested speech capability. An end-to-end message needs the owner's test or explicit approval for one. Report the difference between an installed watch, a linked Site, an active dot and a verified reply. Turn off debugging when finished.

## Manual path

Use `python3 setup.py link` in a private, owner-controlled terminal, or `py -3 setup.py link` on Windows. Before private deployment, provision two **distinct** standard Base64 encodings of 32 random bytes each through a trusted secret manager. Mark both secret in the Site. Set `WRIST_VAULT` only on the Site. Keep `WRIST_DEVICE` available for the hidden device prompt. After deployment the owner enters the verified HTTPS origin, device value and Site service token locally. If the platform provides no private way to transfer a required value, leave the connection pending.

A trusted local integration may instead write a single JSON object with exactly `origin`, `device` and `service` through an anonymous pipe to `python3 setup.py link --stdin`. Files, arguments, environment variables, shell history and chat are unsuitable for secret values. Avoid any route that would expose them to the agent transcript.
