# Native Android Roadmap

This plan is ordered. Do not start later phases by bypassing missing contracts
or verification in earlier phases.

## P0 - Repository harness

- [x] Define native Android product direction.
- [x] Define architecture, tools, planner, and voice-navigation contracts.
- [x] Add root agent engineering instructions.
- [x] Create `android/` Gradle project and wrapper.
- [x] Add format, lint, unit-test, and release tasks.
- [x] Add CI and initial architecture dependency checks.
- [x] Run the explicit instrumentation/Compose smoke suite on API 29 and API 35
  emulators in CI; see [Development](DEVELOPMENT.md#build-and-verify) for scope.

## P1 - Native shell and surfaces

- [x] Compose theme and application shell.
- [x] Typed `MochiSurface` state and reducer baseline.
- [ ] Navigation Compose integration.
- [x] Face, Today, Calendar Month, Calendar Day, and Todo surfaces.
- [x] Conversation and Settings surfaces.
- [x] Connect Today, Calendar Day, and Todo to Room through ViewModel.
- [x] Add local todo creation and completion interactions.
- [ ] Gesture and Android predictive-back behavior.
- [ ] Accessibility and Chinese/Japanese/English localization.

## P1 - Planner

- [x] Room Schema v2 for calendar, todo, and editable market skills.
- [x] Event CRUD, overlap queries, timezone, recurrence-rule persistence, and
  validation.
- [x] Bounded recurrence expansion, per-occurrence completion and revision-checked
  edits, with opt-in Android notifications and persisted delivery receipts.
- [x] Finite Mochi plans, durable execution results and interrupted-run recovery;
  shared UI/Agent operations and two-category Planner presentation.
- [x] Todo scheduled date, due time, completion, priority, and filters.
- [x] Unified day agenda showing events and dated todos.
- [x] Opt-in Daily journal: independent midnight summaries, past-day cards,
  consent, bounded recovery and claim-fenced retry/delete.
- [x] Unified date agenda, three-category color markers and filters, grouped
  task history/projections and explicit journal source metadata in Room schema 9.
- [ ] Local export/import.

## P1 - Agent

- [x] Five deferred native workspace Tools, local picker/drafts/history/save/share,
  schema 14 migration and shared local/Channel file/image ingestion.
- [x] Official WeChat encrypted media, Feishu resources and DingTalk bot media
  adapters with explicit platform limitations, version-frozen attachments and
  separate source/delivery routes. Fixture coverage proves WeChat HTML request
  construction, encryption, upload, acknowledgment, and durable Unknown fences.
- [ ] Real-account acceptance for Chat-to-bound-WeChat HTML and all three
  Channels' media ingress/egress, expired contexts, platform permissions and OEM
  background behavior. Fixture acknowledgment is not real-account delivery.

- [x] Kotlin BYOK OpenAI-compatible HTTP client and protocol models.
- [x] Built-in/skills.sh management.
- [x] Agent Skills metadata discovery and on-demand activation.
- [x] App-private SOUL/USER/AGENTS files.
- [x] [Local conversation context and memory retrieval](architecture/MEMORY_DESIGN.md#1-current-design).
- [x] Journal-managed explicit recall: journal/conversation search, complete-turn reads,
  bounded continuation, first-listed Memory Recall Skill and managed preset Tool.
- [x] Typed ToolRegistry, JSON schemas, and result envelopes.
- [x] [Run-local Tool discovery and progressive disclosure](architecture/TOOL_DESIGN.md)
  on Chat Completions and Responses through ordinary `tool_search`.
- [x] Mochi calendar/todo CRUD tools with destructive confirmation.
- [x] Permission-gated current-location and weather Tools with explicit
  WGS-84/GCJ-02 coordinate contracts.
- [x] `navigate_mochi_ui` and deterministic directive validation.
- [x] Wire validated UI directives into the agent response loop.
- [x] Multi-round Tool loop, cancellation, payload bounds, one bounded final
  JSON repair, and protocol tests.
- [x] [Automatic Agent context management](architecture/AGENT_CONTEXT_MANAGEMENT.md):
  capacity metadata, single-encoding estimation, usage calibration, trajectory
  compaction and bounded inference-only overflow recovery.
- [x] Keystore-backed provider settings and native settings UI.
- [x] Connect text conversation UI to `AgentOrchestrator`.
- [x] Persist conversation history locally and exclude the recent window from
  long-term recall.

## P1 - Voice

- [x] Native wake foreground service.
- [x] Kotlin sherpa wake/VAD wrapper.
- [x] Push-to-talk SpeechRecognizer and TextToSpeech.
- [x] Reject stale STT/Agent callbacks when a new interaction starts.
- [x] Audio-focus coordinator.
- [x] Media-button and lock-screen trigger support.
- [ ] Voice navigation acceptance tests.

## P2 - Release readiness

- [x] Add monotonic manual pipeline and local APK publication paths.
- [ ] Real-device release validation.
- [ ] Performance, battery, and process-death validation.
- [x] Signed release APKs with per-ABI and universal download variants.

## P2 - Task visibility and configuration checks

- [x] Add unified native DingTalk Workspace authorization for document/chat MCP,
  encrypted shared tokens, scoped default-off Skills and opt-in chat Tools.
- [ ] Complete authenticated DingTalk discovery, document read/write and
  explicitly authorized ordinary chat-send acceptance on actual service accounts.
- [ ] Establish Android encrypted-message support before exposing that capability.

- [x] Add one task center for Agent/Subagent runs, all schedules, Termux tasks
  and authorized AgentLink task snapshots, retaining execution ownership.
- [x] Add precise Stop actions, terminal Termux output/Forget and native remote
  chat/result links without automatic retries.
- [x] Limit configuration checks to saved LLM/speech providers, with bounded
  requests, explicit partial speech verification, safe error details and repair advice.
- [x] Add bounded local 30-day LLM telemetry, detected input capacities, independent
  usage coverage, task/request aggregates, request filters and confirmed clearing.
- [x] Distinguish tested, configured-only, disabled and failed checks, with
  direct repair paths and safe localized errors.
- [ ] Complete the multi-device and real companion-service acceptance matrix.

Deferred reliability, scenario-template and memory/backup
ideas are recorded in [`BRAINSTORM.md`](BRAINSTORM.md), not promised as shipped.

## Message channels

See the [Channels contract](architecture/CHANNELS.md) for implemented scope,
ownership, UI and explicit availability limits.

- [ ] Validate official Feishu, DingTalk and WeChat owner-only messaging and
  multiple independent connections per platform on Android.
- [x] Add official Feishu WebSocket, DingTalk Stream and WeChat iLink adapters
  with owner filtering, encrypted credentials and independent connection state.
- [x] Add user-named connection management in a fifth Channels destination.
- [x] Persist accepted requests in shared Main Agent history and render
  source-tagged messages/results in Mochi Chat.
- [x] Introduce one interactive queue with local priority, safe same-process
  pause/resume and resource/permission revalidation.
- [x] Establish deduplicated admission, independent result delivery and honest
  interruption/unknown-outcome reporting without replaying side effects.
- [ ] Complete the design's real-account, multi-connection, accessibility and
  Android lifecycle acceptance gates before advertising channel support.

## P2 - Agent Browser

- [x] Add one grouped Agent Browser provider card with five Tool switches.
- [x] Add the visible per-turn Android System WebView session.
- [x] Implement bounded semantic snapshots and temporary element references.
- [x] Implement read, navigate, click, input, and scroll Tools.
- [x] Migrate Bing and Sogou Weixin research to Browser Tools and remove
  `search_web` and `fetch_web_page`.
- [ ] Add default-allow browser policy, blocked-platform-boundary, renderer
  recovery, background execution, and cleanup tests.

## P2 - Serial Subagents

- [x] Add isolated Researcher and Analyst roles.
- [x] Add one-at-a-time delegation with a two-child per-run limit.
- [x] Restrict children to Browser, read-only MCP, Skills, and Analyst JS by
  default; also expose connected, enabled Termux Tools with automatic execution.
- [x] Reuse the active Browser session and identify the child on its card.
- [ ] Add end-to-end provider and real-device Subagent validation.

## P2 - Optional signed extensions

- [x] Add the versioned `:extension-api` Binder contract.
- [x] Add same-signer explicit package discovery, binding, cancellation, and
  Tool adaptation to the base app.
- [x] Add the no-launcher optional Mi Home extension APK and QR connection UI.
- [x] Add encrypted Xiaomi sessions, region discovery, MIoT state/control, and
  user-selected homes/devices.
- [x] Add common MIoT lights, switches/plugs, climate/air devices, curtains,
  and read-only sensors.
- [x] Add television controls, camera state/settings, scale device status, and
  manual scenes.
- [x] Add foreground-only latest camera event images and the deterministic
  trusted Camera Snapshot card.
- [x] Add Tool-readiness-gated Smart Home Skill for Mi Home or Home Assistant.
- [x] Add default-on, same-run multimodal model input with bounded normalization and
  no history, memory, log, export, or Scheduled Agent persistence.
- [x] Allow one explicit serial Subagent handoff of the current validated image
  through a no-Tool visual prepass without exposing Mi Home Tools,
  descriptors, URLs, raw bytes, or reusable image capability to its Tool loop.
- [x] Build, sign, validate, checksum, and publish the universal extension APK
  with the normal Android Release.
- [ ] Validate Xiaomi QR authorization, region discovery, device control, and
  camera event retrieval against real accounts and devices.
- [ ] Validate in-place base/extension installation, Binder recovery, and
  configuration UX on real Android hardware.
- [x] Use automatic Termux execution across foreground, Scheduled Agents, and
  both Subagent roles; remove command approval and the separate background flag.
- [ ] Validate Termux foreground/scheduled/child
  execution, revocation, and task lifetime on real Android hardware.
- [x] Implement the shared extension UI library, Termux/Mi Home setup pages,
  common explicit enablement, and Mochi-owned AgentLink card.
- [ ] Complete the visual, accessibility, and first-time-user acceptance matrix
  in `android/extensions/README.md`, including real QR/external-app flows.
- [ ] Coordinate AgentLink native authorization/access-management styling in
  its companion repository; host card styling alone does not complete the work.
- [x] Implement the optional scoped WebDAV Files APK and readiness-gated Skill,
  conditional file operations, explicit LAN HTTPS access, and native binary staging.
- [ ] Validate user-owned Nutstore/Nextcloud/NAS compatibility and the WebDAV
  real-device SAF, certificate, LAN-permission, large-text and cancellation matrix.
  Local fixture coverage does not establish real-service compatibility.
- [x] Add the optional Home Assistant MCP-client APK, user-named instances,
  OAuth/PKCE and token authentication, explicit LAN/HTTP consent and selected
  remote tools with live revocation. Center the branded Mochi navigation tab.
- [ ] Validate Home Assistant OAuth/browser return, LAN permissions and
  read/control behavior against user-owned HA deployments on physical Android.
  Fake MCP servers and desktop UI fixtures are not real-device acceptance.
