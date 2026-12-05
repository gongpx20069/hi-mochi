# Mochi product ideas

These are deferred ideas, not shipped features or a commitment to implement
them next. Current requirements belong in `PRD.md`; delivery status belongs
in `ROADMAP.md`.

The current iteration implements the task center and configuration checks.
The following ideas retain the other recommendations from that discussion.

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

## Ready-to-use scenario templates

Build on existing Scheduled Agents and Skills rather than another executor.

- Morning briefing: weather, today's agenda and important unfinished todos.
- Evening review: completed work, remaining items and tomorrow's plan.
- Weekly research: gather sources, summarize findings and write to an
  explicitly selected Notion or Tencent Docs destination.
- Ask for only the time, topics and destination needed by the template.
  Show dependencies and the resulting editable instruction before enabling it.
- Distinguish informational output from actions that modify external data.
  Installing a template must not enable Providers, Tools or permissions.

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

## Prioritization

Favor repeatable daily usefulness and reliability over the number of optional
extensions. Validate a small set of complete user journeys before expanding
platform coverage. Promote an idea into the PRD, interaction contract and
roadmap only after its scope and measurable acceptance conditions are agreed.

## Message channels proposal

Status: design only. No channel adapters, fifth navigation destination, shared
queue or resumable Agent execution are implemented by this proposal. It does
not change the current runtime, memory or voice contracts.

### Product scope

A **Channel** is an input/output connection to the same Main Agent, not an MCP
server, Skill, separate persona or second Agent runtime. Local text/voice and
external messages share the owner's existing model, persona, enabled Skills
and Tools. Android permissions, live Tool switches and foreground requirements
still apply; connecting a channel grants no new Tool or platform permission.

The first target platforms are **Feishu, DingTalk and WeChat**, in that order.
WeChat means WeChat private messaging, not WeCom. QQ and WeCom are not part of
this first scope. Initially accept only explicitly bound owner's direct
messages; group chats, other users and autonomous bot-to-bot conversations are
excluded. Channel authorization is separate from existing document/chat MCP
authorization, including DingTalk Workspace.

Every platform supports a collection of connections in the data model, including
multiple Feishu connections or multiple WeChat connections. This does not promise
that a platform permits concurrent logins to the same account from multiple
devices. Verify supported account/bot combinations before exposing them.

Each connection has a stable local ID, platform kind, **user-defined name**,
platform account/tenant identity, owner binding, credential reference, connection
revision and independent receive/connection state. Do not impose "work",
"personal" or any other purpose classification or automatically use those names.
Renaming changes presentation, not identity, message ownership or routing.
Identical names must remain distinguishable through platform/account details;
names are never authorization keys. Reconnecting to a different account requires
fresh confirmation and cannot redirect an old task's reply.

### Channels destination and conversation UI

Proposed bottom navigation: **Mochi / Planner / Skills / Tools / Channels**.
Channels is a first-class destination, not a Tools provider or a Settings-only
page. Preserve existing localization, compact visual tokens, accessible labels,
48 dp touch targets and usable navigation at larger font sizes.

The Channels page lists connections, not only platform categories. Each card
shows the platform icon, user-defined name, connection status, bound identity
and pending count. **Add** selects a platform, asks for a name, completes the
platform's supported authorization flow, and confirms the owner binding and
shared-history disclosure. Do not ship a generic credential/QR form that implies
an unsupported platform login flow.

Connection details expose rename, diagnostics, receive enablement, associated
messages, reauthorization and removal. Pausing receipt stops new task admission
without silently cancelling accepted work or preventing its replies. Revocation
blocks subsequent calls/delivery using that connection and explains the fate of
queued and active tasks. Removal requires an explicit choice about pending
tasks; it never silently forwards them to another connection. Retained history
keeps a non-secret source tombstone after removal.

Mochi Chat shows **one chronological history for all connections and local
input**. Add a small platform icon and connection-name tag next to the existing
message metadata; local messages use a localized local-source tag. Tags on
assistant replies identify the destination connection and link back to the
associated request. Selecting a tag opens connection details, or a removed-
connection explanation. Long names truncate accessibly, with the full name
available in details. No user-defined name changes the displayed speaker role.

Queue/pause/resume notices are task status UI, not fabricated assistant replies
or repeated model-history messages. Source-tagged channel replies appear in
Chat but do not automatically speak, navigate the phone or disturb Companion.
Keep the local composer available while another task runs. Show "waiting for
the current operation", "paused for a local request" and "resumed" distinctly;
offer exact-task Stop rather than claiming instantaneous preemption.

Extend the existing task center with source, current step, queue/pause reason,
result and delivery status. Execution completion and reply delivery are separate:
platform acceptance does not mean the owner read a message.

### Unified history and task-owned execution

Persist every accepted user request immediately, including queued requests,
rather than saving only successful user/final-assistant pairs. Persist a final
reply once before delivering it; displaying it locally and sending it externally
must not create two assistant history entries.

