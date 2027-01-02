# Native Android Agent Technical Design

This document defines the native Android implementation.

## 1. Stack

| Concern | Implementation |
| --- | --- |
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Navigation | Typed intents, `MochiNavigationReducer`, ViewModel-owned StateFlow |
| State | ViewModel + StateFlow |
| Concurrency | Coroutines and structured concurrency |
| Persistence | Room |
| Preferences/secrets | DataStore + Android Keystore |
| HTTP | OkHttp |
| Background work | WorkManager |
| Precise reminders | AlarmManager |
| Wake word/VAD | sherpa-onnx Android AAR |
| STT | Android SpeechRecognizer by default; optional iFlytek/Azure Speech/Volcengine Doubao |
| TTS | Android TextToSpeech by default; opt-in iFlytek/Azure Speech/Volcengine Doubao using existing speech credentials |

The host declares Android 17's `ACCESS_LOCAL_NETWORK` runtime permission for
user-configured local AI endpoints. Settings requests it only after an
explicit action and refreshes the OS grant when resumed. Denial remains visible
with a link to app permissions; public Internet access is unaffected. The
cloud-only Mi Home extension and the Termux IPC bridge do not request this
permission. The grant does not relax the host's manual MCP, Browser or REST
public-address policies; manual MCP still requires a public HTTPS endpoint.
The optional WebDAV extension requests its own local-network permission only
after its separate, default-off LAN setting is selected. It does not inherit
the host's grant. HTTPS certificate and configured-root checks always apply.
The optional Home Assistant MCP-client APK owns the same separate LAN grant.
It additionally allows explicitly opted-in HTTP only on private addresses;
ordinary HTTPS certificate checks remain mandatory. Its loopback OAuth/PKCE
callback and encrypted refresh credentials stay in that extension, not the host.

## Shared image input

Gallery selection, phone CameraX capture and Mi Home event attachments share
`ImageNormalizer`, then the existing typed `ModelImageAttachment` transport.
Source adapters retain their own authorization and retention rules. Channel
image reception uses the same normalizer and model-image slot as local input,
with identical vision gating. Native `deliver_file` sends real images/files
through official Channel media APIs; it does not embed bytes in Tool JSON.

The normalizer accepts bounded JPEG/PNG/WebP input (20 MiB, 100 million source
pixels), samples decoding to a 2048-pixel edge, applies EXIF orientation, and
removes EXIF/location and text metadata. It preserves color profiles. Valid
JPEG/PNG images at or below 1 MiB and the pixel limit keep compressed pixels
without re-encoding. Above 1 MiB it optimizes encoding; this is a trigger, not
a promise to fit below 1 MiB. PNG/alpha images keep lossless encoding rather
than guessing whether content is text; photos use bounded JPEG quality.
The final model payload is at most 2 MiB. Oversized results fail explicitly
rather than repeatedly degrading text. Byte reduction is not a promise of
lower vision-token charges. Decoding and private-file I/O run off Main.

A user attachment enters only the first model completion of its request, not
stored model history or each subsequent Tool round. The existing one-Tool-image
slot remains separate; its next completion consumes that transient image once.
The explicit, single-use Subagent image relay is unchanged. Transport/context
recovery may retry a request; it cannot guarantee a Provider will not bill it.
Image-input-disabled connections reject image sends rather than dropping the
attachment. Model capability errors remain visible task failures.

`CameraRuntime` owns one cancellable capture at a time. Manual input uses a
visible CameraX preview and shutter. Automatic Tool capture uses ImageCapture
without a preview, a capture-scoped LifecycleOwner, and a short, non-sticky
`CameraCaptureService` with the camera foreground-service type, notification
and exact-request Stop. It does not depend on Activity visibility and does not
hold the camera between calls. Android controls background/locked camera and
foreground-service admission; rejection, missing permissions/lens, timeouts
and unavailable cameras are explicit failures, not retries or lens fallback.
First-time permission must be granted through Android in the visible app.
No boot receiver, screen wake, permission bypass or persistent camera service
is added. Scheduled Agents and Subagents do not receive the camera Tool.

## Releases and Provider sharing

Native releases use monotonic `1.0.x` versions and derive Android
`versionCode` as `10000 + x`. Git tags are the shared version authority. The
manual Android workflow and local publisher both inspect remote `v1.0.x` tags,
allocate the next patch, inject that version into Gradle, verify the signed
APK's embedded version, and publish the APK plus its SHA-256 file. A release
publisher atomically reserves the remote tag immediately before creating the
Release; a collision fails rather than updating or reusing a version. Reserved
tags are never automatically deleted, so interrupted publication may skip a
patch number but cannot roll back or overwrite a released version. At startup,
Mochi checks only the latest stable release and opens its GitHub page after
explicit user confirmation; Android remains responsible for APK installation.

Provider sharing generates v5 bundles and imports authenticated v2/v3/v4/v5 links.
Each share selects multiple saved LLM and speech connections plus
optional Amap, Tencent Docs, and manual MCP connections. Only the active ready
LLM and speech profiles default selected; other profiles and Tool credentials
default unselected every time. MCP shares contain endpoint,
credential, and enabled remote Tool names rather than cached schemas. Mochi
encrypts the bundle with a fresh AES-256-GCM key and places ciphertext and key
in a `mochi://provider/import#v5` link, with version-specific authenticated data.
V5 includes each AI connection's API protocol; bundles without a protocol field
default to Chat Completions. Receivers must support v5 to import these links.
The envelope and payload versions must match. No password or backend is required, but
possession of the complete link grants the selected API access and quota.
Import requires confirmation, rediscovers shared MCP schemas, writes secrets
through the receiver's Keystore-backed repositories, appends LLM and cloud speech
profiles with fresh local IDs, and selects their respective shared active indices.
When the sender excludes an active profile, index zero is used for that kind.
Supported v2/v3 single-speech fields append one cloud account; system speech selects
the existing built-in profile without replacing its local voice.
Included Tool settings are replaced and selected Tools enabled.
Input validation and MCP preparation precede writes; separate repositories are
not a cross-store transaction. Links remain bounded to 32,768 characters.
Notion and Feishu OAuth,
Mi Home sessions, Android permissions, persona, memories, and planner data are
excluded.

## 2. Runtime

