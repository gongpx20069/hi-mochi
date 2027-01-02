# Native Android App Architecture

## 1. Current layout

```text
android/
├── app/
│   └── src/main/java/com/example/mochi_pet/
│       ├── MainActivity.kt
│       ├── MochiApplication.kt
│       ├── MochiAgentFactory.kt
│       ├── core/
│       ├── feature/
│       │   ├── home/
│       │   ├── lab/
│       │   └── journal/
│       ├── platform/
│       └── ui/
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

`settings.gradle.kts` includes nine Gradle modules: the host, two shared
libraries, and six extension applications. The host's `core`, `feature`,
`platform`, and `ui` directories are packages inside `:app`, not independent
Gradle modules. `core` includes domain contracts, Agent execution, repositories,
Room, and provider clients; it is not an Android-free module.

`MochiApplication` is the application-scoped composition root.
`MainActivity` connects Android lifecycle/permissions to `feature/home`.
`MochiApp` renders the shell and surfaces; `MochiHomeViewModel` owns navigation,
drafts, voice interaction state and settings events. `feature/journal` has its
own ViewModel and UI. Platform adapters own Android execution and device I/O.
`MochiAgentFactory` assembles an actor-scoped Tool registry and Agent runner.
Repository-root `agent_resource/` supplies static, validated APK resources.

Within `feature/home`, `MochiApp.kt` connects state and callbacks and dispatches
surfaces. Conversation, Settings, Skills and Tools render in their respective
`*Screen.kt` files; `MochiChrome`, `HomePresentation`, `HomeInformation` and
`ChatPipelineUi` hold the shared shell, cards, informational views and progress
presentation. Planner, browser and standby components stay with their existing
feature files. Extracted UI functions receive state and callbacks without taking
ownership of the ViewModel's state, runtime jobs or navigation.

The production interactive path is:

```text
local text / recognized speech / authorized Channel input
  -> ConversationRuntime -> ConversationTaskStore + LocalFirstQueue
  -> execution lease + provider configuration + conversation context
  -> MochiAgentFactory -> AgentOrchestrator -> ToolRegistry
  -> atomic history/result publication
  -> local completion/speech or original-route ChannelOutbox
