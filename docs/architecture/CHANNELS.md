# Messaging channels

## Scope and ownership

Channels are communication routes, independent of Skills and Tools/MCP.
Feishu, DingTalk and personal WeChat have separate adapters and support multiple
user-named connections per platform. Names are free-form display metadata, not
authorization or a fixed work/personal classification. WeChat here means iLink,
not WeCom.

All accepted local and channel messages enter the same Main Agent history.
Each request still has its own task ID, execution trajectory and immutable reply
route. Only one interactive task executes at a time. Existing Scheduled Agents
retain their separate execution ownership; this is not a global scheduler for
every background job.

`ConversationRuntime` is application-owned. ViewModels submit requests and
observe history, tasks and transport status rather than owning production Agent
Jobs. `LocalFirstQueue` arbitrates local/channel work; the existing foreground
execution host and browser runtime still own their platform resources.
`AgentOrchestrator` observes an inherited coroutine checkpoint without depending
on Android UI or channel implementations.

## Connection setup

- **Feishu:** create a self-built application with a bot, subscribe to
  `im.message.receive_v1` using long connection mode, grant the required bot
  messaging scopes and publish the application. Enter its app ID, app secret and
  the owner's `open_id`. The adapter bootstraps an authenticated protobuf
  WebSocket and replies through the official message API.
- **DingTalk:** configure a Stream robot application, enter its client ID,
  client secret and the owner's `senderStaffId`, and make the robot available to
  that owner. The adapter authenticates Stream and replies through the
  session webhook from the original event. Expired webhooks require a new
  incoming conversation; credentials alone cannot renew a captured reply route.
- **WeChat:** keep or edit the generated connection name, request the QR code and scan/confirm it
  with an eligible WeChat account. Complete verification if requested. The QR
  flow obtains the bot account, bound owner and iLink token; polling and sending
  use the official production iLink endpoint. Regional login redirects are not
  supported. Account eligibility and platform availability are external
  prerequisites, not guaranteed by Mochi.

These credentials are distinct from workspace MCP authorization. Each connection
starts with receipt disabled and requires explicit consent to sharing the Main
Agent history and its enabled capabilities. Enabling a channel never enables a
Tool, grants Android permissions or changes model configuration.

Credentials are encrypted in DataStore using Android Keystore. Reply context
(including DingTalk webhook/WeChat context tokens) is encrypted in Room and is
excluded from prompts, journals, UI and exports. Production endpoints and
transport-specific URL validation are fixed; arbitrary webhook servers cannot
be configured. The initial release admits only private messages from the
explicitly bound owner. It does not trust the first unsolicited sender.

Connection renames and receive toggles preserve authorization revision. Changes
to credentials or owner binding invalidate old work; an existing connection
cannot silently change platform/account identity. Removing a connection disables
receipt and cancels unfinished tasks before deleting its credentials. Pausing
receipt alone does not cancel already accepted work or prevent its reply.

## Admission and shared history

Room schema 12 preserves existing history and encrypted routes; migration 10-to-11
adds bounded-query indexes and confirmed/total reply-part counts, and 11-to-12
adds conversation role/date/ID and channel/role/date/ID indexes. Admission
atomically records the task and source-tagged user message. Duplicates are keyed
by immutable connection/account/conversation/message identity, not user names.
Text is limited to 20,000 characters; pending work is limited to 64 globally and
16 per connection. Queued work expires after 30 minutes. Terminal receipts are
bounded to 30 days/5,000 entries; deduplication is not an indefinite remote
exactly-once guarantee.

Chat observes pending, active and terminal user messages as well as final replies,
with platform/name source tags. Renames update display names without rewriting
the original receipt. Pending/failed requests are not recalled as completed
conversations. Successful completion atomically makes the user turn eligible for
recall, appends the final assistant text, and creates an Outbox receipt.
Recall and journals preserve source/task provenance; a display name is never a
trusted prompt instruction.

UI observes credential-free summaries: up to 64 unfinished tasks, the latest 20
channel receipts and 12 terminal failures. There is no second history store or UI polling.
Queries omit reply ciphertext, reply context and full request/reply bodies.
Execution and delivery load a full record only by task ID. Startup reads queued
summaries and pending-delivery IDs in batches of 64, not the UI history window.
Resume context reads only the latest ten completed local replies, with bounded text.
Channel Messages queries shared `agent_memories` on demand, excluding local
requests and retaining removed connections under their original names. Channel
and inclusive local-date filters are applied in SQL; each keyset page reads at
most 21 request summaries with 180-character previews and displays 20. Timestamp
plus ID provides stable ordering even when admissions share a timestamp. Details
read only the selected task's original request and final reply, plus a separate
credential-free receipt if still retained. Neither history queries nor details
load/decrypt reply routing data. Filter changes, detail switches and leaving the
page cancel obsolete subscriptions; no historical body list is held in the UI.
Chat uses expandable message-local status rather than appended notices or a
dismissed-ID store; collapsing details never mutates receipts.
Application-owned progress retains task ID, typed Agent stage and optional detail;
the header ignores progress belonging to a different active task. Card projection
runs only on summary changes; progress updates reuse the same card list and update
the current row/header separately, without scanning history or decrypting credentials.

