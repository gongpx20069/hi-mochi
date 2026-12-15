# Mochi product ideas

These are deferred ideas, not shipped features or a commitment to implement
them next. Current requirements belong in [PRD](PRD.md); implemented capabilities
and verification boundaries belong in [Implementation status](IMPLEMENTATION_STATUS.md).

## Voice and background reliability

Make everyday use dependable before adding more integrations.

- Exercise wake, recognition, synthesis and interruption after long idle
  periods, screen locking, network changes and Android process recreation.
- Explain whether a scheduled run is queued, missed, interrupted or finished.
  Define recovery policies explicitly; never blindly replay a task that may
  already have changed a file or a remote system.
- Measure wake-to-listening latency, recognition-to-first-response latency,
  overnight battery use and missed-run rates on representative devices.
- Keep Android permission and battery-setting guidance actionable without
  promising exemption from OEM background restrictions.

## Proposed voice answers for user assistance

Status: design for review only; not implemented. This proposal extends
`request_user_assistance(kind="question", message, options)` without a new Tool,
speech provider, dependency, or background listener. It is not voice identity
verification or a blanket authorization for subsequent side effects.

### Experience

- In an existing foreground Companion voice interaction, speak the question
  and any short choices, then open one bounded answer-listening window after
  playback finishes. Show listening state and the partial transcript. A final,
  nonempty transcript submits the answer to the waiting Tool without another
  tap; the same Agent turn continues.
- In Chat or a text-started task, do not open the microphone automatically.
  Add **Answer by voice** to the existing secure question sheet. Tapping it
  stops question playback and starts one answer attempt; a final transcript
  submits just as in Companion. Preserve Chat mute, immediate option buttons,
  and editable text answers. Ordinary Chat dictation remains draft-only.
- **Stop listening** cancels only the capture and leaves the question pending.
  Dismissing the sheet or **Cancel question** returns the existing cancelled
  outcome. Button, text, and voice answers race through the same single-use
  completion gate.
- No speech, recognition failure, lost audio focus, or failed question playback
  must not imply agreement. Show the reason and retain manual choices/text;
  another listening attempt requires a user action, not an automatic loop.
- Browser login handoff (`kind="browser"`) stays unchanged. Saying "done" must
  not close the browser or establish successful authentication.

### Tool and authorization contract

Keep the current parameters and `completed`/`cancelled`/`timed_out` outcomes.
Return the complete final transcript as the ordinary answer; do not turn
keywords such as "yes" into a native approval boolean or discard negation.
Partial transcripts never complete the Tool. Ambiguous answers require further
clarification by the Agent; silence and unavailable recognition are not consent.
The application's interaction state, not a model-controlled parameter, decides
whether automatic listening is allowed.

Questions about external actions must identify the destination, intended
content and any duplicate-send risk. An answer applies only to that question,
not to changed recipients, content or unrelated actions. No new classifier or
LLM request is needed to route the answer; semantic interpretation stays in
the existing Agent continuation.

Update the DingTalk Chat Skill to name `request_user_assistance` explicitly
when confirmation is needed and declare it in `mochi-optional-tools`, so it
appears in the Skill's resolved allowed-tools header when available. Do not
enable it implicitly. If unavailable, report the limitation and do not proceed
with an unconfirmed send. Keep confirmed-non-send retries separate from unknown
outcomes requiring renewed user confirmation.

### Ownership and lifecycle

Reuse `VoiceRuntime.startListening` and the selected Android/iFlytek/Azure
speech profile. `UserAssistanceCoordinator` remains the owner of the pending
request and its single-use result. The Home ViewModel owns a small ephemeral
answer state: request ID, attempt generation, phase and safe error/transcript.
Phases are ready, speaking, listening and transcribing; completion remains in
the coordinator rather than a second state machine.