```

Progress and validated local navigation can be published during execution;
final completion events follow durable history publication.
Scheduled runs have their own persisted reservations and Workers. Serial
Subagents remain children of their caller, not another interactive queue.
The task center observes these owners rather than executing their work.

## 2. Ownership

| Component | Owns |
| --- | --- |
| `MochiHomeViewModel` / `AndroidVoiceRuntime` | voice interaction generations and presentation / STT, synthesis and playback lifecycle |
| `AgentOrchestrator` | prompt/model/tool loop, round limits and run-local Tool disclosure |
| `ContextSession` / `AgentRunContext` | Fixed-input boundary, run-local estimates/summary, atomic trajectory compaction and bounded overflow recovery |
| `ContextRunScope` | Orchestrator-owned coroutine scope sharing one recovery claim and connection-scoped observations across the root and children; no telemetry dependency |
| `ContextKnowledgeRepository` | Bounded non-secret model metadata/calibration DataStore; cancellable optional refresh outside inference |
| `TelemetryChatClient` / `ModelTelemetryRepository` | Shared LLM request metadata capture, bounded local diagnostic retention and SQL aggregates; no execution ownership |
| `SerialSubagentCoordinator` | one active child, per-run delegation count, cancellation propagation |
| `AgentPromptBuilder` | persona sections, memory recall, skill catalog, time context |
| `PersonaRepository` | app-private SOUL/USER/AGENTS files and atomic updates |
| `AgentMemoryRepository` | [Conversation persistence and recall](MEMORY_DESIGN.md#1-current-design) |
| `RoomMemoryRecallStore` / `RecallMemoryTool` | Explicit bounded journal/conversation retrieval and live journal-setting revocation |
| `SkillRepository` | Agent Skills metadata, resources, and enablement |
| `ToolRegistry` | schema registration, validation, dispatch |
| `ToolCatalogRepository` | built-in enablement, MCP/OAuth, REST definitions and encrypted credentials, selected schemas |
| `RestHttpTransport` | bounded cancellable JSON HTTP, public-address checks, single dispatch and no redirects |
| `AgentLinkClient` | typed shared-chat requests, scoped connection state, non-secret links |
| `AndroidAgentLinkClient` | explicit Activity result authorization, signer pinning, bounded Messenger IPC |
| `AgentLinkResultMonitor` / `AgentLinkResultRepository` | exact submitted-operation receipts, encrypted durability, separate viewed/announced revisions |
| `AndroidMochiExtensionClient` | trusted package discovery, signature/version validation, binding, and cancellation |
| `ExtensionAgentTool` | bounded extension schema registration and Tool result translation |
| Headset extension process | Default-assistant entry, permission guide, private bottom voice panel, headset routing and one-turn interaction |
| `VoiceSessionService` / `ExtensionVoiceSession` | Signature- and caller-validated, foreground-bound access to existing host speech and Agent capabilities; ordered bounded IPC, input lease and audio cleanup, no headset UI or persistent service |
| Mi Home extension process | Xiaomi QR session, cloud requests, MIoT mapping, device selection, and ephemeral images |
| Termux extension process | Setup, command dispatch, task IDs and result callbacks; the bundled supervisor executes inside Termux |
| WebDAV extension process | Encrypted scoped connection, HTTPS/DNS policy, conditional file operations, private staging and native SAF import/export |
| Home Assistant extension process | Per-instance OAuth/token credentials, LAN consent, MCP discovery and selected remote Tools |
| WorkBuddy extension process | Keystore-protected personal login and selected desktop, in-memory relay credentials, one request receipt/reply and bounded private file staging; host holds only opaque grant revisions, file-tool enablement and transient updates |
| `TermuxRuntimeState` | Registry revocation generation and transient task views; no execution approval state |
| `AgentTaskRuntime` | Bounded process-local run observations and exact foreground coroutine ownership |
| `ExecutionSessions` / `AndroidExecutionHost` | Exact conversation-Job execution leases, foreground-start acknowledgement, progress and terminal notification identity; no second queue |
| `MochiForegroundService` | Shared microphone/data-sync foreground lifecycle, mode-specific notification, bounded CPU wake protection and exact-run Stop |
| `ChatTaskOverlayController` / `ChatTaskOverlayState` | Process-local Chat admission IDs and transient voice presentation, read-only task/progress observation, shared permission/visibility gates and dismissible avatar; no execution ownership |
| `TaskCenterViewModel` | Read-only source aggregation, explicit source-specific actions and cancellable configuration reports |
| `AgentBrowserRuntime` | per-turn WebView, mode, snapshots, handoff and serialized cleanup/deletion |
| `FollowUpManager` | up to ten encrypted watches, serialized checks and deduplicated handoff to the conversation queue |
| `CardHtml` / `CardWebView` | bounded jsoup parsing and allowlist reconstruction / on-demand offline, scriptless Companion HTML/SVG rendering; no Browser session ownership |
| `MediaToolRuntime` / `AndroidMediaPlatform` | typed media actions, live Tool gates, serialized outcome checks, ephemeral player/session IDs, native discovery and search dispatch, weak resumed-Activity launch ownership and local media volume |
| `AppToolRuntime` / `AppPlatform` | six foreground-only app Tools, generic discovery, navigation, conditional batches and control without media access, one shared reference owner per registry; production uses AndroidMediaPlatform with a mutex shared with MediaToolRuntime |
| `AppAccessibilityService` | selected-package active-window checks, bounded filtered native control snapshots, short-lived single-use references and Android actions; never model planning or persisted screen contents |
| `UserAssistanceCoordinator` | process-local ID-correlated, cancellable pending question/browser handoff |
| `BrowserSettings` | visited host/time and last Agent-selected mode in Tool DataStore; no credentials or manual mode overrides |
| `BrowserWebsite` | transient native UI grouping by registrable domain; exact-origin credentials and a data-presence flag, never Cookie values |
| `BrowserCredentialVault` | revision-checked, encrypted native-only account catalog; never part of Tool results or Provider sharing |
| `BrowserCredentialCapture` | source-validated top-level form submissions, transient save requests and turn-local password redaction |
| `McpStreamableHttpClient` | MCP sessions, discovery, and calls |
| `AndroidJavaScriptExecutor` | bounded JavaScript in an isolated process |
| `PlannerRepository` | revision-checked calendar/todo commands, recurrence instances, completion, exceptions and reminder receipts |
| `MochiNavigationReducer` / `MochiHomeViewModel.navigate` | deterministic intent-to-surface reduction / state publication and transition side effects |
| `NavigationPolicy` | intent/date-to-surface rules |
| `AndroidUserReminderController` | opt-in local notifications, permission readiness and AlarmManager/WorkManager reconciliation |
| `RoomAgentScheduleRepository` | finite Agent plans, transactional run reservation, versioned configuration snapshots and durable results |
| `core/journal` | date-bounded saved evidence, journal lifecycle and independent typed summary requests |
| `platform/journal` | quiet midnight WorkManager reconciliation, per-date workers and Provider-change cancellation |
| `JournalViewModel` / `feature/journal` | independent opt-in settings, past-day cards and detail actions; composition slots in Settings/Planner |
| Feature ViewModels | screen state and user events |
| `ConversationRuntime` / `LocalFirstQueue` | Application-owned local/channel tasks, one interactive slot, cooperative pause and original-route Outbox |
| `ChannelConnections` / `ChannelTransport` | Keystore-encrypted per-connection credentials and official owner-bound messaging adapters |
| `ConversationTaskStore` | Room admission/deduplication, immutable source receipts, terminal fencing and restart recovery |
| `ImageNormalizer` | Shared bounded image decoding, orientation, metadata removal and transport limits; no source authorization or persistence |
| `ChatImageStore` | Backup-excluded immutable image files, opaque message references, bounded previews and orphan cleanup |
| `WorkspaceFiles` | Native real-path policy, bounded UTF-8 paging/search, version checks and atomic text writes; no UI or permission grants |
| `ChatFileStore` | Native SAF imports, original-name/provenance metadata, immutable file snapshots and explicit save/share |
| `FileOutbox` | Immutable source versus explicit owner-bound delivery route, frozen attachment/version receipts, durable pre-send claim and Unknown fencing |
| `UploadMaintenance` / `UploadCleanupWorker` | Persisted last-success cadence, unique on-demand WorkManager execution and idle-only upload-original retention; no AI scheduling or history deletion |
| `CameraRuntime` / `CameraCaptureService` | One cancellable CameraX session, optional manual preview, automatic capture-scoped camera service and OS admission failures; no draft or Agent ownership |

No Composable may call the LLM, database DAO, SpeechRecognizer, TextToSpeech,
or Android content provider directly.

DingTalk Docs/Chat use the existing Tool catalog and MCP transport, not another
runtime or backend. One connection owns Keystore-encrypted access/refresh tokens
and identity, with shared expiry and connection/registry revisions in DataStore.
Missing fields retain disconnected defaults; no Room schema changes are involved.
Only the gateway origin reaches summary/UI state. Discovery is cancellable and
revision-checked, with exact document candidates and explicit per-tool opt-in
for chat. A serialized refresh serves both fixed official endpoints without
replaying writes. Provider sharing excludes tokens. Old marketplace credentials
remain encrypted/inactive until successful replacement or explicit disconnect.

`core/text` owns the shared CommonMark parser with GFM tables and deterministic
speech/notification plaintext conversion. It has no Android or Compose dependency.
`ui/text/MarkdownContent` renders that syntax tree as selectable native Compose
content for Skills and assistant chat, with worker-dispatcher parsing and
composition-local memoization rather than a global document cache.
`notificationPreview(text, maxCharacters = 60)` returns the first visible
graphemes of normalized text, omitting URLs and code content; it neither posts
notifications nor owns runtime state. Stored replies are never rewritten.

Tool visibility and search-state invariants are defined in
[Tool design](TOOL_DESIGN.md); executor availability and Skill readiness
must not be derived from the model's currently disclosed subset.

## 3. State model

```kotlin
sealed interface MochiSurface {
    data object Face : MochiSurface
    data object DateTime : MochiSurface
    data object Weather : MochiSurface
    data object Card : MochiSurface
    data object Conversation : MochiSurface
    data object Settings : MochiSurface
    data object Skills : MochiSurface
    data object Tools : MochiSurface
    data object Channels : MochiSurface
    data object Today : MochiSurface
    data class CalendarMonth(val month: YearMonth) : MochiSurface
    data class CalendarDay(val date: LocalDate) : MochiSurface
    data class Todo(val date: LocalDate?, val status: TodoStatus?) : MochiSurface
}
```

The app has one authoritative navigation state. Gestures, buttons, reminders,
and voice directives all dispatch typed navigation intents to the same owner.
The host uses `MochiNavigationReducer` and StateFlow-based surface rendering,
not Navigation Compose or a `NavController`.
Agent Browser does not add a navigation surface: Home may render a temporary
Browser Card, while every other current surface remains unchanged.
Researcher and Analyst reuse that top-level Browser session; the runtime actor
label changes the Home card title without creating a second WebView.
Home, handoff and manual-browser mounts each own a separate native host
container, not the shared WebView itself. Releasing an old host may detach only
its own child; it must not detach the page or reset its context after a newer
host has taken ownership. Handoff preserves the page, history and site session.

## 4. Dependency rules

```text
Compose -> feature ViewModels -> repository/runtime contracts
Platform adapter -> Repository/tool interface
Agent -> ToolRegistry -> typed tools
Main Agent -> SerialSubagentCoordinator -> isolated child AgentOrchestrator
Agent -X-> Compose/NavController/DAO/Android Context
```

Cross-module data uses immutable domain models. Do not pass Room entities,
Android `Context`, JSON maps, or navigation controllers through domain APIs.
Within `:app`, the dependency boundaries are package conventions.
`verifyArchitecture` checks core-to-feature imports and persistence/network
imports in Composable source files; it does not prove all ownership rules.

## 5. Persistence

- `MochiDatabase` uses Room schema 16. Conversation receipts persist a typed
  interaction policy: host-owned interaction or an external single turn with
  client-owned replies and no host navigation, App Control or general briefing.
  A live voice client can receive expired assistance updates from the encrypted
  pending queue and acknowledge them after playback. Execution restores the policy from storage, never from message-ID
  syntax. Migration 15-to-16 maps only legacy local `headset:` receipts to the
  external policy; ordinary and channel receipts keep host policy.
  Message rows contain nullable image/file
  references and immutable source/task metadata. The database includes
  `attachment_deliveries` with unique source/route/version and attachment
  indexes, and `message_deliveries` with unique source/connection/revision/content
  hashes and confirmed/total part counts. Delivery receipts retain no text,
  credentials or reply-context copies:
  the route references the existing encrypted conversation receipt. Files remain outside
  Room in backup-excluded private storage; database rows contain opaque IDs,
  not bytes or provider URLs. File cards are not automatically expanded into
  model history. Current input supplies metadata and a real workspace path,
  never full document content.
- `noBackupFilesDir/workspace` stores new uploads under
  `upload/YYYY-MM-DD/{files,images}/<uuid>`, alongside `outputs`, `work` and
  persistent [Lab](LAB.md) drafts in `miniapp`.
  Existing `inbox` paths remain readable and outside automatic cleanup.
  New images have independent persistent `chat-images` snapshots, marked by their
  private provenance manifests, so deleting an upload never breaks image history.
  Original names and picker provenance stay outside the model-accessible workspace.
  `workspace_maintenance` DataStore records only the last successful cleanup time.
  Startup/import completion enqueue unique one-time WorkManager cleanup when
  30 days are due; no timer/polling is added to file reads. Busy conversations
  defer cleanup of file originals older than 30 days and image originals older
  than 60 days; failure retries do not advance the timestamp. The workspace
  mutex protects deletion versus file I/O; cached paging paths are retained.
  `file-attachments` freezes delivery/input snapshots outside the model's write
  boundary. Native sharing exposes only an explicit file copy beneath
  `cacheDir/shared-files` through a non-exported, read-grant FileProvider;
  internal storage and workspace roots are not provider roots.
- File import, freeze, upload and encrypted WeChat CDN transport stream bounded
  chunks rather than buffering entire files. Text reads retain only the requested
  UTF-8 window plus character-boundary lookaround. A 32-entry LRU caches content
  hashes using size, modification time and available file identity; unchanged
  metadata permits range reads. Native writes invalidate the entry. Metadata-
  preserving external changes can evade read detection; writes/delivery still
  rehash actual bytes. The cache is process-local, not a second file snapshot.
  Content searches use bounded decoder chunks and query overlap; exact edits
  may materialize one supported text file up to the transport cap. Image
  normalization retains its existing bounded byte/bitmap pipeline.
- WorkBuddy originals use the same Workspace import boundary under
  `workbuddy_ws/<unique-id>/<safe-name>`, with the existing 20 MiB/type limits.
  The signed extension streams one read-only file; the host verifies length and
  SHA-256, rechecks authorization and atomically commits before returning actual
  directory/file paths to the Agent. Transfer cache IDs never become model file
  paths. This directory is outside automatic upload retention; disconnect does
  not remove already imported files.

- Room transactions own planner consistency.
- A separate schema-3 `TelemetryDatabase` under `noBackupFilesDir` owns
  `model_requests` and `model_tasks`. It never migrates or clears `mochi.db`.
  Compaction outcome/reason fields are independent of usage and transport status.
  Schema 3 adds nullable failure reason, provider code and exception trace columns,
  preserving existing records through the 1-to-2-to-3 migration chain. Only failed
  requests retain these fields. New reasons persist stable identifiers
  (`protocol.*` for protocol failures, otherwise the failure category), resolved
  to localized descriptions by the UI. Legacy English reasons remain displayable
  without rewriting rows or changing schema 3. Typed context-overflow exceptions
  retain available HTTP status and sanitized provider codes without changing
  recovery eligibility. Protocol reasons are typed; traces retain messages,
  causes, suppressed exceptions and frames after credential redaction, with no
  separate capture of request/response bodies. A trace is limited to 16,384
  characters, eight exceptions, 64 frames and four suppressed exceptions per node,
  and 2,048 message characters per node. Truncation is explicit.
  Exported schemas, migration/reopen/isolation coverage,
  and explicit migrations are required.
  Orchestrator-scoped coroutine metadata associates child calls with one root
  task. The shared LLM decorator records request start and completion with the
  same opaque ID; request measurements are transient and never serialized to
  providers. Existing context estimates are reused rather than retokenized.
  A bounded 128-entry diagnostic queue writes off the request path; dropped
  records or storage failures are reported without failing successful inference.
  Ended tasks carry their expected request count. A task contributes to each
  token average/maximum only when all expected rows and that usage field survive.
  Interrupted or incomplete tasks cannot masquerade as complete measurements.
  Request averages include only provider-reported values; missing values stay null.
  Compaction/retries are ordinary separately counted requests, not additional
  task totals. Self-check/onboarding calls are separately identified and excluded
  from business aggregates. Cached/reasoning counts are validated subsets.
  Queries cover a rolling 30 days. Cleanup runs on startup, writes, reads and a
  best-effort daily WorkManager task; Android may delay background physical
  deletion, but expired rows are never included in queries. Retention trims to
  20,000 requests/tasks and prunes earlier near the 20 MiB budget, leaving room
  for SQLite overhead. TRUNCATE journaling and FULL auto-vacuum reclaim pages
  rather than merely deleting rows; occupancy includes journal sidecars.
  Serialized clearing advances a capture generation so in-flight old requests
  cannot recreate deleted records. No prompt, response, Tool arguments/results,
  audio, credential, endpoint or raw provider error is stored. Error persistence
  uses application-owned categories/status only. No backup/export/share includes
  this database; capacity/calibration remain in their separate store.
  Context metadata keeps one comparable successful raw maximum per configuration,
  never a telemetry scan. Immutable memory updates signal a conflated DataStore
  writer on the application scope; request processing does not await persistence.
- `daily_journals` and singleton `journal_settings` store
  nullable native source counts and generation time for legacy compatibility.
  Opt-in and claim invalidation share a transaction; date uniqueness and
  claim-checked publication prevent duplicates and late disable/delete writes.
  Journal content is not inserted into conversation memory. Scheduled chat
  copies carry nullable `source_run_id` for evidence deduplication.
- DataStore owns non-relational preferences.
  Agent settings expose a shared observation flow; `display.task_overlay_enabled`
  defaults to true when absent, independently of Android's overlay grant.
  Chat overlay admission IDs and hidden/seen badges remain process-local rather
  than persisting a second task state. `MainActivity` supplies visibility and
  `ConversationRuntime` supplies admitted Chat IDs and progress. The overlay
  observes each admitted ID through Room's `observeSummary`, not the filtered
  task-center list, which omits successful/cancelled local receipts. Each
  subscription ends on terminal status or deletion; only the process-local
  terminal badge remains until foreground return or explicit hide.
  The shared capsule/window UI retains accessibility-overlay target avoidance
  for App Control and uses a separate non-focusable application window for Chat.
- The Tool catalog stores REST connections and endpoint definitions alongside
  existing settings; an absent REST field decodes as empty. Tokens use
  the existing Keystore cipher; summaries exclude plaintext credentials.
  Revision checks reject stale edits and calls, including results arriving after
  disable/delete. Catalog decode failures block updates rather than replacing
  saved settings with defaults. REST does not participate in Provider sharing
  and requires no Room migration. Only the foreground Main Agent registry loads
  these tools; editors invoke repository operations through the ViewModel.
- The LLM DataStore owns the versioned named-connection catalog and active ID;
  keys remain separately encrypted per profile using Android Keystore. The
  application-scoped provider-run coordinator gates foreground/scheduled Agent
  startup against active-configuration changes and cancellation, not UI state.
  Mochi onboarding derives readiness from loaded, nonfailed active-profile
  summaries; it has no separate persisted first-run flag or startup network
  probe. The home ViewModel owns a cancellable guided connection check using
  the typed LLM client and transient draft credentials: one synthetic tool call,
  bounded by the draft's configured Provider timeout for both HTTP and coroutine
  execution (60 seconds by default), without retries or real Tool execution. It saves/activates only after
  validation and rejects late cancelled results. Other navigation remains
  independent; missing configuration blocks chat and voice/capture entry.
- The speech DataStore owns `speech.profiles.v1`, a named per-account catalog and
  active ID, with a permanent Android system profile. Migration atomically retains
  active and inactive legacy cloud credentials/voices without decrypting their
  ciphertext. UI holds only summaries and transient masked replacements. Voice
  catalogs/previews resolve an explicit saved profile ID without changing active
  selection. Speech changes cancel only the current voice interaction/preview,
  not the application-wide LLM run coordinator.
- The Tool DataStore also owns AgentLink provider/individual switches, a
  user-confirmed package signer digest, and up to 20 non-secret machine/chat/task
  links with event cursors. No Room schema changes are needed. Human revision
  guards are run-local and never restored from these links.
- A separate DataStore under `noBackupFilesDir` holds up to 100 followed
  AgentLink operations and bounded answer excerpts, encrypted with a dedicated
  Keystore key. It is neither conversation memory nor Provider-share data.
  Only terminal records already viewed and announced are evicted; if all
  records are still needed, new submission fails visibly before remote dispatch.
  Operation identity is saved and background collection scheduled before send,
  so a lost acceptance reply never causes an automatic resend. Revocation clears
  retained results; late receipts cannot recreate a removed tracking record.
- Android Keystore protects BYOK credentials.
- Browser accounts use a separate `browser_credentials.preferences_pb` DataStore
  under `noBackupFilesDir`, encrypted as one catalog with the dedicated
  `mochi_browser_credentials_v1` Keystore key. At most 100 accounts are stored,
  with no silent eviction. Native summaries omit passwords; edits/deletes reject
  stale revisions. Cookies and this catalog have independent deletion controls.
  Login kind separates password and SMS accounts; absent kinds default
  to password. SMS records store only origin and phone, never a verification code.
  Website grouping is derived, not a second persistent account store.
  The runtime inspects local data presence; the Home ViewModel owns confirmed
  per-site deletion across manual-browser sheet disposal and publishes its result.
- A dedicated Tool DataStore owns built-in enablement, MCP configuration, and
  encrypted MCP/OAuth credentials.
- The base Tool DataStore owns only extension package enablement, selected
  extension Tool names, and non-secret presentation metadata. Extension
  credentials and device selections remain in the extension package's private
  Keystore-backed storage.
- Termux task IDs live in private extension preferences, while bounded command
  output and the versioned helper live in Termux's private storage. Neither is
  exported or backed up by Mochi. Provider and individual Tool settings govern
  automatic execution in foreground, scheduled, and subagent registries.
  Provider/Tool selections survive upgrades; there is no separate background
  authorization switch.
- The same Tool DataStore stores the encrypted Amap Web Service Key, optional
  Security Key, and provider enablement. Six native Tools call fixed official
  HTTPS REST endpoints; they are not represented as a remote MCP server.
- Room stores editable market skills and their upstream/local digests; built-in
  skills remain read-only application resources while Room stores their local
  enable/disable overrides. Memory Recall is managed instead by the journal
  settings row, without an independent override. The database includes a journal
  FTS index synchronized with publication/deletion and a persistent settings
  revision that revokes in-flight explicit recall.
- Repository-root `agent_resource/` is static Android build input, not another
  runtime. It owns built-in Skill instructions/dependency metadata, references,
  native and first-party extension Tool definitions, and fingerprint-bound
  English annotations. Gradle generates the host APK asset index; the shared
  extension API packages extension descriptors separately without duplicate
  host copies. There is no checked-in generated copy.
  `AgentResourceCatalog` caches immutable, integrity-checked resources only,
  never authorization or user switches. Kotlin executors and the existing
  Room/DataStore repositories own execution and live state.
- Conversation storage, memory retrieval and their settings follow
  [Memory design](MEMORY_DESIGN.md#1-current-design).
  Channel task/history provenance, credential ownership and shared execution
  follow [Channels](CHANNELS.md). ViewModels observe the production history
  stream; they do not duplicate final-message persistence.
- The Home ViewModel owns the unsent Chat draft, dictation phase and callback
  generation. Recognition only updates the draft, never the Agent/history.
  It also owns transient Chat quick-entry state. MainActivity supplies buffered
  start/stop events, excluding configuration stops; pause/resume alone is not
  an external return. The ViewModel checks current surface and activity at the
  foreground edge, and UI overlays can veto quick entry. Revealing history
  moves one composer node without replacing its field, draft or recognition
  session. Internal navigation and sending clear quick entry.
  Agent settings DataStore persists Chat/Companion selection; a serialized,
  conflated writer preserves the latest selection during rapid switches.
  `SavedStateHandle` retains the current activity's selection and takes priority
  over disk at restoration. Startup resolves the mode before rendering or
  allowing Companion wake capture, without replacing an incoming navigation
  intent. A fresh process restoring Chat starts in quick entry; drafts remain
  transient and conversation history uses its existing persistent store.
  The resumed UI supplies Companion visibility to `WakeRuntime`; the runtime
  and capture service independently enforce visibility and unlocked screen
  state without rewriting the saved wake preference.
- App-private `files/persona/SOUL.md`, `USER.md`, and `AGENTS.md` are seeded
  from bundled assets and updated atomically. Persona is intentionally not a
  Room model, and there is no HEARTBEAT file.
  Stock-document compatibility updates use exact content matching and preserve
  customized documents. [Prompt architecture](PROMPT_ARCHITECTURE.md) owns
  instruction sources and assembly.
- A local Companion request owns its card presentation callback. The
  Orchestrator derives its response prompt and internal initial `present_card`
  Tool from that capability; channels, scheduled work and children do not
  inherit it. The Home ViewModel validates current Companion state on Main
  before applying a card. Final reply delivery never stages or replays cards.
- DataStore owns Focus standby enablement and its validated idle-delay choice.
- Agent settings DataStore also owns the installation-local permission-guide
  completion bit (default false on new and upgraded stores). Home ViewModel writes
  it on explicit completion/skip; it is not an authorization cache. The home UI
  reads live Android grants and enabled Tool summaries, serializes Activity Result
  requests and refreshes on resume. No permission guide action executes a Tool,
  enables wake capture, or changes provider credentials.
  The default is enabled after 30 seconds; no Room migration is involved.
  The same Agent settings store owns Chat-only mute (default off). Its UI
  applies immediately; a persistence failure is explicit and retains the
  session choice. Preference updates preserve unrelated fields.
- The Home ViewModel owns the active Focus flag in `SavedStateHandle`; UI
  buttons and typed navigation intents use the same idempotent setter. The
  Agent navigation sink switches to the main dispatcher before updating it.
  External-app pause/resume preserves Focus; leaving Home explicitly clears it.
  Standby remains local presentation state and resets on pause.
- General persona/conversation/planner backup export/import is not implemented.
  Android application backup is disabled. The explicit Provider-share flow
  is separate from application backup and may include only user-selected
  LLM, speech, Amap, Tencent Docs, and manual MCP credentials; imported
  secrets are re-encrypted with the receiving device's Keystore key.

## 6. Error model

The task center observes existing Orchestrator diagnostics; it does not create
an execution queue or duplicate Agent prompts. Foreground cancellation
uses the exact owning Job, while scheduled cancellation uses its unique
WorkManager name without removing the next alarm. Cancelled claimed schedules
record `CANCELLED` in the nullable text result column and reschedule recurrence.
Its diagnostic dashboard excludes duplicate foreground run/child observations.
Event follow-ups, schedule-associated runs, independent Termux tasks and
AgentLink work contribute to dashboard counters. Ordinary conversation receipts
stay in their conversation surfaces.
Completed conversation text remains in Chat. Merely taking longer or moving the
app offscreen does not reclassify a conversation as independent background work.
Subagents retain their parent's schedule ID/Job, not another lifecycle.

Task snapshots come from Room/WorkManager, the existing Termux task Tool and
guarded AgentLink chat reads. General dashboard polling is limited to the resumed
task page; quota-consuming model checks are never periodic. Separately, the
application's mutex-serialized receipt monitor reads up to four exact pending
Mochi operation IDs per pass, followed by a 60-second pause. WorkManager supplies
best-effort collection at a 15-minute minimum interval after process death.
Terminal receipts stop being polled. The provider/chat switch and fresh native
read-granted machine set gate reads and voice eligibility; access generations reject
in-flight replies after local switch/revoke changes. Each dashboard source
refresh is bounded to 20 seconds and reports failure independently. Terminal
Termux snapshots are retained without repeatedly reading output.

Home combines actionable, unannounced AgentLink revisions within the readable
machine set with completed follow-up receipts awaiting local reporting.
Companion's compact list and Chat's aggregate
card share that projection; no additional queue, table, summary request or UI poll
is introduced. `ConversationRuntime` snapshots all authorized pending receipts for
local tasks only and carries its versions in the process-local completion event,
not in the model response contract. The fallback Home runner uses the same contract.
Before Agent execution, shared admission uses the provider's existing
`ContextSnapshot`, query and off-Main token estimates with the
[summary work budget](AGENT_CONTEXT_MANAGEMENT.md#7-run-context-and-compaction-transaction).
Affordable snapshots retain every receipt. Only a projected rolling-overhead
budget failure selects a smaller attention-ordered prefix of complete receipts;
no receipt is truncated and there is no character or item cap. Unselected receipts
stay pending with an explicit remaining count that survives compaction.
The selected snapshot owns playback versions; its capacity/calibration snapshot
is passed into the Agent rather than acquired again. Admission never retries a
completed Agent or creates a background reporting loop.
Reporting policy and JSON receipt data share a developer message; its placement
and compaction contract are defined in
[Prompt architecture](PROMPT_ARCHITECTURE.md#3-interactive-request-assembly).
The program-owned receipt versions remain unchanged. Channels do not receive this
local reporting context. Successful combined-reply playback acknowledges only exact
selected snapshot versions, never the remainder. Manual whole-card acknowledgement
still confirms the entire pending projection and also marks it viewed.
History and newer revisions survive; failed saves keep the card and expose an error.
Configuration probes are separately bounded and return typed status/repair
targets. UI translates those targets into existing navigation and platform
permission/setup actions. No Composable invokes a Tool, LLM or repository.

Errors are typed by domain: validation, permission, not found, conflict,
network, provider, cancellation, and internal. UI copy is derived at the
feature boundary. Do not turn failures into empty success responses.

## 7. Testing boundaries

- Pure JVM: date resolution, navigation policy, prompt assembly, tool argument
  validation, recurrence, and reducers.
- Room tests: DAO queries, transactions, migrations and reopen compatibility.
- Instrumentation: Compose navigation, permissions, reminders, process death.
- Real device: wake word, STT/TTS, audio focus, media buttons, OEM clocks.

## 8. Tool providers

The Agent registry is assembled immediately before each run so settings changes
take effect without restarting the app:

```text
immutable native definitions --enabled--> ToolRegistry
JavaScriptEngine adapter -----enabled--> ToolRegistry
Agent Browser provider -------enabled--> ToolRegistry
selected MCP definitions -----enabled--> ToolRegistry
Amap native Tools -----------enabled--> ToolRegistry
trusted bound extensions ----enabled--> ToolRegistry
authorized AgentLink --------enabled--> foreground Main-Agent ToolRegistry
```

Skill discovery follows the same runtime enablement boundary. Only enabled
Skills enter the compact `<available_skills>` catalog. Full `SKILL.md` content
is loaded on demand, and activation must fail explicitly when the Skill is
disabled or when its required Tool/provider is unavailable. Tool parameters
remain in function schemas; shared and mode-specific instructions follow
[Prompt architecture](PROMPT_ARCHITECTURE.md), while schema visibility follows
[Tool discovery](TOOL_DESIGN.md).

The Tools Compose surface never executes a Tool directly. It sends typed events
to `MochiHomeViewModel`, which updates `ToolCatalogRepository`. Notion OAuth
returns through the Activity deep-link channel and is completed by the
repository before discovered schemas become eligible for prompt registration.
Feishu setup sends typed `FeishuUiAction` events to the same ViewModel.
Its cancellable ViewModel authorization job owns a temporary localhost callback
through `FeishuOAuthClient`; no Activity deep link or hosted callback is needed.
The repository owns encrypted app credentials/tokens, serialized rotation,
connection revisions, and independent registry revocation. See `AGENT_TOOLS.md`
for the fixed transport and exact permission contract.
Agent Browser enablement follows the provider-card pattern: one master switch
and five adjacent individual Tool switches. The session controller is created
lazily by the first Browser Tool call and destroyed after the final model
response, before TTS, or on every earlier exit path.
Tencent Docs uses its official hosted MCP endpoint with an encrypted personal
token pasted through the Tools surface; its discovered tools use a dedicated
raw-Authorization mode rather than OAuth or Bearer formatting.

Remote MCP endpoints pass the same public HTTPS policy as web tools. Private,
loopback, link-local, credential-bearing, and non-standard-port endpoints are
rejected. JavaScript execution is local but process-isolated and has no bridge
to Android or network capabilities.

AgentLink is a separate typed companion-app integration, not MCP or a Mi Home
extension. Agent Tools depend only on `AgentLinkClient`; Android components and
Binder remain in `platform/agentlink`. Compose sends typed events to the
ViewModel, which invokes the client/repositories. Only the Activity translates
validated native launch requests into explicit Android intents. A registry
refresh and each invocation check current authorization, connection and switches.
Subagent and scheduled registries do not include AgentLink. Remote task lifetime
belongs to AgentLink/Bridge, not the calling Mochi coroutine.

## 9. Optional extension modules

The extension layout is:

```text
android/
├── app/
├── extension-api/
│   └── src/main/{aidl,java}/com/example/mochi_extension/
├── extension-ui/
└── extensions/
    ├── mijia/
    ├── termux/
    ├── webdav/
    ├── homeassistant/
    └── workbuddy/