## Local-first execution and cancellation

Local requests are FIFO ahead of waiting channel requests. New sends do not
cancel active work. A running channel task cooperatively yields at a completed
model/tool-round boundary, retaining its live coroutine, trajectory, Tool
results and serial-child state. It releases the browser turn and execution lease,
runs queued local work, reacquires resources, then continues. Diagnostics show
the paused root and children as Paused, not a second running Main Agent.
Foreground voice entry reserves local priority before acknowledgement and STT;
neither waits for a scheduling checkpoint. At a safe point, channel work pauses
while input is pending. Admission transfers priority to the queued local request.
No speech, cancellation, leaving Companion or an input failure releases the
reservation. Stale callbacks cannot release a newer interaction's reservation.
Reservations are process-local, event-driven and do not replay work.

This is not an OS snapshot and not immediate interruption of an in-flight
network or Tool call. A browser page or pending user-assistance operation blocks
yielding; queued local task details show why they are waiting. Root and serial
child rounds inherit the same checkpoint. Ordinary Tool calls in one batch finish
before the next scheduling checkpoint; a delegated child can yield between its own
rounds. Authorization is additionally rechecked before
each Tool dispatch, and at resume/final delivery.

On resume, the root trajectory receives bounded source-separated information
about intervening completed local work, with instructions not to repeat it and
to re-read affected external state. Completed Tool calls are never replayed by
the scheduler. An operation submitted to a remote service may still finish
after cancellation; cancellation is not rollback.

The task card's Stop targets the exact task, including a paused task, without
cancelling local work that currently holds the slot. Owner-scoped `/status` and
`/cancel <taskId>` controls bypass Agent execution but are still authenticated,
deduplicated and recorded. They cannot inspect or cancel another connection.

Process death marks previously running/paused work Interrupted; it does not
reconstruct execution or replay the prompt. Still-queued work may start after
restart within its original TTL. Local input-mode state is process-local.
There is no durable continuation snapshot.

## Reply delivery

Final text is persisted before remote delivery. Local results stay in Mochi;
channel results go only to the original account/conversation route. Channel
navigation/weather callbacks do not take over the local UI or speak remotely
triggered replies.

Outbox states distinguish Pending, Sending, Sent, Failed and Unknown. Final replies
are split without truncation into at most 4,096 UTF-8 bytes per part, without
splitting surrogate pairs. The original complete reply remains in Mochi.
Preparation (including route validation and Feishu authentication) precedes the
durable Sending claim immediately before the reply HTTP request is enqueued.
A failure before any part is dispatched is Failed. Any unconfirmed send after
that claim, including process death in Sending, is Unknown: the user must check
the original chat. Each acknowledged part increments a persisted count; the UI
shows confirmed/total counts for multipart replies. Feishu deduplication identifiers
include the part ordinal so identical parts are not collapsed.
No blind POST retry or Agent rerun is used to recover a reply. The runtime only
allows explicit delivery retry only for Failed with zero confirmed parts, not
Unknown. Partial delivery is still uncertain, not a reason to resend all parts
automatically. Restart retains confirmed progress and never replays Sending or
Unknown replies. Legacy Pending receipts acquire a part count before dispatch;
migration does not fabricate acknowledgements for old receipts.

## Android availability and validation

Adapters reconnect independently with bounded backoff while the app process
exists. Connected means authenticated transport readiness, not proof of correct
event subscriptions, owner ID or successful message delivery. Receive cursors
are process-local; Room receipts handle repeated events within retention.

There is no official backend, always-on gateway or 24/7 Android guarantee.
Android foreground-service restrictions can reject execution from the
background, and OEM process/network limits can stop reception. The Channels UI
states this boundary. Keep Mochi running and follow platform permissions;
do not claim battery exemptions or replay missed side effects.

Deterministic fixtures cover connection validation, adapter framing/filtering,
Room migration/deduplication/recovery, queue ordering/cancellation, checkpoints,
source tags and the queue-enabled composer. Real-account delivery, QR eligibility,
offline/reconnect behavior and OEM background endurance require separate
acceptance with authorized Feishu, DingTalk and WeChat accounts. Fixture success
does not establish those external results.