Do not call `startVoiceInput`, `startDictation`, or `sendConversation` to answer:
the first two currently cancel Agent work, and the last would start another
turn. While a question is pending, explicit microphone/wake entry must route
to its answer channel before ordinary conversation cancellation. Normal
conversation entry and Chat dictation remain unchanged outside that channel.

Pause wake capture before question playback/listening, use one recognition
session and never overlap question TTS with STT. On every asynchronous callback,
check request ID, attempt generation, active owner and foreground eligibility.
Stop recognition before completing the answer. Restore wake capture only under
its existing Companion, screen, permission and lifecycle gates.

Activity pause, screen lock, leaving the answer UI, or speech-profile changes
stop capture and invalidate late callbacks without inventing an answer.
Where the existing task lifetime permits, keep the question pending for manual
completion; returning to the app must not silently reopen the microphone.
Request cancellation, timeout, owner cancellation and ViewModel disposal release
all answer audio resources. Do not reset the existing ten-minute request
deadline on a new recognition attempt. A late microphone permission grant
requires another user gesture. No process-death resumption is introduced.

Use the existing temporary-audio cleanup path. Store neither raw audio nor a
separate confirmation history; only the usual Tool answer enters Agent context.
No Room migration, permanent speech service or extra model is required.

### Acceptance before implementation delivery

- A voice "confirm sending" and a voice refusal each resume the original
  pending question exactly once, without a new Agent turn or a duplicate write.
- Fake-runtime tests cover silence, errors, partial/final results, stale TTS/STT
  callbacks, concurrent button/voice completion, timeout and owner cancellation.
- UI tests cover microphone controls, clear listening state, permission denial,
  Chat mute, text/option fallback and unchanged browser handoff.
- Lifecycle tests cover backgrounding, lock, profile changes, wake interruption,
  and returning without automatic microphone restart. Skill resolution must
  include the enabled assistance Tool without changing provider readiness.
- Real-handset acceptance covers prompt echo, speech endpoint detection,
  positive/negative answers and wake restoration with Android and configured
  cloud STT. Mocked callbacks alone cannot establish acoustic reliability.
- Use synthetic questions for acceptance; no external message is sent without
  a separate explicit user instruction.

After scope approval, move the agreed contracts into the PRD, interaction,
Tool and voice-runtime documents with the implementation and remove this
proposal rather than keeping an obsolete design archive.

## Ready-to-use scenario templates

Build on existing Scheduled Agents and Skills rather than another executor.

- Morning briefing: weather, today's agenda and important unfinished todos.
- Evening review: completed work, remaining items and tomorrow's plan.
- Weekly research: gather sources, summarize findings and write to an
  explicitly selected Notion or Tencent Docs destination.
- Ask for only the time, topics and destination needed by the template.
- Show dependencies and the resulting editable instruction before enabling it.
- Distinguish informational output from actions that modify external data.
- Installing a template must not enable Providers, Tools or permissions.

## Memory management and local backup

Evidence-backed event organization remains a deferred idea, not part of the
[current memory architecture](architecture/MEMORY_DESIGN.md).
Local backup is also deferred:

- Offer versioned local export/import for persona, conversation and planner
  data with preview and explicit merge/replace behavior.
- Exclude API keys, extension sessions, camera images and command output by
  default. Provider sharing remains a separate, explicit flow.
- Test restoration to a fresh installation and recovery from interrupted
  imports. Define schema migration and secret reconfiguration requirements.

## Channel extensions

The current owner-bound messaging implementation is specified in
[Channels](architecture/CHANNELS.md). Group conversations, an optional always-on
gateway, and durable execution snapshots that survive process death remain
deferred. Do not resume interrupted side effects by replaying a prompt.

## Prioritization

Favor repeatable daily usefulness and reliability over the number of optional
extensions. Validate a small set of complete user journeys before expanding
platform coverage. Track future work in GitHub Issues. Promote an idea into the
PRD and interaction contract only after its scope and measurable acceptance
conditions are agreed; describe it in implementation status only when implemented.
