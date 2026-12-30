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

Room schema 16 stores indexed conversation tasks with persisted interaction
policy/reply ownership, encrypted reply routes,
confirmed/total reply-part counts, message image/file references and separate
attachment/text-delivery receipts. History indexes support bounded role/date/channel
queries. Admission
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
Local follow-up events are identified in that projection by a reserved
`follow-up:` message ID. A unique one-time worker submits the receipt behind
local requests and observes it until terminal. Completion atomically saves the
answer with `REPORT_PENDING` delivery, outside Chat history and channel outboxes.
Acknowledgement matches task ID and revision before clearing that delivery flag.
Resume context reads only the latest ten completed local replies, with bounded text.
Channel Messages queries shared `agent_memories` on demand, excluding local
requests and retaining removed connections under their original names. Channel
and inclusive local-date filters are applied in SQL; each keyset page reads at
most 21 request summaries with 180-character previews and displays 20. Timestamp
plus ID provides stable ordering even when admissions share a timestamp. Details
read only the selected task's original request and final reply, plus a separate
credential-free receipt if still retained. Neither history queries nor details
load/decrypt reply routing data. Detail includes attachment cards with native
save/share and image previews, bounded to 128 selected-task rows, rather than a
second historical body cache. Filter changes, detail switches and leaving the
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

### File and image transport

Owner/account/private-chat validation precedes media download. All three
adapters accept file/image events and supported mixed text/image events into
the same native ingestion used by Chat. WeChat mixed text/image/file items
remain one task; Feishu post and DingTalk rich-text images retain their caption.
At most one image and one file are accepted per task. Unsupported items,
excess attachments, vision-disabled models, download failures and format/size
rejections produce visible failed receipts rather than silently dropping an
image and running its text. Duplicate durable receipts are checked before
downloading again. Text-only control commands retain their existing behavior;
attachment-bearing messages are not interpreted as `/status` or `/cancel`.

Files are streamed into `workspace/upload/YYYY-MM-DD/files/<uuid>`; images
use `ImageNormalizer` and the corresponding dated `images` directory, with
original filename and source provenance retained privately. SAF-only documents are imported, not
treated as arbitrary filesystem paths. Image bytes use `ModelImageAttachment`
once, with the selected model's image-input gate checked at admission and
execution. Files contribute metadata/real paths/version, not full contents,
to the Agent prompt. PDF/DOCX/XLSX remain storage-only. Upload originals are
eligible for idle monthly cleanup after 30 days for files or 60 days for images;
frozen file and image history are independent and retained. Legacy inbox paths
are not moved or removed.

Native `deliver_file` first freezes the selected content/version, outside the
model's write boundary. It defaults to a local result for Chat or the original
route for a Channel task. An exact connection ID from the parameter's available
destination list can select a different bound-owner Channel; source task/provenance remains
unchanged. A previous owner message with the current authorization revision
must supply the route context. There is no arbitrary-contact recipient API.
Context expiry is an explicit platform failure, never a fallback destination.
File delivery badges observe only the destination connection ID, original route
name/platform and typed receipt state. An indexed, single-attachment Room
projection joins the route's saved user message, not encrypted task context;
existing connection names update reactively. Local source tags remain local
when the explicit destination is a Channel. Removed/pruned route tasks do not
erase saved destination names, and receipt expiry removes only the badge.
When the destination connection ID equals the message's source connection ID,
the redundant file delivery badge is hidden; persisted receipts are unchanged.

`attachment_deliveries` separately persists source task, route task, connection
revision, frozen attachment and content version. It reuses the existing encrypted
route receipt instead of copying tokens into another table. Preparation/auth/
media upload precede an atomic Pending-to-Sending claim immediately before the
final message HTTP dispatch. The live Tool switch, owner revision and source
task cancellation state are checked at that boundary. Platform acknowledgment
marks Sent; any unconfirmed post-claim failure/cancellation becomes Unknown.
Restart changes Sending to Unknown and unclaimed Pending to Failed without
replay. A unique source/route/version prevents repeat calls from sending an
uncertain attachment again. Feishu file/image reply UUIDs use the persisted
delivery receipt ID, so independent source tasks sending identical content to
the same route are not incorrectly deduplicated by the platform. This does not
relax the durable claim or Unknown replay fence. Receipts retain at most 5,000 entries/30 days,
independently of persistent attachment history. Cards expose acknowledged,
failed and unconfirmed delivery; they do not imply human receipt.

