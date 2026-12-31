# Native Android Wake Word

## Headset assistant

Tools > Extensions owns the Headset card and setup entry, including installation.
It is separate from wake-word settings. Setup opens Android's voice input
settings to choose the default digital assistant. An available assistant role
is not necessarily requestable by apps,
so setup does not use `RoleManager.createRequestRoleIntent`. Selection stays
inside system settings; returning or cancelling re-reads the active assistant
instead of assuming the selection changed.

Setup uses a short readiness dashboard with persistent status rows, collapsed
help and one next action. Connection, selected assistant and host microphone
are rechecked on resume; audio-device changes also refresh the state.
Xiaomi/Redmi/POCO lockscreen status reads AppOps 10020 for the extension's own UID:
allowed is granted, ignored/errored is denied, and unavailable or unexpected
results remain unknown. Unknown never claims readiness or blocks gesture testing.
The explicit gesture test waits up to 20 seconds for a real signal without
recording. Cancellation, leaving setup or changed prerequisites clear a pending
test. Success and timeout are distinct from a live conversation. Users exit setup
and trigger again to talk; gestures are never inferred from connection or selection.

The selected Headset extension owns the native assistant session,
`HeadsetTurnActivity`, the audio route, single-turn interaction and their resources.
The host has no headset Activity. On Android 12+ while unlocked,
`HeadsetVoiceSession` runs with its own UI disabled, keeping the current app
visible and interactive. The shared host voice bridge publishes transient
listening/speaking state and the admitted task ID to the existing
`ChatTaskOverlayController`. There is no second bubble, window or task queue.
The existing overlay owns selection, status labels, three-second running
hint collapse, drag/snap, return/hide actions and permission/preference gates.
Input presentation is transient, not a persisted or executable task; once
submitted, the normal task receipt and queue determine presentation.
Underlying task navigation does not cancel speech; session hiding/destruction
does. Disposing the voice bridge removes transient input/playback state but
does not cancel submitted work or remove its ordinary task completion badge.
Lockscreen and pre-Android-12 entries retain the private Activity:
The extension's foreground window can appear over keyguard and wake the display
without unlocking the phone. A compact bottom panel sits over the wallpaper,
with a small Mochi face, voice status and an accessible close button; no opaque
full-screen page or conversation text is shown.
The floating window has a light rounded backdrop and explicit high-contrast
dark text. API 31+ background blur is limited to the panel's bounds and follows
the system blur-availability listener; older devices or disabled blur use an
opaque light fallback. It never blurs text or the whole lockscreen.
The activity declares lockscreen visibility and wake behavior in its manifest
so Android knows them before scheduling its first resume. Orientation and screen
size changes update the Compose window without recreating the in-flight turn.
Initial host microphone permission must be granted while unlocked. On Xiaomi,
Redmi and POCO, setup also offers the extension's lockscreen-display permission
editor, falling back to its app details if the OEM editor is unavailable.
This entry never grants permissions or assumes that opening settings granted
them. The microphone entry targets the host, which owns capture.
The window uses
`FLAG_SECURE` and shows only voice status, never transcript or reply text.
It does not install a media session, play silent keep-alive audio or listen for sound.
While selected, the host yields its legacy media shortcuts.
A scoped host `AndroidVoiceRuntime` supplies recognition and synthesis through
the signature-protected, caller-UID-validated `VoiceSessionService`. The
active extension assistant session or lockscreen Activity binds only for the current turn, including
`BIND_INCLUDE_CAPABILITIES` on API 30+ for while-in-use microphone access.
The voice bridge is neither a started nor a foreground service. There is no copied speech engine,
provider credentials, VAD model or Agent in the extension. The AIDL contract
requires a versioned configuration before preparing speech: a concrete reply output
device ID, an optional cue output device ID, bounded allowed input-device types and a music-focus policy selected
by the extension. The host voice runtime applies generic audio constraints,
not an earphone-specific mode, and skips optional briefing work for external
single-turn sessions.
Connection/configuration waits are limited to 10 seconds, preparation and
acknowledgement to 15 seconds, recognition to 90 seconds, browser-entry waiting
to 3 minutes, Agent reply waiting
to 15 minutes including browser takeover, and reply playback to 3 minutes. Local expiry reports failure,
closes the panel and unbinds; lifecycle cancellation remains cancellation.
Already submitted Agent work is not cancelled when its local voice waiter exits.
Voice commands and callbacks are one-way Binder calls so a nonresponsive host
does not synchronously block the extension's UI thread. The AIDL contract
accepts ordered prepare/acknowledge/listen/reply/speak operations, prompt and
continuation within a turn, and bounded
plain text (32,768 characters), never credentials or arbitrary model messages.
Voice policy version 6 exposes assistance-resolved and retryable-recognition
statuses, a fixed retry-cue operation, and a separate `WAIT_FOR_BROWSER` operation.
After the browser cue, the latter waits only until visible takeover or resolution;
`CONTINUE` then retains the same task while awaiting its next question or final reply.
Host and client share the continuable-status predicate in `VoiceSessionContract`;
owner, operation-order and payload validation remain at their existing boundaries.
The host cancels an in-flight prompt
or capture when the same request is answered on the phone; the extension then
continues waiting for that task rather than treating completion as silence.
Client death, unbinding or closing disposes shared audio and the input lease;
already submitted Agent work continues. The extension releases communication
routing before requesting Agent work. The persisted `EXTERNAL_SINGLE_TURN`
conversation policy gives reply ownership to the client and excludes host UI,
App Control and pending-report briefing, including after queue recovery.
Message IDs are opaque; the schema migration alone recognizes old `headset:`
receipts. A live session may include timed-out assistance reports and
acknowledges admitted versions only after playback. No general update briefing,
App Control or follow-up listening. Headset removal, audio-focus interruption during audio, dismissal of the native
assistant window or leaving the Activity ends local audio, not submitted work.

