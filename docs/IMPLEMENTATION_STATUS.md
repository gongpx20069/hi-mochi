# Current Implementation Status

This is a map of implemented capabilities and their verification boundaries,
not a release history or an ordered implementation plan. Product contracts
belong in [PRD](PRD.md); deferred ideas remain separate in
[Brainstorm](BRAINSTORM.md). Outstanding capability and real-environment
acceptance work is tracked in [issue #25](https://github.com/gongpx20069/hi-mochi/issues/25).

## Application structure

The Android build contains the `app`, `extension-api`, `extension-ui`, Mi Home,
Termux, WebDAV, WorkBuddy, Headset and Home Assistant modules. The host's core, feature, platform
and UI code are packages inside `:app`, not separate modules.
Headset assistant is a one-turn preview with a compact readiness dashboard,
extension-owned bottom voice panel and headset routing; the host supplies
shared speech/Agent capabilities through a signature-protected bound service.
Setup retains explicit grant/denial/unknown status for Xiaomi lockscreen-display
and host microphone entries, refreshes on return, and offers an explicit
20-second gesture test with cancellation, success and timeout states.
JVM fixtures cover permission changes, next actions, unknown OEM status, gesture
test lifecycle and Chinese 200% text; these do not establish OEM usability.
The user tested the updated dashboard on Redmi K40; device logs confirm that
host microphone and extension lockscreen grants are read as authorized.
An Enco Free4 assistant gesture reached the host on a Redmi K40 / Android 13
both unlocked and over keyguard. The device exposes an all-zero SCO address;
the route accepts that placeholder only with an unambiguous input endpoint.
The device also requires MIUI's explicit lockscreen-display grant; the user
confirmed extension-owned lockscreen conversation and readable frosted styling
after granting it and selecting the assistant; device logs include completed
recognition and synthesis. Disconnection and music focus still need
physical-device verification on the supported headset types.
The input-before-acknowledgement sequence and cancellation cleanup have JVM
coverage. Device logs confirm cue playback through the prepared SCO output
before capture, followed by reply playback through the media output.
Slow initial Bluetooth setup allows up to ten seconds, with delayed-success
and timeout fixtures; cold-connect reliability still needs device acceptance.
See [App architecture](architecture/APP_ARCHITECTURE.md) for the source layout,
composition roots, execution path and state owners.

| Area | Implemented behavior | Contract |
| --- | --- | --- |
| Native shell | Compose Chat/Companion, [Lab](architecture/LAB.md), Planner, Channels, Skills, Tools and Settings; typed surface navigation; persisted language/appearance | [Interaction](INTERACTION_DESIGN.md) |
| Permission setup | Skippable, installation-local first-launch guide only for missing basic grants; enabled-tool rows, real grant refresh, concise disclosures and optional OEM background instructions; no separate manual entry | [Interaction](INTERACTION_DESIGN.md) |
| Interactive execution | Application-owned local/channel queue, local priority, cooperative pause, execution leases and explicit interruption | [Channels](architecture/CHANNELS.md) |
| Agent | BYOK Chat Completions/Responses, typed Tool loop, progressive disclosure, on-demand Skills and serial scoped Subagents | [Technical](architecture/TECHNICAL.md), [Tool discovery](architecture/TOOL_DESIGN.md) |
| Prompts and responses | Centralized fixed instruction resources, live persona/context assembly, direct Chat content and concise Companion speech; capability-scoped card Tool | [Prompt architecture](architecture/PROMPT_ARCHITECTURE.md), [Tool discovery](architecture/TOOL_DESIGN.md) |
| Companion HTML cards | Optional allowlisted HTML/CSS/SVG, native summary/close/sources, on-demand offline WebView and explicit render fallback; no scripts or Browser session reuse | [Card presentation](architecture/CARD_PRESENTATION.md) |
| Context and memory | Capacity discovery, bounded compaction/recovery, compact direction/source history, lexical recall and opt-in independent Daily journal | [Context](architecture/AGENT_CONTEXT_MANAGEMENT.md), [Memory](architecture/MEMORY_DESIGN.md) |
| Planner | Room calendar/todos, bounded recurrence, reminder receipts, finite Agent schedules and persisted execution results | [Planner](architecture/TECHNICAL.md#4-planner-storage) |
| Voice | Foreground Companion wake, Android/iFlytek/Azure/Volcengine Doubao recognition and synthesis, Chat dictation, cancellation and audio focus | [Voice](architecture/VOICE_RUNTIME.md) |
| Browser and device Tools | On-demand WebView, semantic snapshots, user handoff and declarative web follow-ups; permission-gated app/media/location/camera capabilities | [Browser](architecture/AGENT_BROWSER.md), [Tool contracts](architecture/AGENT_TOOLS.md) |
| Workspace and attachments | Versioned file operations, dated uploads, 30/60-day cleanup eligibility, immutable history and owner-bound attachment delivery | [Workspace](architecture/AGENT_TOOLS.md#native-workspace-files), [Channels](architecture/CHANNELS.md) |
| Explicit channel delivery | Deferred text/file delivery with parameter-local destinations, durable claims, per-part acknowledgments and Unknown replay fences | [Channels](architecture/CHANNELS.md#explicit-text-delivery) |
| Providers and extensions | Native Amap, selected MCP/custom REST, five signed extension APKs (WorkBuddy desktop connector awaits real-account interoperability verification) and separately authorized AgentLink | [Tools](architecture/AGENT_TOOLS.md), [Extensions](architecture/EXTENSIONS.md) |
| Task visibility | Read-only aggregation of owned executions, exact Stop actions, optional default-on Chat task avatar, provider checks and bounded local request telemetry | [Ownership](architecture/APP_ARCHITECTURE.md) |
| Release tooling | Versioned signed ABI/universal host APKs, universal extensions, checksums, installed-version/manual update settings and in-place Android updates | [Development](DEVELOPMENT.md) |

## Verification boundaries

`verifyNative` and `verifyRelease` cover the repository's architecture/formatting
checks, Android Lint, JVM tests and APK assembly. The architecture check enforces
selected import rules, not complete architectural isolation.

CI runs the explicit device-smoke allowlist on API 29 and API 35. Protocol
fixtures cover transport construction, cancellation, deduplication and uncertain
delivery handling. They do not prove provider permissions, live-account delivery,
external application behavior or OEM background reliability.

Wake/audio quality, camera/background admission, permission recovery, process
death, accessibility, battery use and long-running behavior require device
acceptance. Xiaomi, Home Assistant, WebDAV and messaging integrations also need
the user's actual service and authorization. Acceptance commands and fixture
scope live in [Development](DEVELOPMENT.md); a passing fixture is not a blanket
compatibility claim.

## Current limits

- There is no general persona/conversation/planner backup or restore flow.
  Provider sharing and attachment Save/Share do not provide one.
- Manual MCP requires public HTTPS endpoints; the host's Android LAN permission
  does not override that policy. WebDAV and Home Assistant have separate grants.
- PDF/DOCX/XLSX are storage/delivery-only. File paging uses weak metadata
  validation; edits and delivery verify actual content hashes.
- File listing/search enumerate and sort a directory before applying result
  limits. Large directories therefore still have unbounded enumeration cost
  relative to the requested page size.
- Upload cleanup is not a total storage quota: history snapshots, generated
  outputs and working files are retained independently.
- Channel execution is owner-bound and process-dependent. Interrupted tasks
  and uncertain deliveries are not automatically replayed; platform
  acknowledgment does not establish human receipt.
- UI state and Tool configuration have substantial ownership concentrated in
  `MochiHomeViewModel` and `DataStoreToolCatalogRepository`; `MochiApp` retains
  the application shell and surface routing.
