# Optional Android Extension Architecture

## 1. Scope

Mochi extensions are separately installed Android APKs that provide optional
capabilities without increasing every base APK. Most expose typed Tools;
Headset assistant is an input extension. They are not Agent Skills,
downloaded scripts, remote MCP servers, dynamic-feature splits, or dynamically
loaded DEX/JAR files.

The extensions are **Mochi Mi Home Extension**, an optional unofficial
connector for selected Mi Home devices, **Mochi Termux Extension**, an
optional local shell connector, **Mochi WebDAV Files Extension**, a scoped
remote-file connector, **Mochi Home Assistant Extension**, a client for an
existing HA MCP Server, **Mochi WorkBuddy Extension**, a PC assistant client,
and **Mochi Headset Extension**, a system-assistant input entry.
The host accepts only explicit
official package IDs signed by the same release certificate as Mochi.
Arbitrary third-party extension discovery is not supported.

## 2. Module and package layout

The optional `:extensions:headset` (`com.example.mochi_pet.extension.headset`)
is a system assistant, not a model-facing Tool. It has no launcher, microphone,
network permission or Tool schema. It owns headset routing, the private bottom
voice panel, setup and the one-turn interaction. Its private turn Activity is
not exported. On Android 12+ unlocked turns keep the assistant session UI
disabled and reuse the host's existing Chat task bubble, including its timing,
queue selection, gestures and authorization gates. Locked turns retain the
bottom Activity panel. Setup and the host's shared voice service use explicit components
and the shared signature permission; each voice request also validates the
calling UID's allowlisted package and signing identity. The extension handles system
assistant sessions on Android 12+ and the protected Assist activity on earlier
versions to preserve the system recognizer. The Bluetooth command entry is
restricted to privileged Bluetooth callers. No assist context is requested.
See [voice routing](VOICE_RUNTIME.md#headset-assistant).
Voice clients configure a versioned, typed audio policy before preparation
(voice policy version 6). The extension chooses the reply output endpoint,
optional cue output endpoint, allowed input types and focus
behavior; the host validates that configuration and enforces it at capture and
playback. The host persists generic external-session reply ownership and
capabilities, not earphone message-ID conventions. Matching host/extension
versions are required; an unconfigured or unsupported voice client fails
without starting capture.
Configuration claims an opaque client Binder token. Requests, close,
callback failures and Binder death release only that owner's session; a busy
or stale client cannot close another turn. Entry registration is a separate
authenticated operation on the same bridge and never prepares speech.
The client can receive a question or browser handoff during preparation or
while awaiting a reply. It directs prompt playback and sends a continuation
for the same task. Browser handoff uses a fixed phone cue, never voice input.
Its separate browser-entry wait ends on takeover or resolution, before the
same-task continuation waits for the Agent reply. The extension does not
replace that continuation connection on a new gesture after takeover.

```text
android/
├── app/
├── extension-api/
├── extension-ui/
└── extensions/
    ├── mijia/
    ├── termux/
    ├── webdav/
    ├── homeassistant/
    ├── headset/
    └── workbuddy/
```

| Module | Application ID / namespace | Responsibility |
| --- | --- | --- |
| `:app` | `com.example.mochi_pet` | Host UI, trust validation, Tool adapter, trusted cards |
| `:extension-api` | `com.example.mochi_extension` | AIDL and immutable cross-process models |
| `:extension-ui` | `com.example.mochi_ui` | Shared theme, cards and connection setup shell; no authorization or execution ownership |
| `:extensions:mijia` | `com.example.mochi_pet.extension.mijia` | QR login, Xiaomi cloud/MIoT, device Tools, images |
| `:extensions:termux` | `com.example.mochi_pet.extension.termux` | Termux setup, background shell submission, task state and termination |
| `:extensions:webdav` | `com.example.mochi_pet.extension.webdav` / `com.example.mochi_webdav` | HTTPS WebDAV, encrypted connection, scoped file operations, private binary staging and native file pickers |
| `:extensions:homeassistant` | `com.example.mochi_pet.extension.homeassistant` / `com.example.mochi_ha` | HA MCP client, local OAuth/PKCE, encrypted multi-instance connections and explicitly selected remote tools |
| `:extensions:workbuddy` | `com.example.mochi_pet.extension.workbuddy` / `com.example.mochi_workbuddy` | Official-page sign-in and user-selected desktop conversations |
| `:extensions:headset` | `com.example.mochi_pet.extension.headset` / `com.example.mochi_headset` | Assistant setup, permissions, gestures, headset routing and private voice panel; bound access to shared host speech/Agent services, no Tool schema |

All Mochi applications use `minSdk 26`, the same release version, and the same
signing key. Each extension is one universal APK, bundling its dependencies'
supported ABIs together rather than producing ABI splits. The host both defines and requests the shared signature-level
bind permission; defining the permission alone does not authorize the host to
start the protected extension Service or configuration Activity.

Static first-party model-facing Tool descriptors live in
`agent_resource/tools/extensions/<id>/definitions.json`, not inline Kotlin.
The shared API build copies these small descriptors into generated
`extension_tools/` APK assets; `BundledExtensionTools` loads and caches typed,
validated definitions. English annotation checks preserve enum/default/example
literals. Executors, permissions, connection state and execution-context rules
remain native Kotlin. WebDAV still injects its live connection revision after
loading the static descriptor. Editing a resource cannot install or enable an
extension or grant permission.
Home Assistant is deliberately different: its remote MCP schemas are discovered,
bounded, selected by the user and persisted inside the extension. It has no
bundled inventory pretending to describe every HA installation. The host's
existing model-schema preparation/disclosure path still applies.

## 3. Installation and discovery

The Tools surface contains a stable Mi Home card even when the package is
absent. **Install extension** resolves the corresponding universal Mi Home,
Termux, WebDAV, WorkBuddy, Headset or Home Assistant APK in Mochi's latest stable release and opens that
asset directly. Like app updates, Chinese Android systems use the CNB index
and verify the mirror file size before opening it; other systems use GitHub.
It validates the exact package filename, repository/tag URL,
uploaded state and nonzero size; it never substitutes another extension or the
base app. Missing assets or lookup failures show retry feedback, not a Release
page disguised as a download. Leaving the surface cancels pending navigation.
The external browser handles downloading; Android owns installation confirmation. Mochi never
silently installs packages or requests broad package installation access.

Headset has a persistent card in the same Extensions list, not in Speech
settings. The card exposes only installation/trust status and an install/open
action. It reuses the release downloader and common localized configuration
Activity launcher; default-assistant status and all setup guidance belong to
the extension. It has no Binder Tool discovery, Tool enable switch, or
model-visible placeholder Tools.

The extension manifest has no `MAIN/LAUNCHER` activity. Its label and icon are
visible only in the system installer and Android application settings.

Before binding, the host validates:

1. exact application ID;
2. exact exported service class;
3. same signing-certificate lineage as the host;
4. the signature-level bind permission and protected configuration Activity.

Once those static checks pass, the card reports the package as installed and
trusted even if Android has not started its process yet. **Connect Mi Home**
remains available and launches the protected configuration Activity directly;
this is required on systems that keep a newly installed no-launcher package in
the stopped state or block its first background Binder start. Binder metadata
then validates the supported API version, minimum host version, identity, and
bounded Tool definitions before any Tool becomes available.

Package install, replacement, removal, force-stop, Binder death, and host
restart trigger rediscovery. No discovered extension is automatically enabled.

## 4. Binder contract

The shared API provides immutable Parcelable values and asynchronous AIDL
callbacks for:

- extension metadata and protocol version;
- connection state;
- bounded Tool definitions;
- Tool execution by request ID;
- cancellation by request ID;
- launching extension configuration through an explicit Activity intent;
- opening one bounded read-only attachment by opaque ID.

The optional `file_stream_v1` capability appends `openFile` to the Binder
interface without changing existing transaction order or the base protocol
version. Only WorkBuddy advertises it. The host checks the live trusted
metadata and connection revision before calling; older extension APKs are
never called through this method. Other extensions return unsupported.
It passes a read-only regular-file descriptor, never a path or byte array.
This is a separate contract from camera image attachments.

The configuration intent may carry only the host's resolved Chinese or English
UI language tag under the shared protocol constant. This keeps a separate
extension APK aligned with Mochi's in-app language selection without exposing
host settings or storage.

Binder calls never carry account passwords, service tokens, encryption keys,
raw cookies, image byte arrays, Android
`Context`, Room entities, model prompts, or navigation directives.
Filesystem paths and executable shell text are allowed only in the explicitly
approved Termux contract below, never the Mi Home contract.

Each request has a unique ID. Exactly one terminal callback is accepted.
Cancellation, timeout, Binder death, or stale Agent session invalidates later
callbacks. The service must not keep an IPC Tool call running after cancellation.
Termux submitted jobs have a separate lifetime: cancelling the IPC wait does
not terminate a job. Only `termux_task stop` requests process-group termination.
The Host deadline includes a short callback-delivery grace period beyond the
request deadline so the service owns the terminal timeout result. Camera event
image retrieval receives 14 seconds plus one second of Host callback grace,
bounding the user-visible wait to 15 seconds. Other current Mi Home Tools use
60 seconds plus the same callback grace.

## 5. Tool lifecycle

An extension Tool is eligible only after trust validation, protocol
negotiation, successful provider connection, provider enablement, and
individual Tool enablement. Definitions are loaded before each top-level Agent
registry is assembled so install, update, logout, and switch changes take
effect without restarting Mochi.

Mi Home keeps its aggregate provider disabled by default after connection, but
all child Tool definitions default to enabled. The first provider enablement
therefore activates all supported Tools while preserving the user's ability to
disable individual Tools afterward.

The host validates Tool names and JSON Schema, then wraps each remote definition
in an `ExtensionAgentTool` through `AndroidMochiExtensionClient`. Arguments and results pass through the same
bounded typed envelopes as native Tools. Extensions cannot directly navigate,
render UI, call the model, register Skills, invoke native Tools, or see other
extension results.

Mi Home, WebDAV, WorkBuddy and Home Assistant Tools remain excluded from Scheduled Agents and Subagents. Termux
is available to both when connected and enabled, with live provider/Tool checks
and no separate background authorization.

### WorkBuddy PC assistant

The signature-protected setup Activity opens the official WorkBuddy web page.
The user signs into their own personal account, then selects one online desktop
that permits mobile connections. The extension independently implements the
unofficial desktop relay protocol; it is not the enterprise OpenAPI, an MCP
server, CLI wrapper or additional desktop bridge. No publisher OAuth app,
client secret, Worker or public callback is required. Protocol changes can
break compatibility; local fixtures do not establish Windows interoperability.

The login cookie stays in the extension's Keystore-encrypted no-backup file,
never Binder, host storage or model arguments. The temporary login WebView
clears cookies, web storage and cache when disposed. Short-lived relay credentials and
channel keys stay in memory. HTTPS/WSS endpoints use normal TLS verification
and exact WorkBuddy-host validation; replies require authenticated envelopes.
Transport requests are bounded and uncertain writes are never automatically
replayed. The Application-owned Store reuses one relay across short Binder
bindings; Service destruction cancels its calls, not the shared connection.
The Store serializes relay operations and closes the connection after 90 seconds
without a relay operation. New operations cancel the idle timer; active operations
are never interrupted by it. Disconnect or expired authorization closes it
immediately. Process death loses the in-memory connection; no persistent service
or background keepalive is introduced.

`workbuddy_chat` remains one deferred, non-Base, foreground-only Tool, with
`status/list/create/read/send/cancel`. The user, not the model, selects the
desktop. Runtime validation enforces action-specific fields. Read results
project bounded user/assistant text, not reasoning or tool payloads. The default
preview is three records with an 8,000-code-point total text budget; `limit`
can request up to twelve. Versioned targeted text continuation retains the
original remote-page anchor and marks truncation without claiming the bounded
provider page is complete desktop history. Internal receipt matching is unchanged.
The exact read parameters and result fields are owned by
[Tool contracts](AGENT_TOOLS.md#11-agentlink-companion-provider).
Cancellation
requires the latest running request ID and does not imply cancellation has
completed. The host binds explicit enablement to the session revision, never
to a provider credential.

`workbuddy_files` is a separate, default-off, foreground-only deferred Tool.
The host's Task files switch controls it independently of chat; disabling the
provider or changing accounts requires enabling files again. Stale registries
are revoked, including active waits. It supports task-scoped `list/read/download`.
Every read/download refreshes the selected task's artifact list and requires an
exact returned artifact ID; model-supplied desktop paths and URLs are rejected.
Lists expose only IDs, safe display names and MIME metadata. Reads default to
4,000 Unicode code points of inline text, expandable to 16,000 per call.
Versioned offsets continue unchanged text; membership and content are refreshed
on each call. Truncation and continuation are explicit, without rendering HTML,
invoking binary analysis or implicitly downloading originals.

Only an explicit download invokes `wb:artifacts:locate`, which may upload a local
desktop file to Tencent storage and create a share link. Lists, text reads and
background receipt checks never invoke it. Relay publish bodies are one-shot,
including against HTTP 503 retry hints; failed/uncertain writes are not replayed.
Downloaded addresses never cross Binder or enter model results. A separate
credential-free HTTPS client rejects redirects, proxy inheritance and non-public
literal/DNS addresses; it streams bytes with cancellation and a 45-second limit.
Downloads are not declared complete until the bounded local copy is closed.

Original files use extension-private cache staging, not the camera attachment
contract: 20 MiB per file, four files, 40 MiB total, at most one hour.
Workspace-supported formats are TXT/MD/CSV/JSON/HTML, JPEG/PNG/WebP, PDF, DOCX
and XLSX. Unsupported types fail before locate. Cache IDs are internal,
process-local and bound to the session revision. The host immediately consumes
the read-only file stream; opening unlinks the cached copy. Expiry, process
restart, sign-in and disconnect invalidate remaining cache capabilities.
File operations share the session mutex with disconnect.

The host verifies the byte count and SHA-256 while streaming through the shared
Workspace importer, which checks authorization and commits atomically under
`workbuddy_ws/<unique-id>/<safe-name>`. Same-name downloads never overwrite one
another. Only successful Workspace persistence returns `state=saved` with the
actual `directory/path/name/bytes/mime_type/version`; internal transfer IDs and
provider addresses are removed from the model result. Cancellation, revocation
or integrity failures discard staging instead of exposing a partial file.
No file picker, manual save or automatic binary model attachment is involved.
Saved Workspace copies and Tencent-side shares survive extension cache removal
and disconnect. The upload-retention cleaner does not target `workbuddy_ws`.
The Skill discloses the file Tool only when enabled alongside WorkBuddy chat;
file access is not required for Skill readiness.

There is one outstanding PC conversation receipt. While resumed, Mochi checks
for a new request matching the submitted text every 30 seconds until a reply, intervening
user input or a 24-hour timeout. A unique network-constrained WorkManager job
can also check the existing receipt after 15 minutes with linear retry backoff.
Only the internal `_check` call is permitted in that background context, never
a model Tool. Acknowledgement matches the submitted version and removes the
excerpt; the latest ID and status remain queryable until another send or disconnect.
`workbuddy_chat status` with `message_id` and the existing `follow_up check`
share this cached read-only receipt lookup. Without `message_id`, `status`
retains its computer-status behavior. Neither receipt lookup queries the remote
service, consumes a report, sends work or creates another watch.
The receipt is persisted before send; a failed/uncertain acknowledgement must
not cause replay. A `NOT_ACCEPTED` error denotes proven non-publication or an
explicit relay rejection, records `not_accepted` under the latest receipt ID, and releases
the pending-send guard so the user can explicitly submit a new task.
Receipt cleanup tracks the start of publish independently of exception type:
preparation failures, subscription timeouts and cancellation before publish
release the guard and record `not_accepted`, while propagating the original error
or cancellation to the caller.
Once publish starts, HTTP 5xx, connection loss, timeouts, cancellation, and generic
desktop execution errors remain uncertain and keep the receipt. Neither failure class triggers
automatic retries. Until acknowledgement, an uncertain/newly submitted send returns `already_waiting` or `report_pending`
without contacting the provider or overwriting the receipt. Disabling the Tool
cancels the job; re-enabling resumes checks. Disconnect clears the session.
If a successfully read and validated extension snapshot confirms disconnection
or a changed session revision, the host clears the old waiting state, stops its
foreground loop and cancels its background receipt job. A permission failure
during a check prompts one fresh snapshot to detect authorization expiry.
Binding failures and other transient errors retain the existing receipt and
retry policy; a default disconnected snapshot from a failed bind is not proof
of revoked authorization. Stale checks cannot cancel a newly enabled session.

### Home Assistant MCP client

`:extensions:homeassistant` is an optional MCP **client**, never an embedded HA
server, another Agent, or a parallel REST device-control implementation.
It reuses the signature-protected Binder/configuration protocol and shared
extension UI. `HaApplication` owns one encrypted, no-backup DataStore.
Up to four independently user-named instances are supported. Credentials,
refresh tokens and configured addresses remain inside this APK.

Onboarding uses HA's `/auth/authorize` and `/auth/token` with S256 PKCE, a random
state, and a temporary `127.0.0.1` listener. The loopback URL is also the client
ID, accepted by HA's same-origin IndieAuth redirect validation; no published
website or externally accessible callback is required. The listener is bounded
to three minutes and closes on completion/cancellation. The exact client ID is
retained with the encrypted refresh token. Long-lived HA access tokens are an
alternative. Refresh happens before expiry, never by replaying a tool call.
Removal deletes local credentials; remote revocation remains explicit in HA
Profile > Security, as stated by both removal dialogs.

Only configured `/api/mcp` or individual tool-set endpoints are contacted.
Prefer Device control (`/api/mcp/assist`) where supported by the installed HA
version; the main endpoint may include administrator tools. A main-endpoint
read-only option does not apply to individual tool-set URLs. OAuth scopes and
read-only tool annotations are not substitutes for server-side permissions.

HTTPS uses normal certificate/hostname verification and allows a configured
custom port. Private IPv4, carrier-grade NAT, loopback and IPv6 ULA access
requires explicit LAN consent plus this APK's Android 17 LAN permission.
Plain HTTP additionally requires separate consent and resolves only to private
addresses. Unspecified, multicast and link-local targets are rejected.
Literal IPs and every DNS lookup are checked; redirects, proxy inheritance
and connection-failure retries are disabled. No general web/MCP policy is relaxed.

The transport supports Streamable HTTP JSON and bounded SSE responses,
initialization, session/protocol headers and paginated `tools/list`. It does
not subscribe to events, execute server-initiated requests, fetch resource
links or expose binary attachments. Remote errors, mismatched IDs, oversized
responses and uncertain actions remain errors, not success-shaped fallbacks.
Credential values are redacted from remote metadata/results before Binder.

At most 128 tools/512 KiB of metadata can be discovered per connection.
At most 32 tools/384 KiB of schemas and descriptions may be selected in total.
Every tool is initially unselected. Stable `ha_` aliases include connection
identity and a fingerprint of the remote name, description, schema and risk
hint; changes cannot inherit approval. Before dispatch, the extension
reinitializes/discovers and checks that the selected fingerprint is unchanged.
The host strips the opaque connection revision from model schemas and injects
it into the IPC request. Both host enablement revisions and extension
connection revisions reject stale calls/results; host disablement and
extension connection changes cancel in-flight work. Cancellation cannot undo
already dispatched device actions; query state before any explicit retry.
The extension remains foreground-Main-Agent-only, including source-tagged
Channel turns in that Main Agent, not Scheduled Agents or Subagents.

### Mi Home control and verification

MIoT properties/actions retain their owning service name. Television power
uses only the `television` service's writable `on` property or zero-input
`turn-on`/`turn-off` actions. A `remote-control` power action opens a menu on
some models; it is not a direct shutdown fallback. BLE-local power actions
are not advertised as cloud controls. Discovery reports `power_values` and
`readable_state` alongside the normalized `power` operation.

The public `xiaomi.tv.rmi1` specification has a direct shutdown at service 2,
action 1 and a same-named power-menu action at service 7, action 1. Selecting
by action name alone must never let the latter overwrite the former. It has no
readable power property, so cloud acceptance cannot prove physical shutdown.

Device, television and camera-setting controls write once, then automatically
read the corresponding result property up to three times, 500 ms apart,
within a six-second readback deadline. Curtain position checks current position,
not the target-position setting. Actions without a comparable readable result
return unavailable immediately; no unrelated-property polling or blind OK key.
Verification returns `confirmed`, `not_confirmed`, or `unavailable`, with a
reason, attempts, and available observation/property error code. A successful
write followed by a failed read remains `command_accepted=true` with explicit
failed verification, not a generic command failure that invites resubmission.
Parent cancellation propagates; no write is retried to obtain verification.
Cloud and authorization responses remain cancellable through body consumption,
so stalled response bodies cannot outlive the readback deadline.

Property reads match device/service/property IDs rather than array order and
preserve per-property error codes in `state_errors`. Missing/duplicate identities
are protocol errors. Offline, null, errors and expired authorization do not
confirm power-off. Matching a setpoint confirms the setting, not a physical
effect such as the room reaching the requested temperature.

The Mi Home Skill consumes this result rather than promising a later check.
With older extensions it requests one post-control state read when the relevant
property is available. Scenes retain command-acceptance-only semantics because
they can affect several devices without a declared comparable result.

### Termux execution

The trusted Termux connector has exactly `termux_exec` and `termux_task`.
Termux itself remains a separately signed, independently installed app. The
connector alone requests `com.termux.permission.RUN_COMMAND`, targets the
explicit `com.termux.app.RunCommandService`, and declares package visibility.
It does not require root, SSH, accessibility or overlay permission.

The configuration Activity provides official installation guidance, a visible
copyable command that preserves other `termux.properties` settings while
enabling `allow-external-apps`, Android permission access, and a callback-based
connection test. It cannot modify Termux's private settings before external
access has been authorized. The test installs the bundled `runner-v1` script
under Termux's private `~/.local/state/mochi-termux/` directory and checks
required shell utilities. There is no downloaded bootstrap code.
Bundled shell assets use LF line endings, enforced by `.gitattributes` and
`verifyFormatting`. The helper installer also normalizes CRLF before encoding
the bundled script; it must not normalize user command text. Setup prints
`MOCHI_SETUP_SAVED` after saving settings, not as evidence of a working connection.

Both tools execute automatically for foreground, scheduled, and subagent
registries once connected and enabled. There is no command approval dialog,
voice approval path, or separate background permission. Native task-manager
buttons operate only on extension-owned task IDs without sending their output
to the model. Tool results used by the Agent do go to the configured Provider;
the provider card and setup disclose this. No heuristic claims to classify arbitrary
shell as safe. This is not a filesystem, network or credential sandbox.

All registries require provider enablement, individual Tool enablement, and a
connected trusted extension. They expose the dependent Skill only if enabled
and its required Tools are present. Every execution rechecks the switches;
`TermuxRuntimeState` invalidates already assembled registries even after
re-enablement and tracks task views without approval state. None of these
switch changes terminate submitted shell jobs. There is no separate background
authorization switch, and upgrades do not automatically enable a provider or
individual Tool preference.

The host binds an `ExtensionToolScope` to each adapter and sends the actual
`foreground_main`, `scheduled`, or `subagent` execution context over Binder.
The same-signer Termux service accepts all three validated contexts; the host
owns user authorization. Mi Home continues rejecting non-foreground contexts.
The same automatic-execution policy applies to all three Termux contexts.

Commands are limited to 16 KiB UTF-8, an absolute working directory, and a
1–1800 second execution deadline (default 120). Commands run non-interactively
with closed stdin. Native submission records a random task ID durably before
dispatch; transport uncertainty never triggers a retry. A mutable, explicit,
one-shot PendingIntent targets a non-exported result receiver, with a unique
action and fixed request ID. Commands and raw output never enter app logs or
Provider-share data.

The bundled supervisor owns process groups, a deadline watchdog and FIFO
output drains. Each stream retains at most 16,385 bytes, returns the first
16,384 and reports truncation. Large output is drained rather than filling disk
or deadlocking the command. Process identity includes Linux start time before
group termination, reducing PID-reuse risk. This is best-effort management:
unrestricted commands can detach or modify their own Termux environment.
Neither cancellation nor a completed supervisor proves detached descendants
have ended. Missing evidence is `unknown`, never successful completion.

Up to 100 task IDs are retained in private extension preferences (no backup).
Bounded output remains in Termux until explicitly forgotten after confirmed
completion. Termux owns command lifetime; it may outlive Mochi, while Android
may still kill it. Reconnection reinstalls the same versioned helper without
deleting tasks. Interactive terminal takeover and persistent-service supervision
are not provided.

### WebDAV Files

The WebDAV provider and `builtin:webdav-files` Skill default to disabled.
`webdav_list` and `webdav_read` default to enabled; `webdav_write`,
`webdav_manage`, and `webdav_transfer` require separate enablement. The Skill
requires only the two read Tools; it cannot register or enable any Tool.
Both host and extension reject non-foreground execution contexts.

The extension owns one HTTPS endpoint, root folder and Basic-auth account,
encrypted together with AES-GCM/Android Keystore in backup-excluded DataStore.
Configuration probes use read-only Depth-0 PROPFIND before saving. Changing
endpoint/account requires a replacement application password; retaining the
same connection does not discard staged files. No password is restored into
the editable form. The Activity protects screenshots and uses the shared theme.

All paths remain below the configured root and on the exact origin. Reject
dot segments, separators, dangerous nested percent encodings, cross-origin or
out-of-root hrefs, and root mutations. DNS results and IP literals both enforce
the address policy. RFC1918/CGNAT/IPv6 ULA require the explicit LAN setting;
Android 17 additionally requires the extension's own local-network permission.
Loopback, link-local and other rejected special addresses are never allowed.
Use normal platform TLS trust and hostname verification, no proxies, automatic
redirects or connection retries. Only a single read-only PROPFIND redirect
adding the exact same collection's trailing slash is accepted.

XML listing bodies are bounded to 2 MiB, 1,000 entries and depth 16. Reject
entities/DOCTYPE, incomplete documents and invalid/out-of-scope responses.
List/search returns at most 100 entries. Non-recursive `next_offset` pages are
fresh, sorted listings, not a stable snapshot. Recursive filename search is
bounded to 32 directories, depth five, 64 queued folders and 2,000 scanned
entries. Report truncation; this is not full-text search. Nutstore may impose a
750-entry server limit: flag potentially incomplete results; no undocumented
server-pagination headers are guessed.

Text is bounded to 32 KiB UTF-8. New PUT uses `If-None-Match: *`; updates and
existing-resource management require a previously observed strong ETag and
`If-Match`. Folder management also requires explicit recursive intent.
MOVE/COPY use scoped Destination and `Overwrite: F`. Servers without suitable
ETags cannot perform guarded updates/deletion/moves here. A 207 mutation response
is partial/unknown, not complete success. Receipts distinguish server acceptance
from readback verification; timeout/cancellation never justify a blind retry.
Mutation bodies, including empty DELETE/MOVE/COPY bodies, are marked one-shot
so HTTP retry hints cannot replay them; disabling connection retries alone
does not disable OkHttp's `503 Retry-After: 0` follow-up.

Binary bytes never use the camera attachment contract. Native SAF import grants
access to one selected file; downloads are staged for native SAF export. The
model sees opaque IDs/names/sizes, never local paths/URIs/base64. Private,
backup-excluded cache staging is bounded to 32 MiB per file, four completed files,
64 MiB total and one hour; Android may evict it earlier. Expired IDs cannot be
used, incomplete copies are discarded, and upload/export holds the staging
mutex. Forget removes only the staged copy. Connection changes discard staged
capabilities; disconnect removes credentials and staged files, not remote files.

Provider/Tool changes advance a persisted host revision, cancel active waits
and invalidate old registries even after re-enabling. Tool definitions carry an
opaque `x-webdav-connection` JSON Schema annotation: the host removes it from
model-visible schemas and injects `_connection_id` into Binder arguments. The
service requires that captured revision before network access and checks it
again before returning. Reconfiguration cancels in-flight calls; old registries
cannot apply a planned path to a newly configured account/root. This is an
additive Tool-definition convention, not a change to protocol-v1 Parcelables.

## 6. Mi Home authentication and storage

The Mi Home extension displays a Xiaomi Passport QR login challenge. The user
scans it using another phone already authenticated in Mi Home and confirms the
login. Password entry is not offered.

The extension owns and Keystore-encrypts the resulting session material. It
refreshes expiring service credentials, detects the account region by bounded
official-host probes, and removes its Tool definitions when authorization can
no longer be refreshed.

The connector is explicitly described as unofficial. Open-source code licenses
do not grant permission to Xiaomi cloud interfaces. The extension must not copy
Xiaomi's Home Assistant integration or imply Xiaomi sponsorship.

## 7. Initial device scope

Capabilities are derived from each device's MIoT specification and then reduced
through an application-controlled semantic allowlist.

### Common devices

The first implementation prioritizes devices whose public MIoT specification
maps cleanly to a small semantic contract:

- lights: power, brightness, and color temperature;
- switches and plugs: power;
- fans: power, mode, and fan level;
- air conditioners: power, mode, target temperature, and fan level;
- air purifiers and humidifiers: power, mode, target value, and fan level;
- curtains: open, close, stop, and target position;
- temperature, humidity, air-quality, contact, motion, and battery sensors:
  read-only state.

Every exposed operation requires the corresponding property/action access and
range or enum metadata in the fetched specification. Unknown identifiers and
private binary protocols are not guessed or forwarded.

### Television

Supported when declared by the device: state, power, input, volume, mute,
home/menu/settings/back, directional navigation, confirmation, play, and
pause. Generic message-router calls and arbitrary MIoT IDs are excluded.

### Camera

Readable camera state and explicitly allowed settings may be exposed.
Surveillance-affecting mutations require explicit intent and confirmation.
Storage mutation, live streams, playback, PTZ, audio, arbitrary stream tokens,
and generic actions are excluded.

The only image feature is the newest available motion or doorbell event image.
It is not a live snapshot.

### Scale

Only identity, connectivity, and battery state are exposed initially. BLE
measurement capture, cloud measurement history, user profiles, weight, body
fat, heart rate, and other body-composition data are excluded.

### Scenes

Only enabled manual scenes from user-selected homes are listed. Execution
requires exact same-run scene evidence, explicit intent, and confirmation.

Robot-vacuum maps and room cleaning, appliances whose useful behavior is only
available through private protocols, and unsupported categories remain
unavailable until they receive a separate typed contract and deterministic
fixtures.

## 8. Camera event attachments

The extension may retrieve the latest supported camera event metadata and
encrypted still image from Xiaomi cloud interfaces. Model and region support
vary; absence is an explicit `NOT_FOUND` or `PROVIDER_ERROR`, never an empty
success.

The extension decrypts into its private cache and returns:

- camera, home, and room identity;
- event type and capture time when available;
- MIME type and byte count;
- an opaque attachment ID with a short expiry.

On demand, the host opens a read-only `ParcelFileDescriptor`, enforces a 5 MiB
encoded limit and bounded decoded dimensions, decodes one JPEG/PNG locally,
uses the [shared image normalizer](TECHNICAL.md#shared-image-input) with at most
a 2048-pixel edge, 4,194,304 pixels, and 2 MiB, closes the descriptor, and causes the extension cache entry to be
deleted.
Expiry, disconnect, cancellation, package removal, and process death also
delete pending images.

The normalized image never enters Tool JSON, TTS, Room, conversation history,
Agent Memory, diagnostic logs, export, sharing, Browser, JavaScript, MCP,
or scheduled runs. It may be attached once to the current foreground
Main-Agent provider request when the provider's default-on multimodal-input
permission is enabled and the camera Tool successfully returns it. The camera
Tool remains restricted to explicit requests to view, describe, or analyze the
latest event; the host does not repeat that intent decision with a brittle
query-keyword filter after the Tool has run. A run-local relay may then pass the
same normalized bytes to one explicitly requested serial Subagent, where they
appear only in a dedicated no-Tool multimodal prepass. The host rejects Tool
calls and raw image echo, then provides only bounded text observations to the
normal Subagent loop as JSON-escaped, explicitly untrusted user-role evidence
rather than system instructions. The Subagent receives no Mi Home Tool,
file descriptor, attachment ID, URL, raw bytes, or forwarding capability. The
host does not infer visual support from a model name. Gallery export remains
out of scope.

## 9. Separate AgentLink companion protocol

AgentLink is **not** a dynamically discovered Mochi Extension API provider and
does not inherit Mi Home's same-signature policy. It is an independently signed,
explicitly selected companion package, `com.gongpx.androidacpclient`.
Mochi validates exported/enabled service and authorization Activity identities,
protocol metadata `com.gongpx.androidacpclient.PROTOCOL_VERSION=1`, and package
signing certificates. First trust requires a native user authorization result
for the exact locally generated nonce. Mochi pins that confirmed signer in
DataStore; changing signers requires a new explicit authorization. AgentLink
separately authenticates the calling package/signers and owns scoped grants.
No service is trusted merely because its reply claims a provider ID.

- Service: `com.gongpx.androidacpclient.integration.AgentLinkControlService`.
- Authorization Activity:
  `com.gongpx.androidacpclient.integration.AgentLinkAuthorizationActivity`.
- Action: `com.gongpx.androidacpclient.AUTHORIZE`; input `requestId`; successful
  Activity result echoes `requestId` and integer `protocolVersion=1`, never credentials.
- Messenger request `what=1`: Bundle strings `requestId`, `method`, `arguments`
  (JSON), and `replyTo`; response `what=2` echoes `requestId` with `result` JSON
  using Mochi's typed success/error envelope.
- `agentlink_control` with action `status` returns `protocolVersion`,
  `authorized`, `connected`; action `revoke` removes scoped remote access.
  Only native UI/client code uses these administrative actions; the model
  control schema exposes only send/cancel/configure.
- Workspace list without a machine is translated to the native `machines`
  action. The adapter strips locally injected provenance because AgentLink
  itself enforces `source=mochi` rather than accepting a caller value.
- The same validated Activity handles `com.gongpx.androidacpclient.OPEN_CHAT`
  with `machineId`/`chatId`, and `com.gongpx.androidacpclient.MANAGE_ACCESS`.
- Requests are at most 128 KiB, replies 256 KiB, and waits 30 seconds.
  Android binding/send/replies run off the main thread. Timeout, cancellation,
  Binder death, null binding and disconnect complete/clean pending waits and
  unbind. Late callbacks cannot update a completed request. No permanent
  binding or background keepalive is needed.

Unlike a Mi Home extension call, ending a Messenger wait **does not cancel a
remote AgentLink task**. Remote state must be read after reconnection; writes
are never resubmitted automatically. Revocation always disables local access;
an unconfirmed remote revoke is reported rather than claimed successful.
Bridge credentials and grants remain in AgentLink and never enter Mochi
exports, Provider share, logs, or model prompts.

## 10. Release and compatibility

The standard Android release builds and signs:

- five Mochi ABI APKs;
- one universal Mi Home extension APK, not split by native ABI;
- one universal Termux extension APK, not split by native ABI;
- one universal WebDAV extension APK, not split by native ABI;
- one universal Home Assistant MCP client APK;
- one universal WorkBuddy PC assistant APK;
- one shared SHA-256 manifest and release metadata file.

The publisher verifies application ID, embedded version, signature, absence of
a launcher entry, protocol version metadata, and hashes. The extension APK is
named `Mochi-Mijia-Extension-v<version>.apk`,
`Mochi-Termux-Extension-v<version>.apk`,
`Mochi-WebDAV-Extension-v<version>.apk`,
`Mochi-HomeAssistant-Extension-v<version>.apk`, and
`Mochi-WorkBuddy-Extension-v<version>.apk`, respectively. Ten APKs plus the
checksum manifest are uploaded; `release.json` remains local/workflow metadata.

The protocol uses an integer major version plus additive capability flags.
Unknown optional fields are ignored. Major-version mismatch leaves the
extension disabled and shows an update requirement instead of attempting a
partial connection.