Messages carry stable IDs, an application-owned ordering sequence, received and
provider timestamps, speaker, source connection, verified sender, external
conversation/message IDs, task ID, reply association and lifecycle metadata.
Provider timestamps and user-editable names are not ordering or routing authority.
Current history migrates as local-origin data, preserving timestamps, turn links
and scheduled-run provenance; it must not acquire an invented channel identity.

All task inputs and final replies belong to the Main Agent's shared history.
Per-task execution trajectories/checkpoints are separate from this user-facing
history; intermediate Tool arguments/results are not automatically exposed or
copied into ordinary memory. Failures, partial outcomes and cancelled requests
remain visible with their real status, never as successful assistant evidence.

Construct model context from typed provenance, not source labels written into
message bodies. At startup, identify the current request and a bounded history
revision. Other queued requests remain visible in Chat but are not additional
instructions to execute in this turn. A completed task is not executed again
because its input is present in recent history or recall.

On resume, retain the original task trajectory and incorporate relevant
completed intervening interactions once, using a history cursor and task IDs.
Do not mutate an in-flight model request. If a model requested several Tools,
preserve the pending call list and matching results; introduce new history only
at a provider-valid message boundary, not between an assistant Tool-call batch
and its incomplete Tool results. Invalidate stale pending work explicitly before
replanning; never invent successful Tool results to repair a transcript.

Cross-channel context sharing is deliberate for this single-owner product.
Binding must disclose that messages become shared local history and may inform
replies on other bound connections through the selected model Provider. Future
multi-user/group access requires a different isolation contract, not just a new
allowlist entry. Retention, explicit recall, journals and deletion must preserve
source/task semantics and exclude queued requests from evidence of completed work.

### One execution slot and local-first scheduling

All interactive local/channel requests enter one coordinator. At most one task
advances the Main Agent model/Tool loop at a time; serial Subagents belong to
that task, not independent queue entries. Multiple channels do not imply multiple
concurrently executing Main Agents.

When selecting work, use:

1. Waiting local requests, in admission order.
2. The channel task paused for local work.
3. Other channel requests, in admission order.

A local submission requests a running channel task to yield. Channel arrivals
do not preempt local work or each other. Local submissions queue behind an
already running local task instead of implicitly cancelling it; Stop remains
explicit. This is an intentional future change to the current local send/wake
cancellation behavior. Speech capture, wake interruption and reply playback
must be separated from Agent cancellation in the implementation: draft dictation
alone does not enqueue work or pause a task. Stopping speech is not stopping an
Agent task.

Bound queue size and waiting lifetime, expose overload/expiry, and never execute
an expired instruction merely because the phone became available. Continuous
local activity can delay channel work; report that honestly and allow cancellation
rather than silently weakening local priority. Choose concrete limits before the
runtime implementation and cover saturation/expiry deterministically.

Query-status and cancel controls authenticate the same owner and target exact
tasks through a control path that remains responsive while the Agent is busy.
Coalesce external progress updates and respect each platform's reply windows
and rate limits. Status/Stop must not wait behind the task they address.

### Safe pause and resume

"Local first" means immediate admission and handoff at the next **safe point**,
not freezing an arbitrary coroutine, network operation or remote system.

| Execution phase | Yield behavior |
| --- | --- |
| Before the next model or Tool request | Save a checkpoint and release execution ownership |
| Model request in flight | Initially wait for its response, preserve it and stop before dispatching subsequent work |
| Tool call in flight | Wait for a recorded outcome; do not cancel/retry a mutation just to yield |
| Multiple requested Tools | Pause between calls, retaining the full batch and next-call position |
| Active serial child | Cooperatively pause child and parent as one task |
| Browser, manual handoff or other exclusive resource | Yield only after safe release or proven isolation; otherwise show why local execution is waiting |

Stop is cancellation, not pause or rollback. A remote command may continue
after submission or cancellation; report its known/unknown outcome. Even a
single Agent execution slot does not stop previously submitted Termux or
AgentLink work. Audit existing Scheduled Agent and manual-browser resource
ownership before enabling handoff; do not claim a global execution mutex merely
because foreground/channel requests share a queue.

A versioned checkpoint identifies the task, reply route and authorization
revision; fixed inputs and complete Tool trajectory; pending model response/
Tool batch and next index; operation receipts; model/Tool/delegation budgets;
context compaction/disclosure state; child state; history cursor; configuration
revision; and pause/expiry times. Resume never resets budgets. Keep secrets behind
Keystore references and preserve existing bans on persisting camera images.
Do not serialize credentials, sockets, coroutine Jobs, WebViews or reusable
browser element capabilities into a checkpoint.

Before continuing, recheck cancellation, expiry, owner binding, current Tool
permissions and compatible provider configuration. Reacquire resources and
refresh stale references. A local task may have changed the same document,
schedule or browser state; reread and validate affected preconditions before
using a queued mutation. Do not silently switch accounts/models after a
configuration change.

First deliver **same-process cooperative pause/resume** with durable admission,
status and outcomes. Process death marks started work interrupted; a stored
checkpoint alone does not authorize automatic replay. Restart recovery is a
separate capability, limited to proven resumable boundaries with reconcilable
side effects. Uncertain outcomes require explicit resolution.