```text
Wake / explicit voice entry -> AndroidVoiceRuntime -> recognized text
Typed text / recognized text -> MochiHomeViewModel -> ConversationRuntime
Authorized Channel input -------------------------> ConversationRuntime
  -> durable admission + LocalFirstQueue + execution lease
  -> MochiAgentFactory -> AgentOrchestrator
  -> AgentPromptBuilder + selected BYOK LLM + ToolRegistry
  -> validated AgentResponse + atomic history/result publication
  -> local completion/presentation/speech or original-route ChannelOutbox
```

Local navigation uses `NavigationPolicy`, a typed `UiDirectiveSink`, and
`MochiHomeViewModel.navigate`; Channel results do not navigate the local UI.
Progress and validated local navigation may be emitted during the Tool loop;
completion events follow durable history publication.
Chat dictation only edits the draft until Send. Companion voice submission
uses the same application-owned conversation queue as typed input.

The Main Agent registry adds `delegate_agent` for each top-level run. Its
request-scoped `SerialSubagentCoordinator` permits at most two delegations and
holds a mutex while one Researcher or Analyst child runs. The parent coroutine
waits for the child, so cancellation propagates naturally and there is no
parallel, nested, or background Subagent execution.

Each child uses a new `AgentOrchestrator` with only the delegated task, provider
configuration, Tool execution context, enabled Skill metadata, and its fixed
role instructions. Parent history, memories, persona, navigation sinks, and
`delegate_agent` are absent. Researcher receives enabled Browser Tools and
read-only MCP Tools; Analyst additionally receives sandboxed JavaScript. Both
may receive connected, enabled Termux Tools, with enabled Skill discovery
following Tool readiness. Foreground, scheduled, and child calls execute
automatically without per-command confirmation or a separate background flag.
See `EXTENSIONS.md` for revocation and scope. Child
research is bounded to 100 Tool rounds, matching the default for Main and
scheduled runs. A round is one model response requesting Tools, not one
individual Tool call. After 100 Tool rounds a final response remains allowed,
but another Tool round is rejected before dispatch. Reaching the child bound returns a typed Tool
error to the Main Agent instead of failing the entire conversation.
Prompt guidance favors direct simple lookups and delegation for complex work
needing separate context. Research stops when reliable evidence answers the
requested scope, without a source quota; further browsing addresses missing,
unreliable, ambiguous or conflicting evidence. Reuse existing findings and
read pending pages rather than reopening them. Delegated tasks specify scope,
completion conditions, output and existing evidence. These are model instructions,
not a deterministic sufficiency detector or an additional model call.
Delegation counts, HTTP deadlines and cancellation
behavior are unchanged; a larger round budget does not authorize action replay.

Main, scheduled and child runs use
[automatic context management](AGENT_CONTEXT_MANAGEMENT.md): exact-connection
capacity metadata, lazy single-encoding estimation, usage calibration and
transactional trajectory compaction. Fixed instructions/history stay intact.
Known capacity uses a 90% proactive trigger; a summary aims for 30% of the selected
old content, separately from hard complete-request/output budgets. Unknown capacity
does not trigger proactive compression. An invalid proactive summary preserves
the original request instead of stopping inference. Root-owned context state,
independent of telemetry, shares one rejection recovery with all child runs.
Typed context failures in a child return an error with available partial evidence;
they do not automatically restart the child or replay completed Tools.

Main and child orchestrators emit structured `MochiAgent` Logcat diagnostics
for run start, model rounds, Tool start/finish, completion, cancellation, and
failure. Events include a run ID, actor (`main`, `researcher`, or `analyst`),
round and Tool counters, Tool name/status, duration, and exception type.
Diagnostics never include prompts, delegated tasks, Tool arguments/results,
provider responses, credentials, or endpoint URLs.