```

Dependency direction is fixed:

```text
app ---------------------> extension-api + extension-ui
extensions:{mijia,termux,
  webdav,homeassistant,workbuddy} --> extension-api + extension-ui
app -X-------------------> extension implementation modules
```

`extension-api` contains immutable Binder parcelables and AIDL interfaces for
metadata, connection state, Tool definitions, asynchronous Tool calls,
cancellation, and bounded attachments. It contains no provider implementation,
Compose UI, network client, secret storage, or model dependency.

The unified extension experience in `INTERACTION_DESIGN.md` uses the
`:extension-ui` compile-time Android UI library for the shared Mochi theme,
cards, and setup shell. It is consumed by `app`, `extensions:mijia`, and
`extensions:termux`, `extensions:webdav`, `extensions:homeassistant`, and `extensions:workbuddy`. That library owns only
presentation tokens/components, never authorization, provider state, Binder,
networking, or secrets. It must not depend on an application module or change
`extension-api` into a UI dependency. AgentLink remains an independent
repository/protocol and needs coordinated native-page styling; it cannot
consume Mochi's host application module.

The shared theme library owns explicit dark/light palettes, defaulting to dark;
it never reads host preferences. `AgentSettingsRepository` persists the host's
`AppAppearance` in the existing DataStore. The Home ViewModel owns selection,
serialized saves and visible rollback on failure. MainActivity resolves System
against Compose's current Android configuration and applies the palette above
all host dialogs plus matching system-bar icons. It handles
`uiMode|locale|layoutDirection|screenLayout` without recreation, including OEM
screen-layout notifications during locale changes. AppCompat owns app-locale
persistence; a static Compose localization scope refreshes translated labels
while retaining state and effects.
Below API 33, the host forwards AppCompat configuration callbacks to the view hierarchy.
Same-language selection skips writes and notification-refresh broadcasts.
Optional extension APKs keep their own presentation lifecycle; changing the
host preference does not silently change settings in another application.

`AndroidMochiExtensionClient` binds an explicit package only after PackageManager confirms
the expected package name, signing-certificate digest, signature-level bind
permission, exported service identity, minimum host version, and supported
protocol version. Binder death, timeout, cancellation, package replacement,
disablement, logout, and Activity destruction remove affected Tools and close
pending attachment descriptors.

The Mi Home extension is a separate application ID with no `MAIN/LAUNCHER`
intent filter. Its connection Activity and Binder service require the Mochi
signature permission. It owns QR authentication, encrypted session refresh,
region discovery, MIoT specifications, device mapping, and image retrieval.

The WebDAV extension likewise has its own protected Activity/service and no
launcher. `WebdavApplication` owns one process-local repository/DataStore;
credentials and transfer bytes never enter host storage. The host persists only
provider/Tool switches and a revocation revision. Connection-scoped opaque
identities bind registries to the selected account/root without exposing it to
the model. The host does not depend on the extension implementation module.

The Home Assistant APK follows the same dependency and trust boundary.
It owns MCP transport, OAuth/PKCE and refresh, per-connection LAN consent,
encrypted multi-instance state and selected remote schemas. The host owns
only provider/Tool switches and its revocation revision. It consumes bounded
dynamic definitions through `extension-api`, not HA implementation classes.

Tool calls are asynchronous and identified by immutable call IDs. The host can
cancel an active call, and late Binder callbacks are rejected using the same
top-level interaction/session validity checks as native Tools. Extension
responses use bounded typed envelopes and cannot navigate, render Compose,
open URLs, or access Mochi files or databases.

Image attachments cross the process boundary through a read-only
`ParcelFileDescriptor`, never through Binder byte arrays, Base64 JSON, shared
filesystem paths, or exported world-readable files. The host validates
declared MIME type, byte count, image dimensions, and total decoded size before
rendering, then closes the descriptor and deletes any temporary host copy. It
normalizes at most one image to a maximum 2048-pixel edge, 4,194,304 pixels,
and 2 MiB. The normalized bytes may enter the current foreground Main-Agent
request when the selected provider's explicit image-input permission is
enabled. A per-run in-memory relay may then hand the same image to at most one
serial Subagent when `delegate_agent` explicitly sets `include_image=true`.
The host first runs a no-Tool multimodal analysis request, rejects Tool calls or
raw image echo, and injects only bounded text observations into the normal
Subagent request as explicitly delimited untrusted user-role evidence, never as
persona or system instructions. The Subagent Tool loop receives no image bytes,
extension Tool, descriptor, URL, parent history, or reusable relay. Bytes never
enter Tool JSON, persistent state, or Scheduled Agents.