The extension checks the media route on API 33+ and requires an unambiguous
connected headset on older systems. Bluetooth input uses communication device
selection on API 31+ or legacy SCO. An all-zero Bluetooth address from the
audio HAL is treated as unknown, like an empty address, not as a different
headset. Selection still requires one unambiguous compatible communication
endpoint; a known nonmatching device or multiple candidates are rejected.
After host preparation, select the input and wait up to ten seconds for the
Bluetooth communication route before playing the bundled acknowledgement.
Assistance questions likewise acquire input before prompting, retain that route
through one answer and any recognition retry, and release it before continuing
the original Agent task. The extension owns this sequencing.
Continue as soon as the route is ready; initial Bluetooth setup can exceed
four seconds even when subsequent turns connect quickly.
Keep that route through the cue and recognition, releasing it on failure,
cancellation or completion before Agent work. Input-route failures report a
microphone connection failure without playing the cue or starting recognition.
The cue uses the matched communication output with voice-communication audio
attributes; replies retain the original media output. Wired/USB cues continue
using their existing output. Recording and STT initialization still happen
after the cue through the shared host runtime.
Before sending speech samples, the actual host AudioTrack starts muted with a
short silent priming buffer and must report the configured output device.
Unknown or different routes fail closed. Routing callbacks immediately mute a
lost route, and write/drain checks stop playback even without a callback.
Reconnect cannot revive that playback. System TTS synthesizes to a private
temporary WAV and uses the same checked player instead of engine-owned output;
files are removed on completion/cancellation. Native PCM formats preserve the
engine's sample rate and channel count; unsupported formats fail explicitly.
WAV decoding retains the original bounded buffer with a validated sample
offset and length; playback does not copy the complete sample payload again.
This applies to the acknowledgement and to cloud/system replies. It does not
claim zero hardware leakage during an OEM's routing transition.
Cloud capture rejects input outside the extension-supplied device types;
system recognizer routing and music resumption depend on Android and the player.
Test real wired, USB-C and Bluetooth devices with music, silence, calls,
unplugging during speech and disconnecting during Agent work.
The extension's setup/native-assistant lifecycle briefly binds the existing
voice bridge to register its input entry, without constructing a speech runtime.
Before Android 12, assistant turns also register through their existing voice
connection because that entry has no native assistant-service ready callback.
`AndroidWakeRuntime` owns the cached media-key control state and remembers only
the registered component in its existing preferences. Only a registered,
trusted installed entry gets assistant-setting and package-change observation.
Removal clears that registration and restores legacy media keys. Process
restart revalidates a saved registration before media-key dispatch. A host with
no registration performs no assistant/package queries or package observation;
cold media-key handling does not initialize `AndroidWakeRuntime`. Activity, receiver and
media-session paths read the cached state rather than querying default-assistant
settings for each key. There is no always-on extension discovery service.