The shared LLM client also captures bounded local request telemetry, including
non-Agent callers. Orchestrator coroutine metadata supplies root task and actor;
context management supplies existing estimates, budgets, retry and compaction
measurements without repeating tokenization. Storage and aggregation are owned
by [App architecture](APP_ARCHITECTURE.md#5-persistence), not the Agent scheduler
or conversation memory. Provider self-checks are explicit, identify partial
speech verification honestly, and expose only bounded redacted error details.

Every voice interaction has an immutable session ID; starting a new voice
interaction stops stale capture/playback callbacks. Production Agent submissions
are application-owned queued tasks, not cancelled by another Send or a new voice
session. Exact task Stop and Provider revocation still cancel their owning Jobs.
Local/channel scheduling, safe pause boundaries and process-death handling follow
[Channels](CHANNELS.md). Late STT/TTS callbacks must not update a newer voice session.

Agent Browser is a Tool provider backed by one Android System WebView per
serialized Agent turn. Foreground and scheduled Main runs may use all five
enabled Browser Tools. Scheduled children retain read-only browsing.
The first page operation acquires the shared Browser and lazily creates the session.
Local Main can register event watches through `follow_up`. `core.followup`
owns the tool lifecycle, bounded condition tree, encrypted watch storage,
deadlines, cancellation and serialized checks. A typed observer owns target
binding, source permissions, identity, evidence and delivery to Main. The
source router binds [web follow-ups](AGENT_BROWSER.md#web-follow-ups)
and named read-only inputs, including public GitHub PR snapshots. A bounded
expression interpreter operates on typed data only. AgentLink uses its native
receipt subscription instead of acquiring a second watch.
Adding a source requires an explicit schema and authorization policy, not
arbitrary tool execution from a watch.
`browser_read`, `browser_navigate`, `browser_click`, `browser_input`, and
`browser_scroll` operate bounded viewport-Markdown snapshots with a separate
interactive element list and temporary references.
Home renders the active session through a trusted runtime Browser Card. Other
surfaces remain unchanged and expose only the global Tool pipeline state.
Subagents reuse this same top-level WebView and do not begin or close another
browser turn. While a child is active, the Browser Card identifies Researcher
or Analyst; the label clears when child execution finishes or is cancelled.
After the LLM produces its final response, the Orchestrator closes the browser
before TTS. Structured cleanup also runs on cancellation, timeout, and failure.
App backgrounding does not itself close or pause the session. Main-only
`request_user_assistance` suspends a Tool call on a cancellable ID-correlated
answer for up to ten minutes. Browser handoff blocks snapshots/actions; a
private notification exposes the pending request when enabled. Ordinary actions
still have no confirmation gate. Process death does not resume pending calls.
`browser_navigate.mode` lets the Agent select mobile/desktop; auto reuses the
last selected mode. No manual mode preference overrides the Agent.
Cookies are flushed, not deleted, on teardown; explicit complete deletion uses
feature-gated AndroidX WebKit APIs serialized against all Browser turns.
Manual browsing takes the same exclusive runtime ownership and blocks Agent
actions. A feature-gated, source-validated native WebMessage listener offers
local account saving after supported top-level HTTPS login submissions/clicks.
The native-only, no-backup Keystore vault is separate from website sessions and
Provider sharing. Explicit filling checks exact origin and same-origin form
action, never auto-submits, and keeps secrets out of model Tool results.
SMS accounts save/fill only a phone number, not a password or verification code;
they do not auto-request codes or make sessions permanent.
Native management groups known websites with detected local data or saved accounts
by registrable domain. This is a UI grouping, not a shared credential origin or
proof of login. Cookie/site-data deletion and credential deletion remain separate.
See `AGENT_BROWSER.md`.

Wake and media triggers preserve the selected `MochiSurface`. A typed pipeline
observer reports skill preparation, provider thinking, tool execution, final
summarization, and speaking to a global Compose indicator; listening remains
derived from `VoiceRuntimeState`. Pipeline state is reset on cancellation,
failure, or completion.

Wake capture pauses only while conversation STT owns the microphone. It resumes
as soon as a final transcript is accepted and remains active through Agent work,
tool execution, summarization, and TTS. Saying "Hi Mochi" during those phases
cancels the current interaction, stops speech playback, rejects stale callbacks,
and starts a fresh listening session. Android recognition endpointing owns the
default listening window; optional iFlytek, Azure Speech or Doubao uses one temporary
local PCM capture. iFlytek streams PCM during capture, uses provider endpoint
prediction first, and retains Silero VAD as a local fallback. Azure and Doubao upload
after local endpoint detection. Silero VAD remains the local wake-stage
voice-activity filter and must not capture the microphone concurrently with
conversation STT.

Weather tool output is retained for the active interaction. If the model fails
after weather retrieval, the ViewModel creates a deterministic localized
weather summary from that structured result, sends it to TTS, and preserves the
same follow-up Listening behavior as a normal successful voice turn.

The current native slice provides push-to-talk from the Conversation surface.
`AndroidVoiceRuntime` owns the selected STT and speech synthesis paths,
publishes a bounded typed state, releases services with the Activity, and
forwards the best available transcript to the ViewModel. Android
`SpeechRecognizer` remains the zero-configuration default. Settings may
optionally configure encrypted iFlytek AppID/APIKey/APISecret, an Azure
Speech endpoint/key or a Doubao API key. Cloud STT records one bounded utterance, retries the same
temporary audio for transient failures, and deletes it after completion. If
Android emits useful partial text but later returns `NO_MATCH` or
`SPEECH_TIMEOUT`, Mochi preserves that partial text instead of discarding the
entire utterance. Android failures recommend—but never require—optional cloud
speech setup.

The native wake layer uses the pinned sherpa-onnx 1.13.2 AAR, downloaded from
the upstream release and verified by SHA-256 during the build, plus the int8
Zipformer KWS models, Silero VAD, a 16 kHz PCM16 `AudioRecord` worker, and a
microphone foreground service. Wake capture pauses and confirms completion
before SpeechRecognizer or cloud audio capture starts. Audio focus is
transient-exclusive for STT and transient-ducking for TTS. Wake AudioRecord
enables platform acoustic echo cancellation when available so local keyword
detection can remain active while Mochi speaks.

Wake capture defaults to enabled and runs only in visible, unlocked, resumed
Companion after the required runtime permissions are granted. The
preference is persisted so an explicit disable remains disabled. Deferring
startup until resume also avoids consuming the initial attempt while Android is
still presenting a secure lock screen.

An active Android `MediaSession`, notification Talk action, headset media keys,
and a lock-screen-visible wake notification all enter the same typed voice
path. Background voice entry uses a user-mediated notification/PendingIntent;
background keyword detection does not run. The
implementation deliberately does not use the legacy silent-loop playback hack
to steal media-button ownership.

Mochi does not retain microphone audio. Android's selected recognition service
may process audio remotely depending on the device. Optional iFlytek/Azure/Doubao STT
uses app-private temporary audio that is deleted after transcription; fully
local conversation STT is not bundled.

Only local Companion requests receive the internal `present_card` Tool and
collect successful same-run evidence for cards. Calls validate bounded content
and display immediately through the current Home presenter; Mochi chooses the
timing. There is no final-response card field or deferred final commit.
Chat, channels, scheduled runs and Subagents have no card presenter or Tool.
The frame and ordinary cards remain native. Optional bounded HTML/CSS/SVG
fragments use an on-demand, scriptless, offline WebView; arbitrary web pages,
remote resources and native bridges remain unavailable.
See `CARD_PRESENTATION.md` for evidence, bounds, closing and lifecycle behavior.

## 2.1 Optional extension runtime

Mochi supports separately installed Android extension APKs through the
versioned Binder contract in `:extension-api`. The initial host accepts only
explicit official package IDs signed by the same release certificate as the
base application. It does not scan for arbitrary plugins, load foreign DEX,
execute extension-provided UI inside Mochi, or grant network/filesystem access
through a generic bridge.

The host discovers the optional Mi Home package through PackageManager, binds
its explicit service, negotiates the protocol version, loads bounded Tool
definitions, and adapts selected definitions into `ToolRegistry`. Provider and
individual Tool switches remain authoritative. The extension Activity handles
QR login; the service handles Tool calls. Neither interface returns Xiaomi
session credentials.

Binder calls use request IDs and callbacks rather than blocking the main
thread. Cancellation propagates from the active Agent coroutine to the
extension service. Binder death, package replacement, timeout, disabled state,
or stale session causes a typed Tool error and removes unavailable definitions
from the next registry assembly.

The Mi Home extension reuses Android Keystore, OkHttp, coroutines, and
kotlinx.serialization. It implements only the independently documented Xiaomi
Passport and MIoT request behavior needed for interoperability. It does not
copy Xiaomi's Home Assistant integration, whose license limits that work and
its related cloud interfaces to non-commercial Home Assistant use.

Camera event images are bounded ephemeral attachments. The extension retrieves
the latest available event metadata and encrypted image, decrypts it into its
private cache, and returns metadata plus a read-only file descriptor. Mochi
validates and normalizes the image locally for one trusted card. When the
provider's default-on multimodal-input permission is enabled, the user explicitly
requests the latest event to be viewed, described, or analyzed, and the model
supports images, the Orchestrator adds one temporary OpenAI-compatible
`image_url` data part to the same foreground Main-Agent run. Image bytes never
enter Tool JSON, diagnostic logs, Room history, memory recall, provider
sharing, export, scheduled execution, or TTS. After the Main Agent receives the
image, an in-memory single-use relay may attach it to the first
`delegate_agent` call that explicitly requests `include_image=true`. That
delegation performs a dedicated no-Tool multimodal prepass. The host rejects
Tool calls, empty output, data URLs, and raw encoded-image echo, bounds the
plain-text observations, and then supplies only JSON-escaped, explicitly
untrusted user-role evidence to the normal Subagent Tool loop. Image-derived
text is never promoted to persona or system instructions. The Subagent cannot
forward the image, reopen the extension attachment, or access Mi Home Tools. A
second delegation cannot reuse the image.

## 2.2 AgentLink shared-chat runtime

Mochi can control the same authoritative Bridge chat used by AgentLink CLI and
Android, rather than creating a hidden parallel session. Three grouped Tools
use a typed client and a platform-only Messenger adapter. See
`AGENT_TOOLS.md` for actions and `EXTENSIONS.md` for the separate trust contract.
The built-in `agentlink` Skill remains disabled by default. Readiness and
`load_skill` accept either the complete three-Tool AgentLink group or
`workbuddy_chat`. Only complete groups are attached. When available, optional
`follow_up` is listed for either provider's subscription checks. Disabling it
does not disable native receipt collection or prevent Skill loading.

Only fresh reads in the current foreground registry establish a human-revision
guard. Every control call receives a locally generated operation ID. A conflict
or uncertain write blocks further control for that chat for the rest of the
run, including after another read. Successful writes consume the guard. A new
user-directed run must read again; there is no automatic write retry.
IPC wait cancellation releases the binding but does not cancel remote work.
Non-secret links/cursors persist, not message transcripts, authorization
credentials, or cached-live task state. Remote output remains bounded Tool
evidence; it is never added wholesale to the system prompt.

## 3. Agent response

[Prompt architecture](PROMPT_ARCHITECTURE.md#4-response-policy-and-presentation-capability)
owns direct-answer policy, mode selection and repair behavior.
Model-requested navigation uses `navigate_mochi_ui` with enum, date, ID and
transition validation. Internal `AgentReply.uiDirective` records an applied
navigation receipt for downstream behavior. Visual result execution belongs to
[Card presentation](CARD_PRESENTATION.md).

## 3.1 Native agent loop

The Agent loop consists of:

- serializable OpenAI-compatible chat messages, tool calls, and responses;
- one OkHttp transport with Chat Completions and stateless Responses adapters,
  cancellation and bounded responses;
- `AgentOrchestrator` with up to 100 Tool rounds per Main, scheduled or child run;
- one bounded, Tool-disabled repair round for empty or oversized final content;
- ToolRegistry execution and `role="tool"` continuation messages;
- direct final content and Tool-owned validated navigation;
- bounded query, history, tool-result, and final-reply sizes.

Base Tool selection, run-local progressive disclosure and the ordinary-function
`tool_search` continuation on both APIs are owned by [Tool design](TOOL_DESIGN.md).
Provider protocol selection and transport remain separate from Tool discovery.

Provider metadata and encrypted API-key material are stored in Preferences
DataStore. Android Keystore owns the AES-GCM key; Compose receives only
`hasApiKey`, and the plaintext key is decrypted only when constructing the
runtime `OpenAiProviderConfig`.

The versioned `provider.profiles.v1` catalog contains named stable-ID profiles,
brand preset metadata, protocol/configuration, encrypted key, and nullable active
ID. Legacy preference fields migrate atomically, retaining their ciphertext and
IV before old fields are removed; malformed storage is surfaced, never reset.
`ProviderRunCoordinator` serializes profile mutations against Agent registration.
Foreground and scheduled owners register before loading the active config.
An effective active-config change cancels and joins owners (and structured
children) before persistence; new owners wait for the switch. Invalid changes,
renames and inactive edits do not cancel runs. Deleting active leaves no selection.
Future alarms and already-submitted remote AgentLink/Termux jobs are not cancelled.
HTTP cancellation remains attached through bounded response-body consumption.
Compatible assistant `reasoning_content` is retained only for same-run Tool
continuations, not persisted as conversation text or shown as a reply.

`OpenAiProviderConfig` distinguishes three authentication and URL modes:

- OpenAI uses `Authorization: Bearer <key>` and appends
  `/chat/completions` to the configured API base.
- Azure OpenAI uses `api-key: <key>` and constructs
  `/openai/deployments/{deployment}/chat/completions?api-version={version}`;
  its request body omits `model`.
- Custom providers use the OpenAI-compatible bearer flow.

Groq and ModelScope are branded presets over the existing Custom bearer flow,
not new transports. Their editable bases are `https://api.groq.com/openai/v1`
and `https://api-inference.modelscope.cn/v1`. Both default to Chat Completions;
users supply an available tool-capable model and their own API key/Access Token.
They use the same encrypted profile storage and sharing as other presets; older
receivers must update to recognize the new preset names. Agent tool results use
`tool_call_id` without the optional message `name`, which Groq does not support.
The originating assistant tool call retains the function name. Free allowances
are not hardcoded: quota exhaustion remains a visible Provider failure, with no
automatic retry, provider switch, credit claim, or billing upgrade.

### ModelScope direct API setup

The Settings guide covers direct API use in three steps only:

1. Register or sign in at [ModelScope](https://www.modelscope.cn/), then bind
   Alibaba Cloud from the avatar menu using the
   [official binding guide](https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization).
2. Get an [Access Token](https://modelscope.cn/my/myaccesstoken) from that
   ModelScope account and paste it.
3. Choose a recommended model, or use Custom model to enter a full model ID
   supporting API and tool calling from the [model library](https://www.modelscope.cn/models).

The preset supplies `https://api-inference.modelscope.cn/v1` with Chat
Completions. Endpoint editing remains available under Advanced.
The curated dropdown stores full IDs, not display labels:

| Model ID | Selection rationale for Mochi |
| --- | --- |
| `Qwen/Qwen3.8-Flash-Next` | First recommendation for general chat and tool-based tasks; its model card reports real-world and multimodal tool-use evaluation. |
| `deepseek-ai/DeepSeek-V4.1-Flash` | Alternative for reasoning, research and input-heavy agent tasks. |
| `ZhipuAI/GLM-5.2` | Alternative for longer multi-step tool workflows, supported by its MCP-Atlas and Tool-Decathlon results. |

All three IDs were present in the public
[ModelScope API model list](https://api-inference.modelscope.cn/v1/models)
on 2026-11-25. Capability evidence comes from their official model cards:
[Qwen](https://www.modelscope.cn/models/Qwen/Qwen3.8-Flash-Next),
[DeepSeek](https://www.modelscope.cn/models/deepseek-ai/DeepSeek-V4.1-Flash), and
[GLM](https://www.modelscope.cn/models/ZhipuAI/GLM-5.2).
This is a documentation-based shortlist, not an authenticated Mochi latency or
tool-loop benchmark. The editor does not fetch this catalog or probe models.
Selections require explicit user action; existing IDs, including unlisted ones,
are never rewritten. Custom model input remains available if the catalog changes.
Choosing a model changes only the draft model ID, not protocol, image input,
endpoint, timeouts or credentials. Opening external links does not save settings,
replace credentials or change the selected model.

### Other provider compatibility

Agnes-AI remains supported: its official
[overview](https://wiki.agnes-ai.com/en/docs/overview) and
[Agnes 3.0 Flash guide](https://wiki.agnes-ai.com/en/docs/agnes-30-flash)
still specify `https://apihub.agnes-ai.com/v1`, Bearer authentication and tool
calling. The preset links the overview instead of the Quickstart's older model
example; stored models and credentials remain unchanged. This is a documentation
compatibility check, not an authenticated production-inference certification.

Authentication/provider type and `ApiProtocol` are separate. The saved protocol
defaults to `CHAT_COMPLETIONS` when absent from profiles or imports.
The new-connection editor recommends `RESPONSES` for OpenAI/Azure and Chat
Completions for other presets. Switching protocol alone preserves the encrypted
key and follows normal active-run cancellation; no model-name heuristics,
automatic fallback or disabled reasoning is used. The only application-level
inference recovery is the bounded, typed context-overflow path described in
[context management](AGENT_CONTEXT_MANAGEMENT.md#8-provider-rejection-protocol-continuity-and-children).

Developer-message compatibility is configured in
[`providers/message-roles.json`](../../android/app/src/main/resources/providers/message-roles.json),
loaded and validated once per process. Rules use the shared official-endpoint
provider IDs, API protocol, and optional exact model/deployment and API-version
selectors; the first matching rule wins. Unknown interfaces always use `system`.
Editing a connection's brand label cannot grant an endpoint a capability.
The initial allowlist covers official OpenAI/Azure v1 Responses, explicitly listed
OpenAI Chat models, and MiniMax Responses (China/international); unlisted model
snapshots on Chat remain conservative. Azure Responses is confirmed for the current
connection and uses no dated API-version parameter. Azure Chat has no blanket allow
rule: deployment names do not establish model identity or API-version support.
DeepSeek Responses remains `system` because its documented developer-role mapping
can become `user`; Groq, ModelScope, Kimi, GLM, Agnes, MiniMax Chat, Qwen/compatible
endpoints and other unconfirmed combinations also use the default.
Evidence: [OpenAI Chat](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create),
[OpenAI Responses](https://developers.openai.com/api/reference/resources/responses/methods/create),
[Azure](https://learn.microsoft.com/en-us/azure/foundry/openai/how-to/reasoning),
[MiniMax Responses](https://platform.minimax.cn/docs/api-reference/responses-create.md),
and [DeepSeek Responses](https://api-docs.deepseek.com/api/create-response/).
The transport converts every internally assembled `developer` message immediately
before either serializer, preserving contents, ordering, other roles and the original
request. This covers pending receipts, follow-ups and compacted summaries. It does
not promote user/tool evidence, merge messages, mutate history, probe the network,
or retry rejected inference. Existing encrypted connection settings need no migration
or manual reconfiguration.

Responses uses the same resource/key and puts the deployment/model in the body.
Azure uses `/openai/v1/responses` without a dated API-version query; other
providers append `/responses` to their API base. The adapter maps text/images,
function schemas (`strict:false` unless explicitly specified), calls and
`function_call_output` into the existing Agent loop. It requests `store:false`
and encrypted reasoning items. All supported output items, including original
phase and opaque reasoning, are replayed only in that run; the chat serializer,
persisted history, diagnostics and Provider shares exclude them. Continuation
is bounded to 4,000,000 characters and fails explicitly rather than trimming
opaque items. Failed, incomplete, refused, empty or unsupported output is an
error; intermediate commentary alone is not a final reply.

Provider errors are bounded and redact the configured key. Endpoints must be
absolute HTTP(S) URLs without embedded credentials.
The transport classifies the exact known Alibaba Cloud binding rejection on
HTTP 401/403 from `api-inference.modelscope.cn` as a typed
`MODELSCOPE_ACCOUNT_BINDING_REQUIRED` reason. Chat and configuration checks map
that reason to localized guidance, not raw response text. Other hosts, statuses
and messages retain the existing generic error mapping; no automatic retry or
account operation is performed.

### Transport observations

The client uses non-streaming requests and OkHttp's default transparent gzip
negotiation/decompression. Its derived clients share the base connection pool.
There is no custom response-compression switch, forced HTTP/1.1/IPv4 route,
streaming fallback or generic application retry. Typed context overflow can
retry inference once per root task after validated compaction, never Tool execution.
Output token fields come from the shared typed endpoint/protocol capability
resolver, not independently from a connection's preset label. These defaults do not guarantee that
a provider compresses a particular response.

The opt-in, test-only transport diagnostic measures encoding before OkHttp's
transparent decompression, separately counts encoded/decoded body bytes and
records a bounded phase timeline without payloads or credentials.
[Development](../DEVELOPMENT.md) owns its invocation and safety boundaries.

### Request deadlines

User-started conversation Jobs acquire an acknowledged foreground execution
lease before preparing or calling the model. `MochiForegroundService` shares
the native wake host, declares `dataSync` only for execution and `microphone`
for the wake path, and never starts a second Agent queue. Main and child
work use the same parent lease. Backgrounding does not cancel it; process
termination is not resumable and completed Tools are never automatically replayed.

Active execution holds a partial CPU wake lock, not a screen wake lock.
Pipeline progress renews its two-minute no-progress window; an expired window
stops that exact Job with an explicit interruption. Pending native user
assistance releases the CPU lock and suspends this watchdog. Completion,
failure, cancellation, service destruction and platform foreground-service
timeout release protection. This does not bypass Android/OEM power restrictions.
An OEM may still freeze a foreground UID and disable its wake lock; coroutine
watchdogs cannot run while that process is frozen. Foreground protection is not
a guarantee of uninterrupted screen-off execution.
The existing per-request and per-Tool limits still apply. Notification permission
denial does not grant hidden microphone access or prevent Android's permitted
data-sync foreground execution; its missing drawer notification is logged.

Text, voice, scheduled Agents, their children and guided first-connection verification
use the configured Provider timeout (60 seconds by default) for each model HTTP
request, including Tool continuations, final-response repair and delegated
model/image requests. There is no separate foreground cap. This is a per-request
deadline, not a whole-task or Tool-execution deadline; execution watchdogs and
Tool deadlines still apply. Timing out fails the request without an application
retry or replay of previous Tool actions. Both socket and OkHttp whole-call
timeouts are recorded as `timeout`, not generic `network_failed`. The stored
Provider setting and Provider-share data are unchanged. The separate batch
configuration-check page retains its PRD-defined 15-second probe deadline.
The native Conversation surface sends text through `AgentOrchestrator`, applies
validated Tool navigation, supports cancellation, and rejects stale results from
superseded interactions.

Prompt source links, resource packaging, persona ownership, assembly order
and pending-update message roles are defined in
[Prompt architecture](PROMPT_ARCHITECTURE.md).

AppCompat application locales provide Follow system, Chinese, and English
selection. Empty application locales follow Android resources: Chinese system
locales resolve to Chinese while all other locales fall back to English.
The resolved UI locale also drives STT, TTS, notifications, and date
presentation. Model instruction language and persona persistence follow
[Prompt architecture](PROMPT_ARCHITECTURE.md#2-packaging-and-loading),
independently of UI locale and Provider configuration.

Conversation persistence, recent-context settings, retrieval and prompt evidence
are defined in [Memory design](MEMORY_DESIGN.md), together with explicit
journal-guided recall, its permission boundaries and diagnostic instructions.

Daily journal uses that document's [independent summary pipeline](MEMORY_DESIGN.md#17-daily-journal),
not `AgentOrchestrator`, `AgentPromptBuilder`, memory recall or a Tool/Skill.
Its Worker shares only the configured Provider transport and cancellation
coordinator; midnight processing never opens UI, emits speech or runs actions.

Skills follow the Agent Skills format: a root `SKILL.md` with required `name`
and `description` frontmatter plus optional `license`, `compatibility`,
`metadata`, and experimental `allowed-tools`. The initial prompt contains only
enabled Skill metadata. `load_skill` activates full instructions on demand;
bounded resources are accessed relative to the Skill root. Disabled Skills are
absent from discovery and cannot be activated. A Skill never enables a Tool:
provider and individual Tool switches still determine ToolRegistry membership,
and activation reports missing required Tools. The UI also derives a readiness
set from actual ToolRegistry prerequisites and groups them by their owning
provider or Tool group. Notion Knowledge, Tencent Docs Knowledge, Feishu
Knowledge and DingTalk Workspace require **any one** enabled Tool from their connected, enabled
provider. Smart Home accepts any authorized Mi Home or Home Assistant Tool;
Travel Planning accepts any Amap or Browser Tool and checks the requested
operation's prerequisites in its instructions. All other Skills require every declared mandatory Tool; explicitly
optional capabilities do not block enablement. Provider-backed groups require
the provider to be installed when applicable, connected, and enabled.
Name-based loading rejects multiple enabled Skills with the same standard name;
the user must rename or disable duplicates rather than silently selecting one.

Built-in Skill sources live in the repository-root `agent_resource/skills/`,
one directory per standard Skill name. `SKILL.md` is the single source for
name, description, body and string-valued `metadata.mochi-*` host declarations:
version, stable ID, display name, order, default enablement, legacy IDs,
required/optional Tool names and an optional provider label with one prefix
or a space-separated `mochi-provider-prefixes` list. Prefixes are alternatives,
not cumulative requirements; only live actor-owned matching Tools are associated.
Tool/legacy lists are space-separated strings. These namespaced metadata values are Mochi
semantics, not portable permission grants. The build generates the Skill index.
Saved Room overrides take precedence over defaults. When multiple built-ins
merge, any explicitly enabled old ID preserves enablement if there is no
canonical override; all stored old preferences off keeps the merged Skill off.
Canonical overrides always win. DingTalk absorbs both document/chat IDs and
Smart Home absorbs the Mi Home ID, without duplicate entries or Tool changes.
This uses existing Room preference rows, not a database schema change.

Keep Skill descriptions to a short capability sentence. Main documents should
contain routing and shared constraints; load workflow/platform references only
when needed. Single-document Skills stay concise but retain their complete
workflow, capability limits, authorization and outcome checks. Remove repetition,
not necessary coverage; do not split a simple workflow merely to shorten a file.

DingTalk Workspace and Smart Home use separate workflow/platform references.
Smart Home handles
dynamic Home Assistant aliases from the current actor registry, not hardcoded
remote names. A shared physical device is never controlled through both platforms.

The Android build validates the resources and generates an integrity index,
packaging the source documents as APK assets. Runtime parses immutable resources
once and retains live state in the existing repositories. `load_skill` accepts
optional `resource_path` and `resource_cursor`; without a resource path it
returns the main document and related-tool directory. A resource request returns only that
registered reference or text asset, in lossless pages of at most 12 KiB UTF-8.
Use `next_resource_cursor` with the same Skill/path to continue; the cursor is
bound to the Skill/content revision and cannot be combined with `tool_cursor`.
Paths are Skill-relative, normalize slash styles, and must match the generated
resource allowlist. Absolute paths, traversal, metadata files and cross-Skill
reads are rejected. Reading rechecks enablement and dependencies before
publication and never executes scripts. Installed Skills currently contain
only their stored main document; an unsupported resource returns `NOT_FOUND`.

Model-facing Skill descriptions and loaded instructions are English, independent
of UI locale. Built-ins are authored in English; installed/localized source
content stays unchanged for UI/editing. Main, scheduled and child discovery
prepare descriptions, while `load_skill` prepares the body/source label on
demand through the same isolated, source-keyed translation cache described in
[Tool design](TOOL_DESIGN.md#model-facing-language-and-preparation).
English paragraphs need no model call. Skill identity and `allowed-tools` are
host-generated from the original declarations and current actor scope, never
translated or inferred from translated prose. Preparation cannot enable a Skill
or Tool; activation rechecks Skill changes and dependency revocation afterwards.
Translation failures are explicit, with no untranslated instruction fallback.
Loaded Skill content includes a bounded English name/description directory
for associated, available Tools whose schemas were not supplied in the invoking
request. Base-only Skills add nothing. The 100-character excerpts, 12 KiB
directory pages, live filtering and continuation contract are owned by
[Tool design](TOOL_DESIGN.md#skill-tool-directories); full schemas remain
unchanged and must be loaded before execution.

`builtin:memory-recall` is first in Skills, with discovery name `memory-recall`
and mandatory `recall_memory`. Its enabled state comes only from Daily journal;
independent stored overrides are ignored and direct toggles rejected. It is
discoverable/loadable only with its foreground Tool available. Its short
instructions guide journal-first lookup, original-turn verification, fallback
after misses and source/time distinctions; they do not enforce unnecessary
retrieval when existing context suffices.

The UI reports the aggregate label, such as
`Tencent Docs MCP`, rather than raw Tool IDs. If readiness later fails, the
saved preference remains but the Skill is omitted from discovery and
activation, while retaining the ability to turn off its saved preference.
Cards show the missing dependency; built-in status changes to **Suspended**.
Unknown/loading readiness cannot enable a Skill.
Built-in instructions are app-managed, not a claim that their Tools are read-only.
Installing/loading a Skill never runs downloaded scripts or
package-install instructions. Connected, enabled Termux Tools may run user
scripts or install packages inside Termux; this does not grant other Skills
or runtimes an execution bypass.
The default-off WebDAV Files Skill requires the trusted, configured, enabled
WebDAV extension and both read Tools. Its optional Tool header lists only
available write/manage/transfer Tools. Binary content remains inside
the extension and native file-picker flow; it is not an image attachment or
an automatic upload to the model Provider.

The Browser Skill has the stable discovery name `browser` and storage ID
`builtin:browser`. Saved enablement resolves through the built-in alias
mechanism, with the canonical ID taking precedence and no duplicate Skill.
Its minimum prerequisite is navigate/read/scroll. `load_skill` includes optional
click/input/assistance in its `allowed-tools` header only when available in the
calling registry; loading cannot grant a foreground capability to a background
or child run. Provider-backed Skills declare all and only their matching providers'
Tools present in the calling registry, including writes when available.
Other Skills declare their mandatory Tools plus available, explicitly listed
optional Tools (for example assistance, location or navigation). The header
never synthesizes a missing alias or changes Tool enablement.
`MochiSkill.resolveTools` is the shared, pure relation resolver for readiness,
this header and Skill-scoped discovery. It returns readiness separately from
all associated available names: optional Tools affect the search/header set
but never become mandatory prerequisites. It reads original declarations and
the caller's full available registry, not translated prose or disclosed schemas.
The optional `tool_search.skill_name` contract is owned by
[Tool design](TOOL_DESIGN.md#skill-scoped-search).

The default-on `app-assistant` (App Assistant) Skill provides short, generic
instructions for selected-app operation, safe popup dismissal, verification and
runtime-owned return with the prior Mochi presentation/Focus preserved. The
local turn, not the model, restores the app on failure and cancellation too.
The Skill has no mandatory
Tool dependency so it remains discoverable when explaining setup. Its optional
header includes the six App Control and four Media Control Tools actually present
in the caller's registry. All ten are deferred and available through the
existing directory plus `tool_search`; an undisclosed schema is not an absent
capability. Playback/search/volume guidance belongs in this same Skill, not a
separate Media Skill. Confirmed unavailable capabilities point to Tools > App Control,
app selection and manual accessibility authorization; playback verification
additionally points to Media Control/player access. The Skill never grants
foreground app operations to scheduled or child runs or enables any permission.
Its return rule is a soft Agent instruction: before the final reply, attempt
return after success, failure, a blocker or a Tool error, retaining the state
from immediately before leaving Mochi. Do not pause playback, undo external
changes or override an explicit stay/manual takeover. Confirm the return result
and report failure separately without replaying the task. This is not a runtime
cleanup guarantee on cancellation, process death or Android launch restrictions.

The [Lab](LAB.md) `miniapp` Skill combines scoped workspace drafts with native
navigation. No new Tool or Agent is required.

The `workspace-files` Skill associates the five default-on native file Tools;
`list_files` is its readiness requirement and the other four are optional.
It teaches metadata-first discovery, bounded versioned reads, exact edits and
local frozen delivery. Its directory uses the existing progressive-disclosure
implementation, without automatically enabling or exposing file schemas.

Installed Skill `allowed-tools` declarations accept whitespace-delimited tool
names, quoted scalars, folded/literal multiline scalars, and inline/block lists.
Names must be exact Mochi Tool names; unsupported dependency values, duplicate
declarations and permission expressions are rejected rather than interpreted
as no dependencies. Existing invalid declarations remain visible for repair,
but cannot be enabled, discovered or loaded. Skills without this optional field
have no declared Tool prerequisites; prose is not used to infer or grant Tools.
The foreground readiness check also recognizes native `request_user_assistance`,
which is always registered for the Main Agent and has no selectable Tool switch.

Built-in Skill instructions describe current workflows and capability limits.
Do not include migration history, removed Tool names, or instructions for older
versions. Compatibility migrations belong to repository code/docs, not prompts.

The unauthenticated Explore default parses the public skills.sh Trending (24h)
leaderboard and falls back to install-ranked public search if the page shape
changes. Public search exposes install counts but not favorites; Mochi labels
heat as a local derivation from the displayed 24-hour or all-time install count.

Current location and weather share one permission-gated Android location
provider. A suspendable permission gate allows the active Agent Tool call to
continue after the system location dialog returns. Last-known locations older
than five minutes are rejected. `get_current_location` returns WGS-84 plus a
locally converted GCJ-02 coordinate inside China, along with available
accuracy, capture time, age, and provider metadata. The configured LLM receives
that Tool evidence only when the Tool is called. Current weather uses the same
provider with Open-Meteo, caches results for ten minutes, and reduces latitude
and longitude to two decimal places before sending them to Open-Meteo.

Native web browsing and research use the Agent Browser through the built-in
Browser Skill. Supplied links open directly; search is used to discover or
verify sources. Honor requested sources; otherwise select by intent using the
[Browser Skill](../../agent_resource/skills/browser/SKILL.md#search) guidance.
The Agent operates the search
page and selected sources with the available Browser Tools; there are no dedicated
`search_web` or `fetch_web_page` schemas.
Existing valid website sessions are reused without another login prompt.
Cache is not evidence of freshness. Saved credentials remain native-only;
manual browsing exposes the Sites picker, while Agent handoff currently does
not. The Skill must not invent vault access, automatic filling, or handoff UI.
Connected dedicated integrations remain preferable for their provider-backed
tasks; Browser is not a bypass for missing permissions or disabled Tools.

Browser navigation enforces the public HTTPS policy, rejects local/private
address ranges and credential-bearing URLs, and bounds semantic snapshots and
Tool output. Search and source-page content is explicitly treated as untrusted
data.

## 4. Planner storage

Room is authoritative.

```text
calendar_events
  id, title, description, start_at, end_at, all_day, timezone,
  recurrence_rule, location, reminder_at, created_at, updated_at

todos
  id, content, status, priority, scheduled_date, due_at, reminder_at,
  completed_at, created_at, updated_at
```

Store instants in UTC and preserve timezone IDs for display and recurrence.
Date-only values use ISO `LocalDate`. Room migrations must be tested from every
released schema version.

Planner records support revision-checked changes, completion and recurrence
exceptions. `agent_schedule_runs` and `planner_reminder_receipts` persist
execution results and notification delivery independently of UI state.
Occurrence IDs combine the series ID and original scheduled instant; moving a
single occurrence retains its identity. Query expansion is bounded to 367 days.
The supported RRULE subset is DAILY/WEEKLY/MONTHLY/YEARLY, INTERVAL, plain BYDAY,
one BYMONTHDAY (including negative month-end offsets), and COUNT or UNTIL.
Unsupported clauses are explicit errors, not silently approximated. Invalid
dates and DST gaps are skipped; date-only duration follows local date boundaries.
Future edits split a series transactionally, retaining previous occurrences,
completed exceptions and the remaining count. Occurrence overrides cascade on
series deletion.

UI and Tools share planner/schedule repositories. Native defaults, optimistic
revisions, completion and recurrence calculation do not depend on Skill prose.
Run reservation and advancement of the future plan are transactional. A manual
run consumes no scheduled quota; an overlapping planned slot is recorded as
skipped-busy. Interval cadence remains completion-relative. Durable queued
receipts reconcile with unique WorkManager jobs; a restarted RUNNING receipt
becomes interrupted rather than replaying uncertain side effects. Results retain
the start configuration and survive deletion of the plan.

The date agenda and its category markers use the same bounded date projection
and persisted run window. Daily/weekly rules follow wall time and skip DST gaps;
future projections honor enablement, expiry and remaining quota. Interval dates
are approximate projections because actual cadence is completion-relative.
Past projections use the current rule and are explicitly unverified; they cannot
reconstruct past edits, pauses or consumed quota. Actual runs group by plan/date,
including deleted plans, and retain their own names and outcomes.

User reminder reconciliation reads persisted unfinished occurrences, posts due
notifications and arms the next AlarmManager alarm. A daily WorkManager sweep,
database invalidation, app startup and system time/boot/permission reconciliation
refresh the window. Only explicitly configured reminders participate. Delivery
receipts and stable notification tags suppress repeat announcements; missing
notification permission blocks delivery and unavailable exact-alarm permission
uses an explicitly reported approximate alarm. A bounded one-day catch-up window
avoids flooding the user after long inactivity. No LLM or network is involved.

The day planner is shared by Today and calendar-date navigation. Todo queries
order active rows before completed rows. Creation normalizes a missing
`scheduledDate` to `LocalDate.now(clock)`; the Agent tool also returns
`scheduled_date_defaulted=true` and a user-facing notice when it applies.
Today additionally queries active todos scheduled on or before the current
date. Earlier items retain their original date and are labeled as carried over;
future items and completed historical items are not included.

## 5. Navigation policy

Navigation is a local deterministic policy, not an unrestricted model action.

1. Resolve relative dates using device time, timezone, and locale.
2. Validate the requested surface against the conversation intent.
3. Do not navigate for generic calendar/time knowledge.
4. Prefer Home date-time for the current time or date.
5. Prefer Home weather for current local weather, temperature, or humidity.
6. Prefer Today for today's events and todos.
7. Prefer Calendar Day for non-today dates.
8. Prefer Todo for undated or cross-date task lists.
9. Highlight only IDs returned by successful tools or present in local data.

## 6. Tool safety

- Validate all arguments before side effects.
- Use typed result envelopes.
- Require explicit confirmation for destructive or sensitive operations,
  except the documented default-allow Agent Browser and enabled native file
  Tool contracts (version-checked file changes have no per-file confirmation).
- Keep model API keys out of prompts, logs, exports, and JavaScript.
- Keep extension credentials and camera attachments out of prompts, logs,
  exports, Room, JavaScript, MCP, Browser, and provider-sharing links.
- Bind only same-signer extension packages with the expected explicit package
  and service identity. Never relax the public web URL policy to implement a
  local plugin.
- Bound tool rounds, network response size, script time, and script output.
- Do not expose shell/process execution or arbitrary filesystem access outside
  the optional, user-enabled Termux extension contract in `EXTENSIONS.md`.
  Native file Tools are a separate typed, default-on interface restricted to
  the workspace and OS-accessible user storage, never app credentials/databases.

## 7. Observability

Use structured logs with interaction ID, phase, duration, tool name, and result
code. Never log API keys, full prompts containing private persona data, contact
details, or conversation bodies in release builds.

Required metrics during development:

- wake-to-STT latency;
- STT duration;
- model/tool round count;
- time to first UI transition;
- TTS start latency;
- cancellation and stale-callback counts.

## 8. Verification

The native project must provide deterministic Gradle tasks for formatting,
lint, unit tests, instrumentation tests, and release assembly. Real-device
validation remains mandatory for wake word, audio focus, permissions,
notifications, exact alarms, process death, and OEM behavior.