The shared file limit is 20 MiB, subordinate to platform limits; empty outbound
files are rejected where the official service requires nonempty content.
No transfer follows redirects, blindly retries POSTs, sends platform tokens to
a CDN download URL, or logs media keys/context URLs.

### Explicit text delivery

The foreground-only, default-on `deliver_message_to_channel(text, connection_id)`
Tool is deferred behind `tool_search`, not a base Tool. It sends only an explicitly
requested message to an enabled, owner-bound channel with existing reply context.
Ordinary final replies still use the source task's immutable route; model-facing
`(from/to platform)` labels are context, not routing commands.

When `tool_search` returns either delivery Tool, its `loaded_tools` entry includes
`context.available_destinations`: objects with `connection_id`, `platform` and
`name`, assembled by the shared `ChannelDestinations` query. Names remain
original-language JSON data, never schema annotations or translation inputs.
Repeated searches refresh the directory; ordinary model rounds reuse the
unchanged English schema. No directory is injected into initial requests,
unrelated search results or system prompts. Empty directories are explicit arrays.
The directory omits private account/owner IDs and reply context; execution
revalidates current authorization.

Text is limited to 20,000 characters and split on UTF-8 boundaries by the existing
channel sender. `message_deliveries` stores a unique source-task/connection/revision/
content-hash receipt, route reference and confirmed part count, never the message
body or credentials. Dispatch checks the live Tool switch, enabled connection,
authorization and source-task lifecycle before each part. An atomic claim precedes
the first POST. Failure/cancellation after claim is Unknown; repeated same-task
calls cannot resend the same content. Recovery marks Sending as Unknown and
Pending as Failed without replay. Retention is 30 days/5,000 receipts.
Feishu text UUIDs include the delivery receipt ID so independent explicit sends
of identical text are not mistaken for retries.

| Platform | Official media path | Initial boundaries |
| --- | --- | --- |
| WeChat iLink | `getuploadurl`, AES-128-ECB/PKCS7 encrypted CDN upload, then `sendmessage` file/image item; incoming CDN bytes are decrypted before normalization/import | Fixed official API/CDN origins; file names and plaintext size preserved; raw or base64-hex AES keys accepted on input; HTML is a file, not a rendered text reply |
| Feishu | Tenant token, `im/v1/images` or `im/v1/files` multipart upload, then original-message reply with resource key; incoming message resource download | Images at most 10 MiB before native normalization; host file cap 20 MiB is below Feishu's 30 MB cap; generic `stream` supports HTML |
| DingTalk | Access token, `robot/messageFiles/download`, or `media/upload` followed by `robot/oToMessages/batchSend` to the bound owner only | File sends use `sampleFile`, not session webhooks. Within Mochi's allowlist, only PDF/DOCX/XLSX and JPEG/PNG are supported; HTML/text/WebP sends return explicit unsupported-format errors |

Protocol sources verified against official publishers:
[Tencent iLink types](https://github.com/Tencent/openclaw-weixin/blob/main/src/api/types.ts),
[upload](https://github.com/Tencent/openclaw-weixin/blob/main/src/cdn/upload.ts),
[send](https://github.com/Tencent/openclaw-weixin/blob/main/src/messaging/send.ts),
[AES-key decoding](https://github.com/Tencent/openclaw-weixin/blob/main/src/cdn/pic-decrypt.ts);
[Feishu file upload](https://open.feishu.cn/document/server-docs/im-v1/file/create),
[image upload](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/im-v1/image/create);
[DingTalk message templates](https://open.dingtalk.com/document/development/robot-message-type.md),
[media upload](https://open.dingtalk.com/document/development/upload-media-files),
[file download](https://open.dingtalk.com/document/development/download-the-file-content-of-the-robot-receiving-message.md).
Fixture success proves request framing/encryption and local receipt behavior,
not account eligibility, platform deployment permissions or real delivery.

### Text Outbox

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