## 1. Runtime

The wake-word pipeline runs entirely in native Android:

```text
Foreground service
  -> AudioRecord worker
  -> sherpa-onnx KeywordSpotter
  -> AndroidWakeRuntime events -> MochiHomeViewModel
  -> AndroidVoiceRuntime
  -> selected speech-to-text path
       -> Android SpeechRecognizer
       -> temporary PCM capture -> iFlytek / Azure Speech / Volcengine Doubao
```

The pipeline uses the pinned sherpa-onnx AAR,
quantized KWS model files, Silero VAD, `MochiForegroundService`, and typed wake state.
The build downloads the AAR from the upstream release and verifies its pinned
SHA-256 before use. Settings > Speech > Wake word defaults to **Follow system**:
Chinese device locales use `老莫老莫`; English and other locales use `Hi Mochi`.
Users may pin either phrase or return to Follow system, independently of the
Mochi interface language. The existing wake preference stores only an explicit
override; absence means Follow system. Saved overrides take precedence.
`WakeRuntimeState.keyword` is the resolved phrase and `keywordOverride` is the
nullable manual choice. The runtime observes system locale changes; service
notifications refresh even without a visible Activity. Only the resolved phrase
is active. Selection persists while disabled. The keyword update itself does not
enable or resume capture. Manual changes end any active voice interaction through
the existing microphone release and wake-restoration path, without cancelling
text-only/background Agents.
The service notification and settings status show the selected phrase.

## 2. Dependency

Gradle downloads the pinned sherpa-onnx Android AAR into:

```text
android/app/libs/sherpa-onnx-1.13.2.aar
```

The generated file is ignored by Git. Do not introduce a second ONNX runtime.
Dependency upgrades require updating the release asset ID and SHA-256, release
notes, ABI/package inspection, and real-device regression.

The single bundled KWS model is
`sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`, chunk 16 / left context 64:
INT8 encoder/joiner, the upstream FP32 decoder, and phonetic tokens. The four
files total 5,448,042 bytes; Silero VAD is unchanged. No second language model,
English pronunciation dictionary, alternative chunk size or upstream test
recordings ship in the application. Both ordinary wake capture and briefing
interruption accept only the selected phrase from the shared bilingual keyword
graph; upstream custom streams append to, rather than replace, its defaults.
Switching resets capture without reloading the model weights. CPU threads: 1;
active paths: 4; keyword score: 1.5; threshold: 0.25; trailing blanks: 1.
Weights install under `wake-model-v2`. Model-file cleanup is restricted to
known superseded assets and runs only after the active files are copied.