### Ownership, durability and platform boundaries

```text
Local input / ChannelAdapter
  -> verified admission + durable Inbox + shared user history
  -> AgentTaskCoordinator
  -> existing Main Agent / Skills / Tools
  -> durable final result + Outbox
  -> original connection and conversation
```

Proposed responsibilities, not new implemented classes:

| Owner | Responsibility |
| --- | --- |
| Channel adapter | Platform authentication/transport, typed events, destination-bound delivery and capability limits |
| Connection repository | Independent named connections, encrypted credentials, owner binding and revisions |
| Task repository | Transactional admission/deduplication, status, versioned checkpoints and pending delivery |
| Task coordinator | Sole interactive queue, execution ownership, priority, cooperative pause and exact cancellation |
| Existing Agent orchestrator | Model/Tool loop and safe-point participation |
| Home/Channels/task-center ViewModels | Submit actions and observe state; never own a competing Agent loop |

Inbox admission, user-history insertion and queue reservation must be atomic.
Deduplicate by connection/account identity and provider event/message identity
before enqueueing. Acknowledge provider receipt after durable acceptance, not
after inference. Feishu's documented event handler deadline is three seconds;
the implementation must stay within it without waiting for the model. Storage
failure must not return an accepted response with no recoverable work.

Commit the final result, history linkage and Outbox intent atomically. Bind
delivery to the original account/conversation, never the newest local message
or a model-selected recipient. Use provider idempotency and receipts where
available. A delivery retry sends the stored result, not the original Agent
request. An ambiguous network outcome is "delivery unknown"; do not blindly
repeat sends or claim end-to-end exactly-once execution.

Keep bounded local retention and explicit deletion semantics for Inbox,
checkpoints, history and Outbox; no message content, tokens or callback URLs in
diagnostic logs. Revocation and deletion fence late callbacks and cannot be
undone by reconnecting an old client. Enforce retention for checkpoint payloads
as well as ordinary history, and keep credentials out of Provider sharing.
Room changes require a migration, schema snapshot and preservation coverage.

Android remains the only Agent runtime. Initial adapters connect from the phone
where supported. Do not promise permanent lock-screen/background availability:
foreground-service limits, OEM process termination and platform delivery gaps
still apply. A future optional relay is outside this scope and must not silently
move persona, memory, model credentials or Agent execution off the phone.
Only one active transport owner may consume a given connection; reconnect/handoff
requires ownership fencing, not two clients racing for events.

### Delivery gates

1. Confirm each platform's supported official authentication/transport path,
   Android SDK/protocol compatibility, owner identity mapping and multi-connection
   behavior. WeChat's external OpenClaw plugin is evidence to investigate, not
   an Android adapter or a guarantee of account access.
2. Implement shared admission/history, local priority and task/source UI with
   deterministic fixtures. Resolve bounds, migrations, exclusive resources and
   existing voice behavior before enabling external execution.
3. Deliver Feishu owner-only text conversations end to end, including safe local
   interruption, resumed work and result delivery.
4. Add DingTalk and WeChat against the same contracts after real-account gates,
   without platform-specific schedulers or fabricated connected states.

Required acceptance scenarios:

- Two connections of the same platform retain separate credentials, bindings,
  receive switches and reply routes. Renaming cannot redirect pending replies.
- All accepted local/channel inputs appear once in Chat with accurate tags;
  final replies link to the correct task despite interleaved completion.
- Repeated/reconnected inbound events produce one task and one user-history
  entry. Crashes between durable admission and acknowledgement do not lose work.
- A channel document write completes before local preemption; resume does not
  perform the write twice. Pending Tool batches remain valid model transcripts.
- Local completion can change a paused task's target; resume revalidates it.
  Permissions revoked during pause prevent subsequent use.
- Browser/child/manual-handoff work never overlaps conflicting resource owners.
  UI shows non-yieldable work rather than falsely reporting it paused.
- A reply-send failure does not rerun business Tools; uncertain sends remain
  visibly uncertain. Deleted connections cannot receive late task delivery.
- Process death reports interruption without replaying side effects. Queue
  overflow, expiry, disconnect and reauthorization are explicit.
- Source tags and five navigation destinations remain usable with large text,
  accessibility services and supported localizations.
- Real-device screen-off, network-change and multi-account trials establish
  availability boundaries without claiming 24/7 Android execution.

Research references (reviewed 2026-12-05; recheck versions before implementation):

- [OpenClaw Gateway architecture](https://docs.openclaw.ai/concepts/architecture).
- [Feishu long-connection events](https://open.feishu.cn/document/server-docs/event-subscription-guide/event-subscription-configure-/request-url-configuration-case?lang=en-US).
- [DingTalk Stream mode](https://open.dingtalk.com/document/resourcedownload/Introduction-to-stream-mode)
  and [official OpenClaw connector](https://github.com/DingTalk-Real-AI/dingtalk-openclaw-connector).
- [OpenClaw WeChat integration and version-specific access limitations](https://docs.openclaw.ai/channels/wechat).
- [Android foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout).