The official release archive SHA-256 is
`68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6`.
Model licensing is Apache-2.0, clarified by the upstream contributor in
[the licence discussion](https://github.com/k2-fsa/sherpa-onnx/issues/3802#issuecomment-6052663364)
and the linked ModelScope repository. Attribution and licence accompany the
assets. Fixed Mandarin tokens are `l ǎo m ò l ǎo m ò`; English uses `HH AY1`
from the upstream lexicon and `M OW1 CH IY0` for the requested pronunciation
of Mochi. All phones must exist in the bundled vocabulary.
The token file is pinned to LF by `.gitattributes`; checkout-time CRLF
conversion would invalidate its verified byte length.

## 3. Responsibilities

| Component | Responsibility |
| --- | --- |
| `MochiForegroundService` | foreground lifecycle and notification |
| `SherpaWakeEngine` | AudioRecord worker, model loading, keyword processing and debounce |
| `AndroidWakeRuntime` | saved wake preference, visibility gate, service commands and typed events |
| `MochiHomeViewModel` | wake acceptance, interaction generations, cancellation and STT transition |
| `AndroidVoiceRuntime` | speech recognition, synthesis, playback and callback lifecycle |
| `AndroidAudioFocusCoordinator` | Android audio-focus requests for recognition and playback |

`MochiForegroundService` also owns the active MediaSession and persistent
notification. Notification actions and headset media keys enter the same voice
path. Wake capture requires visible foreground Companion and an interactive,
unlocked screen. Automatic Agent browser cards, including channel subagent
browsing, remain part of Companion and do not close this gate. Manual browsing,
user browser takeover, Chat, other destinations, covering full-screen surfaces,
Activity pause and screen-off close the runtime capture gate. Service startup,
worker initialization, delayed resumes and wake delivery recheck it. The service
is non-sticky; no background/lock-screen wake detection or silent keep-alive
playback runs. Temporary pauses preserve the saved enable preference.

The same host accepts conversation execution leases independently of microphone
permission. Chat uses a private progress/result notification instead of the wake
presentation; Companion keeps the existing wake title, keyword and controls.
Returning to Chat does not extend microphone capture. An execution Stop action
cancels only its matching conversation Job, whereas the Companion wake Stop
action disables capture without cancelling the Agent. When neither capture nor
execution needs a foreground host, it releases foreground resources; a Chat
result is a dismissible ordinary notification. Execution CPU protection and
interruption rules are owned by [Technical design](TECHNICAL.md#request-deadlines).

Leaving Companion ends automatic listening for the current interaction without
cancelling Agent work or suppressing its final history entry or reply playback
(existing Chat mute rules still apply). Initial wake-pause callbacks, acknowledgement
completion and follow-up wake-pause callbacks recheck the interaction version and
its ended marker before starting audio. Returning to Companion does not revive
those callbacks; only a new voice interaction can start listening again.
Automatic camera capture does not cover Companion or end this interaction.
Its initial Android permission dialog temporarily closes capture but preserves
the voice turn, allowing follow-up listening after the reply when Companion
is visible again. Actual app backgrounding still ends follow-up listening,
including while camera authorization is pending.

The wake service emits a typed wake event only. UI and agent work remain
outside the audio thread.

## 4. Runtime constraints

- 16 kHz mono PCM16 input.
- Background thread; never block the main thread.
- Bounded chunk cadence and two-second duplicate suppression.
- Stop wake capture before STT obtains the microphone.
- Wake acknowledgement and STT do not wait for Agent scheduling. Local voice
  input reserves queue priority until request admission or input termination;
  root/channel children yield only at safe round boundaries. Waking does not
  cancel a remote task. Active browser operations still expose a waiting reason.
- After a confirmed selected-keyword detection, speak a fixed one-syllable
  acknowledgement (the same bundled "嗯？" cue in every language) before STT starts. This
  acknowledgement is transient audio only and never enters conversation
  history or model context. Direct microphone and media-button triggers skip it.
- Android SpeechRecognizer remains the default and requires no cloud setup.
- Settings may optionally select iFlytek, Azure Speech or Volcengine Doubao for STT. A separate,
  default-off synthesis opt-in reuses that Provider's encrypted credentials.
  Android TextToSpeech remains the default reply output path. Wake acknowledgements
  play a bundled PCM cue through the existing cancellable audio-focus/playback
  path, bypassing speech settings, system TTS and cloud requests. Playback failure
  is explicit but still permits listening; it does not recommend installing TTS.
  Combined Agent replies use the configured reply-speech path.
- Named saved speech profiles support multiple accounts per provider with
  independent encrypted credentials, voice and synthesis opt-in. The built-in
  Android profile remains selectable and cannot be deleted. Adding a profile
  does not switch; active cloud profiles require switching away before deletion.
  Legacy active and inactive accounts and local Android voice migrate atomically.
- Switching or changing active speech settings stops recognition, playback,
  preview and the current voice interaction, rejecting its late callbacks.
  Text-only foreground and scheduled/background Agents continue. Editing an
  inactive connection does not stop the live voice conversation.
- Cloud STT captures each utterance once as temporary 16 kHz mono PCM16 and
  uses the local sherpa-onnx Silero VAD to detect its endpoint before upload.
  It retries that same audio up to three times for transient failures.
- iFlytek streams each 40 ms PCM frame while recording and uses its server
  `vad_eos` result as the primary endpoint. Local Silero VAD remains a bounded
  fallback, and the temporary PCM is replayed only after a transient failure.
- An iFlytek listening window with no detected speech closes after three
  seconds; provider `vad_eos` applies only after speech has started.
- Doubao uses a single encrypted [new-console API key](https://console.volcengine.com/speech/new/setting/apikeys)
  in `X-Api-Key` only, never as a user ID. The two services require **different**
  `X-Api-Resource-Id` values and independent activation. Requests target only
  `https://openspeech.bytedance.com` with a fresh `X-Api-Request-Id` UUID and no redirects.
  [Flash recognition](https://docs.volcengine.com/docs/6561/1631584?lang=zh)
  (`volc.bigasr.auc_turbo`) posts the completed utterance as base64 WAV to
  `/api/v3/auc/bigmodel/recognize/flash` with sequence `-1`. Only HTTP success
  and `X-Api-Status-Code: 20000000` permit reading `result.text`. Configuration
  checks only load the key locally and report Not tested; use explicit microphone
  input or voice preview to exercise the service.
- Delete temporary speech audio after success, cancellation, or final failure;
  never add it to memory or backup.
- Pause wake while full-sentence STT owns the microphone, then resume during
  Agent work, tool execution, summarization and TTS only if Companion is visible.
- A wake detection during those phases cancels the active interaction, stops
  TTS, and enters a fresh STT session; completed tool side effects remain.
- Enable platform acoustic echo cancellation on wake AudioRecord when
  available to reduce self-triggering from Mochi's speaker output.
- Release AudioRecord, streams, and native objects on every stop path.
- Native initialization errors are visible; no silent slow fallback.

### Chat dictation

The Home ViewModel gates automatic Chat reply/assistance speech with the
persisted Chat mute preference, including replies whose Agent navigated away
from Chat. Muting stops playback and invalidates its completion callback, not
the Agent turn, microphone or text reply. App Control return reports honor Chat
mute on both surfaces. Other Companion replies and explicit voice previews
remain independent. Unmuting does not replay an already delivered response.

Chat's long-press gesture uses `startListening(manualEndpoint = true)`.
Release calls `finishListening()`, which preserves recognition callbacks and
finalizes captured audio; `stopListening()` remains cancellation. Local silence
does not end manual cloud capture, but no-speech and maximum-duration bounds
remain. Provider-final results can arrive early and are buffered until release.
Cancellation invalidates callbacks and preserves the previous draft.
System recognition finalization has a twenty-second response deadline.
Release during settings initialization must not start a later microphone session.
Empty captures fail explicitly without uploading an empty file.
The wake service acknowledges a microphone handoff even when capture is already
disabled, including after service recreation. This releases waiting dictation
without enabling wake capture or changing its saved preference.

The ViewModel fills/appends the result to its draft only: no Agent request,
message persistence, TTS or follow-up listening. Dictation uses the composer's
recording/transcribing state, not the global pipeline's `LISTENING` stage;
independent task progress remains visible. Navigation, Activity pause,
speech-profile changes and ViewModel disposal cancel dictation. Permissions
granted after a hold require another gesture; there is no deferred auto-start.
Movement beyond touch slop before the hold threshold abandons recording so a
quick-entry history swipe cannot become a long press. During dictation, history
reveal is disabled; central and bottom composers use the same field and callbacks.

### Pending updates during voice interaction

The fixed acknowledgement resource is `res/raw/wake_ack.pcm`: mono 16 kHz
signed little-endian PCM16, 0.374 s / 11,954 bytes. It is decoded offline from
the supplied MP3 at its original speed, with only leading and trailing silence
removed. Trimming retains 20 ms before and 40 ms after samples above -60 dBFS
to preserve the soft onset and tail. No tempo, pitch or volume adjustment is applied.
All UI languages and wake keywords use this same clip; no speech model or engine
is bundled. Completion waits for PCM playback to drain;
cancellation/focus loss releases playback and stale callbacks cannot start input.

Both explicit listening and the listening window after completed reply playback
give the user's command priority. A transcript starts a normal local turn.
Only a normal no-speech timeout (Android speech timeout or cloud capture VAD)
checks for ready updates without a command. Cancellation, stale callbacks,
empty recognition results, recognition errors and dictation do not trigger a report.

At timeout, snapshot authorized pending versions once, excluding versions already
spoken in this interaction even if their acknowledgements are still being saved.
If none are ready, restore wake capture immediately without waiting for background
work. Otherwise one synthetic local request reports only those versions, subject
to access and admission checks. Its playback returns to wake capture without
another listening window. New arrivals remain pending for a later local turn.
There is no preliminary TTS briefing.

At local task execution, an admitted batch of complete pending receipts is snapshotted into a compactable
developer message before the current user message. Its English prefix asks the main Agent to
cover the whole batch within 150 words: important updates first, others with
the current answer. Tool loops and final-reply repair retain that block or its execution
summary. The existing context compactor may summarize it even before the first inference;
user-message protection remains unchanged. Affordable backlogs retain all receipts;
only a projected summary-work budget failure uses the
[shared reporting admission bound](APP_ARCHITECTURE.md#6-error-model);
the reply must explicitly indicate the remaining count, which survives compaction.
No separate summarizer or response batch-ID field is added.
The combined reply uses normal configured speech output; remote receipt content is
therefore shared with the selected model provider and, if enabled, speech provider.
The pending list projects each source's stored results; it is not a separate queue.

Only completed combined-reply playback acknowledges the exact selected snapshot versions.
Muted or unavailable speech, failure, cancellation, interruption, access loss and
stale callbacks leave them pending. New arrivals and newer revisions survive an
older completion. The whole-card acknowledgement action independently confirms the
current list without cancelling the user task or its reply; it also marks that batch
viewed. History is never deleted. Real-device playback, wake interruption and
provider recognition remain hardware acceptance requirements.

### Ending continuous voice input

Mochi Navigation's `end_voice_session` marks the active interaction as not
eligible for automatic follow-up STT. It does not cancel the Agent, tool effects,
history persistence or final reply playback. The ViewModel checks this
interaction-scoped marker at playback completion, including weather fallback
replies, then ends local playback and restores wake capture instead of starting
STT. Any active shared task remains visible; otherwise the header returns to Idle.
Repeated requests are idempotent and later navigation cannot re-enable it.
Interaction-version checks reject stale directives and playback callbacks;
a fresh wake, microphone or media-button trigger starts an independent session.
The marker is not a saved preference and does not change `voiceInteraction`
while the Agent or TTS still belongs to that voice turn.

The model interprets an explicit request to finish talking; UI code does not
scan transcripts or replies for phrases. Quoted, hypothetical and negated
requests do not authorize the action. Ending continuous input preserves the
current screen and Focus state. Wake-word settings are unchanged: enabled
local keyword capture can still use the microphone, so this is not a promise
to disable all microphone capture.

### Optional cloud synthesis

`VoiceRuntime.speak` distinguishes reply output from wake acknowledgement and
reports typed completed/failed results. The ViewModel opens follow-up STT only
after completed reply playback. Platform failures expose safe localized status;
raw provider bodies, signed URLs, credentials, and reply text are not logged.

The ViewModel keeps shared task execution separate from local listening/playback.
`ConversationRuntime.active/progress` updates the execution snapshot even while
Listening or Speaking takes display priority. Ending playback, muting, stopping
input, or finishing dictation clears only the local presentation; the current
task phase returns immediately without another progress event. With no active
execution it returns to Idle; queued task records and sending state remain owned
by the runtime. Playback and interaction versions still reject obsolete callbacks.
Presentation updates are constant-time, synchronized state assignments: no polling,
extra collector, or UI emission for task changes hidden behind local speech.
Remote tasks neither trigger speech nor interrupt a local reply.

`AndroidVoiceRuntime` owns synthesis cancellation and audio focus. iFlytek uses
HMAC-signed `tts-api.xfyun.cn/v2/tts` WebSockets with UTF-8/base64 text and raw
16 kHz mono PCM16 output. The default voice is `x4_xiaoyan`; the account must
enable streaming TTS and that voice. Null successful data frames are skipped.
Read the response error code before decoding its audio payload: error payloads
can have missing or null audio/status fields. Successful terminal frames may
carry null audio after earlier frames supplied the PCM.
Azure uses the same Speech resource key with escaped SSML and
`raw-16khz-16bit-mono-pcm`. Custom subdomains use `/tts/cognitiveservices/v1`;
regional STT/resource endpoints map to the regional TTS hostname and
`/cognitiveservices/v1`. Azure defaults to `zh-CN-XiaoxiaoNeural` for Chinese and
`en-US-JennyNeural` otherwise. Users may override the provider voice ID.
[Doubao synthesis](https://docs.volcengine.com/docs/6561/1598757?lang=zh) uses
`seed-tts-2.0` at `/api/v3/tts/unidirectional/sse`. Choose a compatible
[speaker](https://docs.volcengine.com/docs/zh/doubao-voice/tone-list-3.md)
or use Vivi (`zh_female_vv_uranus_bigtts`). Code `0` frames supply base64
16 kHz PCM or metadata. Require terminal code `20000000` before playback;
reject truncated streams, more than 8 MiB of events or more than 4 MiB of PCM.
The common picker uses built-in iFlytek and Doubao presets, Android's installed offline voice
metadata, or Azure's authenticated `/cognitiveservices/voices/list` (prefixed with
`/tts` on custom subdomains). Azure catalog loads are cancellable, limited to 15
seconds, 2 MiB, and 2000 entries; redirects are disabled and catalog errors remain
visible. The catalog is transient and does not certify pricing or account quotas.

An explicit preview purpose loads the edited saved profile by ID (including
inactive accounts) but overrides only the voice
for that invocation, even if cloud reply synthesis has not yet been enabled. It
shares the production synthesis/playback path, never persists the draft voice,
uses a fixed localized greeting, and never starts follow-up STT. The ViewModel owns
preview cancellation/version checks and wake restoration. Catalog and preview
state are keyed by both provider and profile ID so two Azure accounts cannot
reuse each other's catalogs or success badges. Save new/changed credentials
before loading voices or previewing; preview never switches active profiles.

User-assistance prompts reuse `VoiceRuntime.speak` with the Agent-generated
message once per pending request while the Activity is resumed. Pausing the
Activity or answering stops that prompt; synthesis failure leaves visible text
and an error. It is not a final reply and must not close the pending Browser
turn. Chat dictation fills an editable draft. Companion appends all offered
choices to its question in screen order, including on re-wake, and starts
recognition only after the complete prompt finishes; silence releases capture.
The question text alone is used for Chat, browser handoffs and questions with
no choices. In Companion and external voice,
a fresh wake repeats the current question and then listens for the answer,
without restating task background or resetting the request deadline.
For a browser handoff, a fresh wake before visible takeover repeats only the
request/phone cue, without opening STT. The headset extension replaces its
waiting voice connection, not the underlying task. Both Android entry points
use the extension's `HeadsetTurnConnection` to cancel and join the old connection
before starting its replacement; stale cleanup cannot finish the new turn.
Once takeover is signalled, later gestures keep the original connection through
browser completion and Agent reply playback instead of reconnecting. The host
suppresses the cue after browser takeover. The lockscreen panel may keep waiting
in the background during both browser phases. Companion wake capture is allowed before
takeover and disabled once the browser is entered. These actions do not extend
the initial three-minute deadline or the ten-minute post-takeover window.
Companion and external voice allow one fixed "did not catch that" cue and one
additional capture after silence or a recognition no-match. Permission/configuration
errors and network failures do not trigger this retry. A second silence or
no-match releases capture and leaves the question pending quietly. A fresh external
turn with no question still prioritizes an available pending report on silence.
External voice owns its own prompt
and capture sequence. Nonblank speech returns to the model after the shared
2,000-character answer truncation, without splitting a Unicode surrogate pair;
website credentials are entered only inside the handed-over WebView.
External reply report versions belong to the task runtime, not the submitting
voice connection. The single-owner bridge claims the completed task's snapshot
by task ID with its reply, including after re-wake, and acknowledges only after
successful playback. The one pending delivery snapshot is transient; failed or
unclaimed delivery never removes the underlying pending updates.
Only installed offline
voices are used for Android output; missing selected voices fail visibly. Local
Android voice IDs are stored separately and excluded from cross-device shares.

Before truncation or synthesis chunking, the shared CommonMark/GFM-table parser
produces readable plaintext for Android, iFlytek, Azure and Doubao alike. Headings,
emphasis, lists and quotes retain their words; inline and reference links retain
only labels, bare URLs are omitted, and images retain only alt text. Inline code
retains its content; fenced/indented code becomes a localized “View code on screen”
cue. Table cells are separated rather than reading Markdown delimiters. HTML
blocks are omitted and inline HTML tags are not spoken. Explicit fixed-text voice
previews bypass Markdown conversion. No extra model call or setting is required.
Persisted replies and model context retain the original Markdown.

Reply text is split at sentence boundaries where possible, with at most 300
Unicode code points per request (strictly below iFlytek's 8000-byte limit).
Each request has a 30-second synthesis deadline and a 4 MiB PCM bound. Chunks
are synthesized and played sequentially from memory, never written to files,
history, memory, backup, or Provider shares as audio. Native AudioTrack playback
is cancellable, bounded by its PCM duration plus five seconds, and completes
only after the playback head drains the submitted samples.
The fixed recognition-retry cue is the sole persistent synthesis exception:
validated PCM or system WAV is atomically cached in private `noBackupFilesDir`
storage, at most 4 MiB per cue. The key separates cue revision, locale, provider,
voice and system engine, not account credentials. It is reused across sessions
and process restarts without a time expiry; changing those settings regenerates
the cue. Wording changes bump the cue revision so old audio is not reused.
Invalid cache entries are regenerated, and cache I/O failure does not
prevent playback. A cached system WAV plays directly from its validated in-memory
buffer without a temporary-file round trip. On initial synthesis, a cacheable WAV
is read once for both cache writing and playback; the engine's temporary file is
still removed on completion/cancellation. Clearing app data or uninstalling removes the cache. User
recordings, questions and replies are never placed in this cache.
Playback and speech audio focus use media usage with speech content, following
the normal media-volume control rather than an OEM's separately muted assistant
stream. Do not modify system volumes to make synthesis audible.

The separate Media Control Tools may change local media volume only for the
user's requested operation or authorized schedule; synthesis itself never
changes volume. Media control excludes Mochi's wake/voice MediaSession and
targets the selected external MediaController directly, avoiding global media
keys that would trigger Mochi input. Existing STT/TTS audio-focus policy remains
in force; playback may duck or pause according to the other player's behavior.
An explicit media mute also silences Mochi reply audio on the shared stream.

Interruption, focus loss, or runtime closure cancels the network operation and
releases playback resources. Late completion/error events are checked against
the active utterance on the main thread. Failed chunks are not retried, earlier
audio is not replayed, and cloud failures never silently fall back to Android.

## 5. Observability

Debug logs may include lifecycle, selected STT path, chunk count, latency,
retry attempt, and error codes. They must not include credentials, captured
audio, or recognized conversation text. Temporary recorded utterances remain
in app-private cache only and are not retained as conversation memory.
Synthesis failures log only the provider name, typed failure, numeric provider
code, HTTP status, and typed audio-validation reason/frame status under
`MochiSpeech`; never log exception causes or raw
provider messages. A quota-consuming on-device synthesis diagnostic is opt-in,
uses a fixed test phrase and existing on-device credentials, and does not
read conversation history or change saved settings. Playback requires its own
explicit diagnostic argument.

Track:

- service start/stop;
- model load duration;
- chunks per interval;
- wake detections and debounce drops;
- microphone ownership transitions;
- initialization and native linkage failures.

## 6. Verification

Automated tests cover lifecycle reducers and stale-event rejection. Real-device
tests must cover:

- 10-30 minute foreground idle responsiveness;
- repeated wake/STT/TTS cycles;
- "Hi Mochi" interruption during Agent work and TTS without speaker
  self-trigger loops;
- interruption by calls and other audio apps;
- screen rotation and process recreation;
- microphone denial/revocation;
- Bluetooth media-button trigger;
- supported Android API levels and release ABIs.
