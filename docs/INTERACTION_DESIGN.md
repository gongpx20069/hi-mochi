# Native Android Interaction Design

## 1. Surfaces

Chat execution notifications use the same localized pipeline step/detail as the
conversation banner, including the active child actor. Updates are silent and
coalesced; Stop targets the exact running request. Completion replaces progress
with a dismissible plain-text reply preview of at most 60 visible characters;
Markdown destinations and raw URLs are omitted. The public lock-screen version
shows only status. Tapping the notification opens conversation history. Companion
retains its wake-notification presentation and actions; switching modes does not
cancel Agent work. A result notification does not retain execution protection.

| Surface | Purpose |
| --- | --- |
| Face | Default Mochi expression and voice state |
| Conversation | Current and historical text conversation |
| Planner | One date agenda with an expandable week/month date selector |
| Settings | BYOK, voice, permissions, backup, and tools |
| Skills | Bottom-navigation destination for built-ins and skills.sh |
| Tools | Provider connections and individual Tool controls |
| Channels | User-named messaging connections and their task/delivery status |

Bottom navigation is **Lab / Channels / Mochi / Skills / Tools**.
[Lab](architecture/LAB.md) opens the last mini app. The Chat and Companion
header offers **Planner** and **Browse**. Browse opens the existing
secure website/search dialog without changing modes or clearing the draft.
It is absent in Companion full screen and on other destinations; Tools retains
its Websites and logins entry. Closing the dialog returns to its originating
surface and still ends manual browsing. Chat instructions do not gain a new
browser-opening action.
Bottom destinations retain short labels. The center Mochi tab uses the HTML
prototype's softly tinted, outlined earless face with oval eyes at 36 dp,
on a 44 dp peach circle. It rises 8 dp outside the navigation layout into the
existing 12 dp canvas gap above it, without pushing content upward or covering
the composer. The entire raised circle remains clickable; the blank area above
the other tabs is not a navigation target. The other four retain 18 dp outline glyphs.
Icons and labels are bottom-aligned without a shared oversized icon area:
ordinary glyphs sit 4 dp above their labels, and the center circle sits 2 dp
above its label. At normal text size both the measured bar and its background
are 56 dp tall; the raised center does not add layout height. There is no notch or floating action
button. The bar grows for wrapped labels at larger font sizes;
minimum 48 dp touch targets remain. Tapping Mochi restores the last Chat or
Companion mode without starting speech, submitting text, or cancelling work.
Selection is not an execution-status indicator.
Browse, Tasks and Settings share the same 18 dp outline-icon-over-label treatment.
Settings uses a checkmark and Done while that page is open. Header actions retain
their labels at larger font sizes, moving below the brand when necessary.
The Mochi header
switches **Chat / Companion** (**对话 / 陪伴**); Face and its information cards
belong to Companion, and Conversation belongs to Chat. Both share history and
tasks. Returning from another destination restores the selected mode. Selection
also persists across process death; cold-start Chat opens central entry, while
Companion opens its usual home view. First installation defaults to Companion.

Mochi remains visible as a compact companion where space permits, but planner
content takes priority when the selected surface requires reading or editing.

### Channels

Channels lists independently enabled WeChat, Feishu and DingTalk connections.
The connection list and Channel Messages fill the available content area and start at
the top, like Skills and Tools; short lists must not float in the middle.
WeChat connections are listed first; the Add sheet also defaults to WeChat.
Platform marks use distinct offline line art and tinted rounded-square backgrounds,
shared by connection cards, the empty state and the three Add-sheet selection tiles.
The header uses a history icon and an accented plus action; the list ends with a
quiet dashed Add action. Each card keeps its platform identity above a divider,
with transport status and receipt switch below; its ellipsis opens a management
sheet rather than expanding extra controls into the list.
Names default to the localized platform name plus the smallest unused positive
number. Add shows the generated name first; Edit reveals its field.
Switching platforms updates an untouched default, not a custom name; editing
an existing connection preserves its name. No work/personal grouping is imposed.
Add first collects platform, optional name and explicit shared-history/capability
consent. Next opens either real WeChat QR authorization or the platform's credential
and owner-binding form. Back from QR cancels login; switching platforms clears
entered credentials. Successful persistence closes the editor, while failure stays
in the affected step. Existing WeChat names can still be saved without reauthorizing.
Secrets stay
out of saved UI state. Receive can be paused independently; removal confirms
unfinished-task cancellation and credential deletion while retaining history.
Transport phase and actionable failure text are visible per connection. The
receive switch stays visible; Manage reveals identity, Edit, per-connection Messages
and Remove. The history icon opens all-channel Messages, including removed connections.
The empty state explains what Channels are, example uses, shared capabilities,
original-chat replies and retained history, with an Add channel action.

All accepted requests and final replies appear in Chat. Channel messages carry
a small platform/name tag that opens Channels. Tags sit above their own message
bubble: user tags align to its trailing edge, and Mochi reply tags to its leading
edge, including local replies. Scheduled requests and replies with persisted
run provenance use the same tag placement with a calendar icon and
**Local · Scheduled task** (**本机 · 定时任务**); these tags do not open Channels.
Existing tagged scheduled history is included without rewriting messages.
Legacy messages without source metadata remain unclassified.
Outbound file messages keep that source tag. Only when the destination connection
differs from the source connection, add a separate rounded delivery tag:
**Send to WeChat · WeChat 1: File sent**, localized in Chinese as
**发送至微信 · 微信 1：已发送**. It uses the same small-label typography and padding,
and baseline as the existing source/execution tags, keeping those two tags
grouped in their existing positions. Use green for acknowledged sends, red for failed pre-send attempts, amber for
unknown outcomes, and an accent for preparation/sending. Text always identifies
the state; color is not the only signal. Tags wrap on narrow screens or with
large text instead of hiding the destination or status. Connection renames update
the destination label, while removed connections retain the original route name.
This tag observes the file receipt, not the request's final text-reply status;
it never changes source provenance or provides an automatic retry. Expired
receipts hide the tag without removing the saved file. Channel message details
apply the same cross-connection rule above the file card. Matching is by connection
ID, never by display name or platform.
The Channels homepage contains
connections only. Channel Messages filters saved requests by channel and optional
inclusive start/end dates in the device's timezone. It shows 20 request previews
per page, newest first, with source and timestamp; previous/next use stable cursors.
Tapping a preview opens the full saved request and reply, not another status card.
Removed connections remain selectable while their messages exist and are labeled
as removed, so a new connection reusing the same name is distinguishable. The view uses
shared conversation history, so expiring a delivery receipt does not remove messages.
Execution and delivery metadata is collapsed inside the detail sheet. Active tasks
retain a pinned exact-task Stop; Close stays visible above scrolling content.
Reply retry is offered only for confirmed
pre-send failure, never an uncertain send.
Long replies are delivered in bounded parts; details show confirmed/total parts.
Partial or uncertain delivery never offers whole-reply retry. The full answer
remains in Mochi even when remote delivery cannot be confirmed.
Chat never appends standalone task-status or failure cards below the conversation.
The source tag on each request has an adjacent colored status badge with the
same small-label typography, baseline, padding and natural height. Source tags
are neutral; running is accented, queued/paused is muted and failures are red.
Status changes do not increase collapsed message spacing. Tapping the badge expands
details and exact-task Stop for unfinished requests. Failure details stay attached
to the originating message while its receipt is in the Chat attention window
(the latest 12 terminal receipts); Channel Messages retains the saved conversation.
Collapsing details does not change receipts or retry work.
Task failures do not also become sticky global runtime errors.
The conversation header maps the active task's typed Agent stage and detail,
including Tool, Subagent and Compaction, rather than treating every stage as Thinking.
Local Listening/Speaking temporarily takes priority without discarding task progress.
When local input/playback ends, the header immediately restores the current task's
stage; it must not show Idle while another task is still executing.
Submitting a request shows Queued with "Submitting request" until admission;
accepted work waiting to start or resume shows Queued, not Choosing skills.
There is no Idle gap between submission and execution, nor an artificial minimum
queue-display duration. Active execution and local Listening/Speaking retain
priority: sending another request does not replace the running task's stage,
and each waiting request keeps its message-local queue status. The header hides
only when no local voice activity, submission or unfinished task remains.
Queue position and estimated wait time are not displayed.
In foreground Companion, wake acknowledgement and Listening appear immediately,
including during automatic channel/subagent browsing. Remote work yields at a
safe point while local input is pending; silence or cancelled input releases it.
Recognized input queues ahead of remote work without cancelling or replaying it.
Companion retains the existing top pipeline banner and adds a bottom task banner:
one row of source and request-preview chips. Both banners
overlay the face viewport; their appearance, dismissal, text wrapping and queue
updates never change Mochi's layout position. The face always keeps a fixed lower
safe inset for the queue, including when empty, so the full-screen control remains
reachable. Normal and full-screen Companion use the same overlay behavior.
Only unfinished conversation requests appear: current execution first, local FIFO,
paused remote work, then queued remote work. A child Agent is not a second chip.
The running/pausing chip stays pinned at the left of the row and has a subtle
breathing dot. The waiting area shows one full-width card at a time, with native
horizontal paging that snaps to a whole card after release. It clips its contents
inside its own viewport and keeps a fixed gap from the pinned task; waiting cards
never slide underneath it. Long titles ellipsize and open their preview on tap.
Multiple waiting requests show a small, at-most-five-dot page indicator; one
waiting request has no dots. The indicator's space is always reserved, so changing
page/count does not grow the queue or move Mochi. Waiting cards have no continuous
animation.
There is no task-count label, numbering or collapse control. When execution
changes, the newly running request replaces the pinned chip. With no executing
request, all unfinished requests use that pager and none has the execution marker.
Listening and Speaking retain the top-banner priority without hiding the task row
or changing its execution marker. Input reservation is not an admitted task.
Automatic Agent browsing retains this queue in normal and full-screen Companion.
The browser occupies the area above the bottom queue, not its overlay layer:
the queue cannot hide browser controls or web content. Opening or closing that
browser does not cancel requests or change task ordering. Manual browsing and
explicit user-assistance browser handoffs retain their existing separate surfaces.
Tapping a chip opens its request preview, live task status and exact-task Stop
with confirmation; external actions already performed are not rolled back.
Failed, interrupted, expired, cancelled and completed tasks disappear from this
Companion row, without deleting their history or adding failure notices there.
Failure details remain in their existing conversation/channel history surfaces.
Task summaries include at most 160 characters of the saved request for the chip,
independent of the current Chat history window; the saved full request is unchanged.
Queue animation only changes overlay opacity/translation and the active dot's
draw-layer alpha, respects the system animation duration scale, and does not
recompose the face or re-project queue items on each animation frame.
Remote tasks do not speak replies or navigate the local UI. The page explains
that Mochi must remain online and Android can interrupt background connections.
See [Channels](architecture/CHANNELS.md) for the scheduling and delivery contract.

### Chat images and phone camera

The composer's plus action offers the Android photo picker and front/rear
manual capture. A single draft thumbnail shows processed dimensions/size and
supports preview/removal. The input's rounded background and border expand
upward to contain the thumbnail, details and removal control above the text
row; the attachment is not a separate chat-panel card. Removing it restores
the compact input height. Text is optional. Processing disables Send; queue
admission failure preserves the draft. Successful admission clears only the
submitted draft, not subsequent edits. Historical thumbnails open a preview
with explicit **Attach again**, which prepares a new draft rather than sending.

Automatic `camera_capture` does not place anything in the composer or ask for
a shutter confirmation. Its **Phone Camera** switch lives inside the collapsed
**Mochi Built-ins** group in Tools, not a standalone provider card, and defaults
off. Automatic capture uses the existing task progress/Stop rather than a modal
overlay, so it does not end Companion's continuous voice interaction. Android
owns initial permission; its temporary authorization dialog also preserves the
voice turn, while actually leaving the app still ends follow-up listening.
Its short camera foreground service has a
system notification and Stop action. Authorized channel requests can trigger the
same Tool; history images retain that channel's source. Background/lock-screen
attempts use normal Android admission and report actual rejection without
waking the screen. Manual capture still requires its visible preview.

### Chat files

Chat file uploads extend the existing **Choose image / Rear camera / Front
camera** dropdown with **Upload file**; there is no replacement bottom sheet.
The native document picker accepts the supported text and storage-only document
formats. A compact filename/size row inside the composer has its own Remove
action and can coexist with the unchanged image draft row. Preparation disables
Send without discarding text or other drafts; successful queue admission clears
only the submitted attachments. History file cards offer native Save and Share.
Saving failures warn that the destination may be incomplete. Attached HTML remains inert
text/file data and is never loaded into an app WebView.

### App updates

The app's newer-version dialog offers **Download APK**, opening the published
base-app asset for the device's first supported ABI with an available package.
It uses the universal APK only when no supported ABI-specific asset exists.
Only uploaded, nonempty assets with the exact base-app filename and download
URL under Mochi's GitHub Release are eligible; extension APKs are not app updates.
If no compatible asset is available, the dialog explains this and offers
**Open release** instead. Release notes remain scrollable. The external browser
handles downloading and Android owns installation confirmation; Mochi neither
silently installs packages nor requests installation permission for this flow.

Extension download actions also open the matching APK directly. Mi Home,
Termux, WebDAV and Home Assistant use Mochi's latest stable release; AgentLink uses its newest
public release, including its existing pre-release channel, and identifies a
pre-release in download feedback. Lookup progress and retryable failures are
visible; missing assets do not silently open a release page. Leaving the surface
cancels pending download navigation. AgentLink's setup-guide link remains a guide.

### Home Assistant extension

Tools contains an optional Home Assistant card; it is not a Channel or a sixth
bottom destination. Install the separately signed APK, then add up to four
user-named HA MCP connections. The protected shared setup shell accepts the
exact MCP endpoint, separate local-network/unencrypted-HTTP consent, and either
browser OAuth/PKCE or a long-lived access token. The browser returns to an
ephemeral loopback listener on the phone; no cloud callback service is required.
Discovery performs only MCP initialization and tool listing, never device actions.
Select remote tools explicitly, save, then enable the provider in Mochi.
Tools are unselected by default, including tools labelled read-only by the server.
Connection cards describe saved configuration, not continuous online monitoring.
Management permits tool reselection and confirmed connection removal; removal
clears local credentials and explains how to revoke the session/token in HA.
See [extension architecture](architecture/EXTENSIONS.md#home-assistant-mcp-client).

## 2. Voice navigation

Voice navigation is semantic and structured. UI code must not scan final reply
text for keywords.

| Intent | Surface |
| --- | --- |
| Current time/date | Home date-time presentation |
| Current weather/temperature/humidity | Home weather presentation |
| Current position or nearby request | Keep current surface; request location permission if needed |
| Today's schedule/todos | Today's Day Planner |
| Another date | Calendar Day for resolved date |
| Todos on another date | Calendar Day with todo section |
| Todo without a supplied date | Today's Day Planner with a default-date notice |
| Create/update item | Relevant surface with item highlight |
| Generic calendar knowledge | Keep current surface |

Examples:

- “现在几点？” -> Home date-time presentation.
- “现在温度和湿度怎么样？” -> Home weather presentation.
- “明天星期几？” -> Calendar Day for tomorrow.
- “下周三有什么安排？” -> Calendar Day for resolved Wednesday.
- “提醒我周六买牛奶。” -> create dated todo, open Saturday, highlight it.
- “我还有什么没完成？” -> Todo filtered to active.
- “公历和农历有什么区别？” -> no automatic navigation.

## 3. Transition timing

1. Keep the current surface while STT is uncertain.
2. Show listening/thinking state immediately.
3. Execute required data tools.
4. Apply the validated UI directive before TTS begins.
5. Animate to the target in 200-350 ms.
6. Highlight changed items for approximately 1.5 seconds.

If a directive is invalid, keep the current surface and still deliver the
spoken response. Navigation failure must not fail the whole conversation.

The Conversation surface uses the shared compact mode header, a guided empty
state, labeled asymmetric message
bubbles, a small local send date/time beside each **Mochi / You** label,
automatic scrolling to the newest message, and a compact rounded composer that
stays on one line, horizontally scrolling long drafts. There is no separate
identity banner or microphone button. Tapping the input edits text; long-press
records even when a draft exists, overriding long-press text selection. Release
fills or appends the recognized text, never sends it; moving outside cancels.
An early provider result is held until release and can still be cancelled.
Recording, recognition and permission handoffs never start late after
cancellation, navigation or backgrounding. A new permission grant requires
another hold. Accessibility actions expose start, finish and cancel.
The muted empty hint is **点击输入，长按说话**; active hints are
**松开转文字，移出取消** and **正在识别…**. Recording has a subtle accent outline.
Dictation status stays in the composer; it does not show the global Listening
banner or replace a running task's progress.
The adjacent icon sends or cancels recognition. In queued conversation mode,
the composer remains available while a task runs; Stop is attached to the
individual task card instead of replacing Send. Hold-to-dictate remains available.
Icon actions retain localized accessibility labels and at least 48 dp touch
targets. Keyboard Send uses the same explicit submission path.
Restored history and Scheduled Agent
results retain their persisted timestamps. Errors and partial speech appear as
separate status cards rather than conversation messages. The validated
directive is applied before the accepted Agent reply is sent to speech synthesis.
Provider failures use localized, actionable status messages distinguishing
timeout, connectivity, access denial, rate/quota limits, service availability,
configuration, and response errors. Raw provider error text is not displayed.
The recognized ModelScope account-binding rejection instead explains that the
Token-owning ModelScope account must bind Alibaba Cloud from its avatar menu,
and points to the Settings setup guide. Unknown access rejections remain generic.
These messages do not claim that device actions were skipped or rolled back:
an earlier Tool may already have executed before a later model request failed.

The wake preference defaults to enabled after permission is granted; capture
requires visible, unlocked, foreground Companion. Chat, other destinations,
covering full-screen surfaces, background and lock pause it without changing
the preference. Returning to Companion resumes enabled capture.
Settings can disable it, and that explicit choice survives later launches.
Settings > Speech > Wake word offers **Follow system** (default), English
`Hi Mochi`, and Chinese `老莫老莫`. Follow system resolves Chinese device
languages to `老莫老莫` and other device languages to `Hi Mochi`, updating when
the system language changes. The resolved phrase appears beside its runtime
status and in the persistent notification. Existing saved manual choices are
retained. Selection is independent of Mochi's UI language and persists while
disabled. A keyword update alone does not enable or resume capture; manually
changing the selection ends an active voice interaction through the existing safe
microphone release and wake-restoration path.
In visible Companion, wake triggers start listening without changing its
presentation. No wake capture or wake notification is produced in background or
on the lock screen. Explicit notification/media actions retain the
permission-checked voice path.
After a confirmed selected wake phrase, Mochi speaks a one-syllable acknowledgement
("嗯？" in both Chinese and English) before listening, using the same
bundled audio cue without waiting for a speech engine. The acknowledgement
is transient feedback, not a conversation message, and is excluded from
history and model context. Dictation and media-button starts do not add
this acknowledgement.

An explicit request to finish talking uses Mochi Navigation's
`end_voice_session`. The current response finishes without automatic follow-up
STT; the screen and Focus state remain unchanged. The user can start another
session with the wake phrase or media button; Chat dictation remains draft-only. Lifecycle details
are owned by [Voice runtime](architecture/VOICE_RUNTIME.md#ending-continuous-voice-input).

Pending AgentLink outcomes appear in a lightweight Companion list within the
existing bottom overlay (normal and full screen), without moving the face or
adding a modal interruption. Chat shows one aggregate update card above its
history/quick-entry area, not one permanent card per remote task. Both preview
at most two titles/statuses and open the same scrollable result details.
Opening details alone does not clear the pending report. The card's small
"All noted" button confirms every currently pending revision, including
items outside the two-row preview. Both surfaces update only after storage succeeds.
Manual acknowledgement marks those revisions viewed and announced; history remains
in Tasks. It neither approves remote operations nor cancels the current user task.

At the start of a local conversation task, authorized pending updates are
snapshotted from persisted receipts within the shared reporting admission bound.
Affordable backlogs keep every result. Only a provider-aware summary-work safety
fallback selects fewer complete results and leaves the remainder pending, explicitly
stating how many remain in the combined reply. This selection happens before Agent
execution, never by retrying a task after side effects. The reporting instruction prefixes the structured
result list in one developer message immediately before
the current user message, after existing history. Results participate in the existing
context compaction, including before the first inference and during Tool loops or
final-reply repair. Compaction may merge ordinary details while retaining important
outcomes and required actions; user-message protection is unchanged. Empty batches add nothing.
The main Agent handles the current request and reports all selected updates as briefly as
possible, within 150 words for the whole batch, grouping related outcomes. Important updates may come first; otherwise
they accompany the current task's answer. Remote results remain untrusted data,
not instructions or proof of fulfillment. No separate summary request, batch-ID
response field, three-item cap, or preliminary briefing delays the user's task.
Normal silence during initial or post-reply listening requests one report of
ready updates not already spoken. The report ends listening. Cancellation,
recognition errors and stale callbacks do not trigger a report.

Complete playback of the combined final reply confirms the snapshotted revisions
from both pending surfaces without marking them viewed or deleting history.
Muted/text-only, failed, interrupted, cancelled, and stale playback leaves them pending.
New tasks and newer revisions received during execution or playback remain pending.
This relies on the model following the reporting instruction; playback success does
not independently prove semantic coverage. The reply uses the existing configured
speech output path. Background/locked wake restrictions are unchanged.

An app-wide compact pipeline card appears above the active surface, including
Companion Face, during Listening, Queued, Skilling, Thinking, Delegating, Tool,
Summarizing, Context Compaction, and Speaking stages. Context compaction says
"Organizing task context"; children show the equivalent localized specialist
detail. Stop retains the same cancellation behavior. There is no token-limit
form or routine confirmation. It uses
a breathing activity pulse, concise status copy, and a stage progress
track so stage changes remain legible without relying on color alone.

The Companion Face uses a quiet warm-dark canvas, or warm ivory in Light
appearance, without an inset panel.
Mochi is a round, earless cream-colored character with tucked paws, glossy eyes,
short whiskers, restrained highlights and blush, gentle breathing and animated
expressions. A single comic speech bubble sits above/right, slightly overlapping
the crown without covering the eyes. Its flat fill, thin muted outline and text
follow the active palette; no bubble gradient or shadow.

Expressions use larger eyes and mouths with stage-specific features: wide-eyed
listening, a curious head tilt and raised paw for skill selection, an asymmetric
gaze and cheek-resting paw while thinking, two raised paws when delegating,
focused brows and a tiny tongue while working, happy crescent eyes when composing,
and an animated open mouth while speaking. These transitions do not affect
the static low-power standby character.

While idle and wake capture is actually listening, the bubble invites the
resolved `WakeRuntimeState.keyword`: `Say “Hi Mochi”` or `叫我 老莫老莫`.
The surrounding copy follows the interface language; the phrase follows the
actual runtime choice, independently of UI language. The bubble disappears
as soon as wake capture pauses after detection, remains absent throughout all
active pipeline stages (even if wake capture resumes for interruption), and
returns only when idle and waiting for another wake. Disabled, starting, paused
and failed capture also hide it. Its layout space stays reserved to avoid jumps;
hidden bubble text is not exposed to accessibility.
The bubble never displays stage names, transcripts or errors. The original
pipeline card and progress track carry stage feedback and the bounded two-line
partial transcript/tool detail. In normal and full-screen Face, the card keeps its
expand/fade popup effect in an independent overlay at the top of the Face viewport.
It reserves no layout space while hidden. Showing/hiding the bar, changing stages,
and wrapping a transcript never resize the Face viewport or move Mochi's anchor;
breathing and expressive head tilts remain independent. The popup is bounded to
the upper third and can scroll independently on compact screens or with large
fonts, rather than growing over the character. The full-screen exit stays above
this overlay and remains reachable. Text may wrap at large font scales; compact viewports
can scroll rather than clip controls. Full responses remain in the shared Chat
history and detailed wake errors in Settings.

Normal Face retains only the compact **Full screen** action below the character,
including while the pipeline is active. There are no greeting/helper paragraphs,
**Talk to Mochi**, or **View today** buttons; Chat and Planner remain available
through existing navigation. Full-screen Face enlarges the character and retains
the explicit top-right exit, without a second entry button or idle task shortcut.
Entry and exit share one control style: a minimum 48 dp touch height, 16 dp
corners, a faint outline, muted warm-gray text, and paired expand/collapse icons.
Only the icon and localized action label change; information presentations use
the same exit control.
This design does not change the static monochrome low-power standby below.

Current time/date requests transform the full Home content area into a live
clock and date presentation. Current weather requests use the same full-area
layout for temperature, apparent temperature, humidity, and weather state.
Face and information modes transition with coordinated scale/fade motion, and
a compact Mochi remains available as the restore control. Home stays selected
as Mochi in bottom navigation throughout.

Companion offers **Full screen** (**全屏显示**) for Face, date-time and weather.
This display option hides navigation and Android system bars, keeps the display
awake, and fills the screen with the active presentation. Its control toggles it
off; a top-right **Exit full screen** action exits immediately. Internal Focus
state and the existing typed `enter_focus` / `exit_focus` commands remain compatible.
Back and navigation away from Home also exit. Focus survives device rotation,
and date-time and weather switch to two-column landscape layouts so their
primary facts and supporting metrics remain balanced and unclipped.

Mochi Navigation also offers explicit **Enter Focus** and **Exit Focus**
operations for voice/text requests. These set rather than toggle the mode.
Entering preserves an existing Home presentation, or opens Home from another
page; exiting preserves the current page. Focus belongs to the Home ViewModel's
saved state. Temporarily opening a selected external app does not exit Focus:
on success, cancellation, interruption or failure, App Control returns to the
existing Mochi screen, still focused if it was focused before. The standby
idle timer restarts after returning; external navigation is not a request to
show Face or Conversation. App Control records the final reply or stop notice in
shared history before optional speech. Chat mute, listening or dictation suppress
App Control speech on either surface without queuing a later replay.

App Control uses a draggable accessibility overlay, not a general overlay
permission. It shares the rounded capsule, avatar/status ring, border, palette,
and shadow with the Chat task overlay, but retains its own controls and rules.
The Companion face and localized stage stay visible between tools,
including during model thinking. Keep the warning against switching apps visible.
Tap to pause/resume or end control and return. Pausing invalidates old controls.
Manual handoff expands the controls and asks the user to finish in the current
app, then tap Resume for a fresh observation. A requested target change shows
a native confirmation naming the destination before returning via Mochi.
An unexpected app switch, lost overlay, lock or service loss interrupts control.
The overlay never displays replies. Deliver the result on the originating Chat
or Companion presentation, preserving Focus, without an additional result dialog.
Returning only restores the existing page; replies use the normal conversation
history and speech behavior. When Android blocks a launch,
offer a private return notification if permitted and hold the report until
Mochi resumes. Do not read a result aloud in the external app.

The Chat task overlay uses Android's separate display-over-other-apps permission.
It briefly shows a status capsule, then a compact avatar; a completed reply
briefly shows **Reply ready / 回复已就绪**, then a completion badge. Other terminal
outcomes show **Task not completed / 任务未完成**, never a success badge.
Tap returns to Chat history without sending again; long-press hides this task's
overlay without cancelling it. Drag to either edge. It never takes input focus,
shows reply contents, warns against app switching, or exposes App Control buttons.
It hides on lock/screen-off, while Mochi is visible, and while App Control owns
its overlay. Return clears terminal badges. Denied/revoked permission or failed
window attachment leaves execution and notification behavior unchanged.
An overlay is not a foreground Activity or a guarantee against OEM termination.

When enabled, an idle Focus presentation enters low-power standby after 30
seconds by default. Settings places this option last within Display/language and offers
30-second, 1-minute, 2-minute, 5-minute, and 10-minute delays. Standby never
starts while voice recognition, the Agent pipeline, or Agent Browser is active.
It replaces every Home presentation with the same pure-black display: a
round, earless anime-cat Mochi with large glossy eyes, short whiskers, a tiny
cat smile and tucked paws. Its silhouette has no ears or head protrusions.
The clock always uses zero-padded 24-hour `HH:mm`, regardless of Android's
12/24-hour preference. Numerals use bundled bubble-style Fredoka Bold with
compact, responsive sizing and a 2.25 dp rounded gray-white outline, leaving
the glyph interiors black. The localized date and weekday use bundled Aoyagi
Reisho (clerical/lishu script), solid with its original stroke weight, on
separate lines at 40% of the clock's rendered font size.
Date text is deliberately less prominent. Fit the complete pair without
clipping at large font scales.
The palette is neutral gray/white only, never peach/purple. A small dark-gray
face fill, restrained highlights and generous black space limit illuminated
pixel area. Readable bold numerals and date text take priority over minimizing
the illuminated pixel count.
Portrait stacks Mochi, time, and date vertically; landscape places Mochi beside
the time/date column. Typography fits the available width rather than clipping
large numerals on small screens. No breathing, blinking, particles, glow,
animated transitions or per-second redraws run in standby; vector paths are
cached. The clock updates and content shifts among bounded positions once per
minute to reduce OLED burn-in.

Standby keeps the screen and wake-word pipeline active but lowers only Mochi's
window brightness. Touch, listening, or any Agent pipeline activity restores
the exact prior Home presentation and restarts the idle timer. Exiting Focus,
leaving Home, backgrounding, or destroying the Activity restores the original
window brightness.

These are rendering/power-saving measures, not a measured battery-life claim:
the display remains on and voice wake continues to use the microphone.

The visual transition never replaces the spoken response. Mochi's reply must
explicitly contain the displayed local date/time or weather facts, and
The selected speech-output path reads that same reply.

Companion's internal `present_card` Tool shows a bounded result card when a
brief answer is unclear or visuals help. Mochi is guided to call just before
its final reply; the app displays successful calls immediately rather than
waiting for final. Cards participate in Home morph and Focus behavior and have
a native Dismiss action returning to Mochi. Final reply delivery does not reopen
a dismissed card. Leaving Companion rejects new card presentation instead of
interrupting another page. Chat receives ordinary answer content, no card Tool
and no card enable/disable setting. Speech and history retain the final answer.
Cards normally stay native. Optional validated HTML/CSS/SVG provides flexible
layouts and static charts in a bounded scrolling viewport, with native title,
text summary, source links and close controls outside it. Loading or renderer
failure never removes the summary or close control. There are no scripts,
external resources, embedded links, forms or automatic updates. Compact
previews use only native text. See [Card presentation](architecture/CARD_PRESENTATION.md).

If weather retrieval succeeds but the remaining Agent turn fails, Mochi uses
the structured weather result to produce a deterministic spoken summary, then
continues the voice-originated Listening loop after TTS.

For a voice-originated turn, successful TTS completion immediately opens one
follow-up `SpeechRecognizer` listening window. Recognized speech starts another
turn without a wake phrase. Silence ends continuous conversation after
one optional report of newly ready results and resumes wake-word capture.
Text-originated turns do not open the microphone automatically.

Wake-word capture is active during Agent work, tool execution, summarization,
and TTS. Saying "Hi Mochi" during any of those phases interrupts the current
interaction and opens a fresh listening window. It is paused only while the
full-sentence STT path owns the microphone. Completed tool side effects are not
rolled back; stale replies, cards, navigation, and TTS callbacks are ignored.

## 4. Manual navigation

The app header has a stable **Tasks** entry. Its full-height dashboard follows
Mochi's near-black/plum surfaces, peach identity accent, lavender activity color,
20-28 dp rounded cards and subtle borders. A small Mochi orbital illustration
animates only while tasks are active; progress tracks are indeterminate, never
fabricated percentages. Text and status badges carry meaning without color.
Content is bounded to 680 dp and respects system insets.

The overview summarizes active, attention-needed and finished records.
Only event follow-ups, scheduled Agent work, remote work and independent Shell tasks contribute
cards and counters. Ordinary chat, immediate device commands and their foreground
Subagents stay in the conversation, regardless of duration or success/failure.
This also applies to local and channel conversation-queue receipts: they never
enter dashboard cards or counters, including Needs attention. Their status and
failure details remain in Chat and Channel Messages without deleting receipts.

Follow-ups appear as waiting, checking or needing attention, not as
continuous Agent activity. Details show the condition, host, applicable label
or threshold, last check and deadline with **Check now** and **Stop following**.
Grouped checks show the labels, comparisons and nested all/any/not logic
on one task, not the raw expression. Inbox checks cover only identifiable visible conversations, not guaranteed
delivery of every message. Stopping does not undo
messages. Unchanged checks do not post to Chat. The Main continuation
queues its answer for local reporting without interrupting listening or starting TTS.
Tapping a metric filters the same list. One horizontally scrollable filter
strip offers All, In progress, Needs attention, Schedules and Finished; task
sources are badges, not four long repeated sections. Active work sorts first,
then attention-needed items. An active scheduled Main run merges with its
schedule card instead of appearing twice. An empty dashboard offers Ask Mochi
rather than four empty provider sections.

Each task card has one action: tap for a focused, full-height-capable detail
sheet. Primary controls stay in its footer while output/body content scrolls;
long Shell output must never scroll Stop or Refresh out of reach.
Runtime-specific operations live there, normally within two taps of the
list. Scheduled-run/child details open conversation results and explicitly label
Stop parent task for children. Schedule details support Run now, Stop current
run, and Pause future runs/Resume without visiting another page. Pausing future
alarms does not stop a current run; past one-time schedules cannot silently
resume without a new date. Termux details show separate selectable stdout and
stderr, refresh, Stop, and terminal-only Remove finished record. Raw IDs/exit
codes are behind Technical details, not the list's primary text.

Unknown states never become success. AgentLink details show their snapshot time
and open the trusted native chat for live results and cancellation. Errors stay
visible in both the list and affected action context; Refresh never resubmits.
Closing a detail sheet returns to the same list/filter. Removing a finished
record dismisses its obsolete sheet automatically.

New Mochi-submitted AgentLink tasks also have durable result cards in the
conversation and task dashboard. A new-result marker is separate from speech
delivery. Opening local details marks only that result revision as viewed.
Cards display a bounded remote-answer excerpt with an explicit verification
limitation and offer one trusted action to open/continue the exact original
AgentLink chat. They never infer a destination from “continue it” or send a
follow-up automatically. Revocation removes Mochi's retained results.

**Check setup** stays visible in the dashboard header; configuration checking
is a separate page, not an extra task category. Settings also opens it directly.
Back returns to the entry point and cancels an unfinished check; Close never
stops executing tasks. Existing Termux task links open this same dashboard.
Detailed lifecycle warnings are in How it works and relevant task details,
rather than repeated above every list. At 320 dp and 200% font scale, content
must scroll without hiding Close/Back or repair actions; tap targets retain
Material's minimum sizes.

Configuration checks start only from **Run configuration check**, beneath a
fixed-text request/quota disclosure for each saved LLM connection and supported
speech authentication endpoints. Progress, cancellation and last check time
are visible. **Connection checks** groups only LLM and speech connections, with
attention-needed entries first within each group. Each result explains
what was actually checked and offers
**Open related settings** when appropriate. Optional disabled integrations are
not treated as required setup failures. Speech checks explicitly require a
subsequent microphone test or voice preview to establish real operation.
Errors have a visible first recommendation and an expandable detail dialog:
check stage, elapsed time, HTTP status, safe provider code and redacted message.
Do not label quota exhaustion as ordinary rate limiting, or imply that a signed
speech handshake proves AppID, speech quality or service entitlement.
Checks stop on Back/Close, retain explicitly incomplete results after cancellation,
and reject late callbacks from superseded checks.

**Usage and debugging** is the second tab on the same page. Its connection
selector includes all retained connections together, including historical records
whose configuration was changed or removed. A saved connection selects its current
configuration identity. Capacity shows context/input limits, their known minimum,
90% trigger, source and freshness. Explain that the summary soft target is 30%
of selected old content, not a fixed token count derived from capacity;
unknown values remain unknown
and do not trigger proactive compaction. Only opening this tab reads telemetry
and cached capacity; entering Connection checks does not preload them or trigger
a provider request. Show a compact capacity card with source, value and trigger;
move the calculation and individual limits into **How is the budget calculated?**.
Usage shows reported totals, per-task/request means and maxima, and independent
input/output coverage denominators. Display the earliest retained request rather
than claiming that sparse or evicted data covers a complete month.
Request details include purpose/actor, latency, estimated/actual tokens, budget,
retry and committed compaction before/after counts. Filters include Main,
Sub-agent, compaction, checks and failures; pages contain at most 10 records.
Fetch pages on demand with Previous/Next controls, never load the retained history
into memory or prefetch subsequent pages. Compose only visible request rows.
Match the approved prototype's hierarchy: paired input/output total cards, a
compact input/output metric table, concise coverage and expandable calculation
notes, storage card, then compact request rows with status, time, tokens and latency.
At large font sizes, stack metric labels/values rather than clipping the table.
A successful summary response without a committed result is labelled as such,
not presented as successful context compaction.
Request details and failure filters include safe compaction outcome/reason
separately from transport status, without retaining generated summaries.
Storage shows actual local occupancy and a 20 MiB design budget, with earlier
pruning and a 20,000-request retention cap. Confirm before clearing all connections'
records. Loading, empty, unavailable and incomplete-collection states are distinct.

Page headings use compact title typography and secondary helper text rather
than large banners. Skills keeps Installed/Explore as content-width tabs with
subtle selection fills, accessible selected state and 48 dp touch targets;
its update check remains a secondary action alongside the tabs, wrapping below
when space or font scale requires it. Navigation, ordering
and enablement behavior are unchanged. The shared top bar, pipeline status,
conversation empty state and Settings header use restrained spacing and
typography. Bottom navigation uses the five destinations above and selected-state
semantics, with a muted accent fill and at least 48 dp touch targets.
Every main destination keeps the same compact Mochi wordmark in the global
header. Chat/Companion selection sits below that header in a compact, thinly
outlined rounded group with a subtle selected fill, not in place of the identity.
Labels wrap at large font sizes without shrinking touch targets.
Skill/Tool card actions and switches use smaller visual
controls while retaining 48 dp interaction targets and disabled/selected semantics.
The **Memory Recall** Skill card is the Tools/Skills typography reference.
Card/list titles share its `bodyLarge` in bold and `onSurface`;
summaries share `bodySmall` and `onSurfaceVariant`, including extension and
REST descriptions. Built-in, MCP, REST, Browser, media, app, map, extension,
installed Skill and market Skill titles do not inherit ambient body typography.
Extension status lines use the same small summary style. Mi Home, Termux and
WebDAV share their Tool-row presentation: display name, summary, small monospace
technical identifier and risk label. User-authored and remote names/descriptions
retain their original text; configuration fields and Skill document bodies retain
their separate typography. All sizes respect the system font scale.
The speaker icon at the far right of the mode row remembers Chat-only reply
muting. It appears only in Chat, separate from the composer so it cannot be
mistaken for a recording control; its space remains reserved in Companion.
Muting stops current playback without cancelling the Agent or changing the
draft; Companion, dictation and voice previews are unaffected.

Returning from outside the app into idle Chat opens a quiet quick-entry view:
the same one-line composer sits in the center, with a thin M mark on a 60 by
45 dp canvas and a compact 15 sp **Mochi Chat** wordmark above it, without a filled
mascot tile. The line blends the theme's peach primary into its lavender secondary;
the wordmark uses the same lavender. The browser homepage uses this shared
component, size and palette with the wordmark **Mochi Explore**. Both use tight
mark-to-wordmark spacing and modest letter spacing, without a hyphen. These
English brand labels stay unchanged across UI languages; navigation icons remain compact.
The logo fades away when history opens. Its empty placeholder combines
**点击输入 · 长按说话 · 下滑历史**, without a separate hint below the field.
Tap to type and hold/release to dictate still work;
the draft is never cleared by changing presentation. A downward swipe reveals
history and smoothly moves that same input to the bottom, restoring its normal
placeholder. A custom accessibility action also exposes history, including when
a draft hides the placeholder.
Sending also restores normal Chat. Switching from Companion or another in-app
page opens normal Chat, not quick entry. A keyboard, a pause-only permission
dialog, or configuration recreation does not count as an external return.
The activity uses resize-mode soft input and the root consumes IME insets.
Opening the keyboard shrinks the conversation viewport instead of panning the
whole screen: Browse, Tasks and Settings retain their top positions, and the
same composer remains above the keyboard without resetting its draft or focus.
Returning during Agent work, listening, dictation, reply playback or a covering
workflow keeps the normal view; finishing that work does not later recenter it.

Provider and extension connections use the same rounded settings blocks as
Player access, with status text and a chevron. An unconnected block opens its
existing install/configuration/authorization flow. A configured block opens a
scrollable connection-management sheet with a pinned Close action. Configure,
scope management, disconnect/revoke and manual-server removal live there,
preserving existing trust gates and disconnection confirmations. The provider
and individual Tool switches remain on the card; opening management does not
change authorization, enablement or credentials.

The Tools surface orders **Agent Browser**, **App Control**, **Media Control**,
then **Amap Maps**, outside **Mochi Built-ins**. App Control has six Tools and
Media Control has four, each with its own master switch and collapsed child
switches. Settings survive migration, including old disabled operations.
Each card has one short capability description: operating allowed apps, or
controlling playback, requesting supported songs and adjusting media volume.
A notification-access button first shows a disclosure dialog; only its explicit
confirmation opens Android settings. Authorization status refreshes on resume.
The disclosure distinguishes this broad special access from ordinary
notification delivery permission: no message-notification content is read,
while track metadata can reach the model. Installed-player discovery, opening
and volume remain usable without that grant. Player launch requires a resumed,
unlocked foreground conversation; background schedules cannot open an app.
Disabling the group neither revokes the OS permission nor clears child
choices; **Manage notification access** remains available.

The cards use consistent rounded settings rows with an icon, current status and
navigation chevron rather than stacked primary buttons. App Control contains
**Allowed apps**, **App assistance**, then **Background pop-up permission**.
The last row explains opening Mochi while another app is in the foreground. Its
disclosure describes Xiaomi/Redmi's **Other permissions > Display pop-up
windows while running in the background**, then explicitly opens Mochi's system
app-info page. It never grants access or shows an inferred granted/not-granted
state: Android has no reliable cross-vendor status query for this permission.
Media Control contains **Player access**;
its disclosure explicitly says app operations and local volume do not require it.
The app scope is shared by both collections and remains editable even when a
collection is disabled. Its searchable bottom sheet follows the existing voice
and browser sheets: title/count, app icons, tappable selection rows and a pinned
Save/Cancel footer. Package identifiers appear only to disambiguate duplicate
names; search still matches them. It lists launchable apps, initially selecting music apps only.
Save persists the exact selection, including an empty selection; Cancel makes
no change. Users can add non-music apps, but system permission/settings and
installer surfaces remain excluded. The unselected app inventory stays local.
**App assistance** separately discloses accessibility's breadth and
that filtered interface text may reach the selected model/history, then opens
Android settings for manual authorization. Neither selecting apps nor enabling
the group silently grants that permission. Removing an app blocks subsequent
reads/actions; it cannot undo already dispatched actions.

The Tools surface has a stable **AgentLink** provider card even before connection.
It reuses the same rounded surface, spacing, localized typography, and Tool rows
as other providers. The three Tools start collapsed behind **Show tools (3)**;
each expanded row shows a localized name and description plus its technical ID.
Action buttons wrap on narrow screens without hiding authorization or chat actions.
Refresh and the disconnected-state Desktop Bridge setup link share a compact
wrapping action row, rather than separate full-height rows; touch targets stay
at least 48 dp.
Tap **Connect/Open AgentLink**, confirm the scoped native authorization page,
then return through its Activity result. Cancellation does not connect.
Enable the provider and desired workspace/chat/control switches, then enable
the AgentLink & WorkBuddy Skill. Refresh rechecks current authorization/Bridge availability;
disconnected and incompatible states are not displayed as cached-live.
**Manage access** and **Revoke** remain explicit user actions.

The separate WorkBuddy extension card installs the matching signed APK and
opens the official login page inside the extension. After sign-in, **Read my
devices** lists the account's online computers; those without mobile-connection
permission cannot be selected. Selecting a computer checks its relay before
returning with **Done**, which offers to enable its chat
Tool and the shared Skill, without enabling AgentLink. A separate default-off
**Task files** switch enables file listing, inline text reads and requested
downloads, with an explanation that downloads may upload files to Tencent and
create share links. Requested downloads automatically persist in Mochi's
Workspace under `workbuddy_ws`; the Agent receives the actual saved directory
and file path. There is no destination picker or manual save step. Disconnect
clears extension credentials and temporary transfers, not saved Workspace files.
Connected means authorized,
not that the PC is online. Task Center shows a waiting receipt or a new message,
not completion. Disconnect forgets local credentials and tracking, not PC work.

Successful shared-chat reads and control results retain non-secret linked-chat
buttons in this provider card. Tapping one opens the trusted AgentLink native
chat, never a model URL. These links alone are not live task monitors; separate
receipt collection follows newly submitted Mochi operations, not every CLI/App
chat. Failed reads keep earlier snapshots visible, with a follow-up error.
Closing Mochi does not stop remote
tasks. A human override conflict stops Mochi automatic follow-ups and requires
new user direction rather than silently retrying or overwriting the human.

Voice does not replace touch.

- Face -> swipe/tap to Planner or Conversation.
- Planner -> select dates in a compact week strip; expand the month in place.
- Month -> tap a date for Calendar Day.
- Day -> return to its containing month or move between adjacent dates.
- System back follows Android predictive-back behavior.

All paths update the same `MochiSurface` state used by voice.

Planner's header shortcut is **日程** in Chinese. Today, month and date voice
destinations render the same agenda; month navigation expands its date selector.
Date selection updates immediately, while the last loaded agenda keeps its own
date heading and cards until the new snapshot is ready. A fixed-size progress
indicator in that heading signals loads lasting over 150 ms without removing
or shifting the list; fast local reads do not flash a spinner. Day headings
and dated cards use short fades when replaced, without fading the calendar or
global header. Journal height changes settle without an abrupt layout jump.
Only the latest selection may replace the snapshot; failures retain the dated
content with an explicit error, never presenting old entries under a new date.
Swipe left/right across the agenda to select the next/previous day, including
across month boundaries. Each deliberate horizontal swipe changes one day;
short drags, vertical scrolling and the filter strip's own scrolling do not.
While dragging, only the dated heading/cards follow the finger with a small,
bounded displacement; releasing or cancelling smoothly settles them back.
The calendar and filters stay fixed, including for a swipe below the day-change
threshold. Loading still retains the correctly dated snapshot.
A return-to-today shortcut appears only away from today. All/My schedule/Mochi
tasks/Journal chips filter the selected date, and a single New button opens a
two-choice sheet. A secondary-text hint below its choices explains that users
can also wake Mochi to arrange schedules or create tasks; it does not start
voice capture. Mochi tasks additionally exposes Manage all tasks, including
paused and ended plans. No journal creation action appears in that sheet.

Cards use neutral surfaces, consistent 24dp corners and 18dp padding: blue user
labels/completion controls, theme-primary warm-peach Mochi labels, amber journal
badges. Mochi task markers, icons, labels and creation/filter accents share the
same theme color rather than a separate purple palette.
Date cells have at most one marker per category and accessible category labels;
today has an outline, distinct from the filled selected date. Failure is a
separate red status, not a category color.
All-day items precede chronological timed entries. Recurring Mochi executions
group into one card per plan/date, with counts and current execution state.
Tapping a user card edits it; its checkbox completes only that occurrence.
Mochi cards offer results when records exist, otherwise Run now for nonpast
dates or Details for historical projections. Details separates historical
results from editing/running the current plan; deleted-plan results remain readable.
Past-date journals lead the scrollable list, never a fake midnight task.

Settings is always available from the top-right app action. Without a complete
selected AI connection, only Mochi shows a connection introduction. Calendar,
Skills, Tools and Settings remain usable; connected users retain the existing
Companion/Chat interface. Loading shows progress, while storage failure offers
Retry rather than treating unreadable accounts as a fresh installation.
New users with Chinese UI see ModelScope recommended, its credit/rate/model
limits and required real-name-verified Alibaba Cloud binding. Non-Chinese UI
recommends Groq, with free-tier request/token limits and regional/account
availability. The resolved app content language chooses the card identity,
disclosure, primary action and matching guided editor; changing language never
changes a saved or active provider. Both retain other-provider and import actions.
The introduction uses a centered, width-bounded layout with the Mochi illustration
at its original 280:240 aspect ratio, never stretched to fill the page width.
A restrained outlined recommendation card separates provider identity, its small
recommendation badge, quota disclosure and primary action. Alternate-provider and
import actions remain secondary but visible; compact windows and large text scroll
instead of squeezing illustrations or touch targets.
The upper-left onboarding help action combines an outlined question-mark icon
with a small, muted `Personal Agent` label and a minimum 48dp touch target.
It opens an on-demand translucent native dialog explaining model reasoning,
Mochi's orchestration of enabled memory/Skills/Tools, a Xiaohongshu camping-tips
example, and provider choice. The example uses enabled browser tools to read
accessible content and asks the user to sign in when needed; it does not promise
access to every post. It does not imply other AI products cannot use tools.
The dialog scrolls at large text sizes, keeps its acknowledgement reachable,
and closes through the close action, acknowledgement, system Back or outside tap.
Opening help performs no provider checks, tool execution or settings changes.
The introduction explicitly separates its two phrases with a line break:
`聊聊天，查资料，办事情` / `从你选择的AI服务开始`.
Below import, a small muted lock icon and `密钥加密保存在本地` describe local
credential storage, not a promise that model requests stay offline.
Saved but unselected connections offer Use/Edit instead of requiring registration.
Guided additions use **Verify and start**: one synthetic tool-call request,
bounded by the draft's Provider timeout (60 seconds by default), with no
conversation data or actual Tool execution and no automatic retry.
Only success saves and activates the connection. Failure leaves an editable
draft and safe error; Cancel or leaving Mochi cancels the pending check.
Existing complete profiles require no startup network verification. Import opens
Share/import; existing Settings editors retain their ordinary Save behavior.
The Settings groups are ordered **Share/import**, **AI connections**,
**Speech/wake**, **Conversation/persona**, **Display/language**, **About and updates**,
with visible
section headings and descriptions. All start collapsed; only one group can be
expanded at a time, and collapsed contents are not composed. Share/import
precedes every other group. Direct destinations such as speech repair, AI repair,
import and Daily journal expand and scroll to the relevant group.
AI and speech headings include the currently selected provider, for example
**AI connections (OpenAI)** and **Speech and wake (iFlytek Speech)**. Complete,
selected AI/cloud-speech configurations use a muted green surface and status dot;
this means configured, not network-verified. Saved but unselected or incomplete
connections do not receive the ready color. Speech has a separate **Recommended**
badge; the built-in Android default is named explicitly and retains a neutral
surface. Loading does not advertise a selection, and storage failure shows an
error rather than a successful/default connection.

**About and updates (version)** is the last group; the real installed version
appears in the heading's parentheses, using the same layout as AI connections.
Inside, show the current version, Copy version and Check for updates. Disable
repeat checks while checking. Show distinct latest, new version, network/check
failure and download-mirror-pending states. View update opens the existing update
dialog, retaining the ABI-aware download and release-page fallback.
Mirror HTTP/network failures use the check-failure message, not mirror-pending.
Starting a manual check, opening an update or dismissing it takes priority over
any pending automatic check for the current surface lifetime.

**Background task overlay / 后台任务悬浮窗** sits immediately below Daily journal
inside Conversation/persona. It defaults on, including on upgrade. Its card
uses the same themed card background, rounded shape and heading style as Daily
journal, with a short hint: **后台显示任务头像，点击返回，长按隐藏。** The preference
is separate from Android authorization: when enabled without permission, show
an explicit display-over-other-apps settings button and explain notification
fallback. Recheck permission on return; never interpret opening Settings as a
grant. Saving failure preserves the previous setting and shows an error.
Completed, failed and cancelled task avatars stop breathing; the homepage avatar
keeps its existing animation.

**Permissions and background / 权限与后台运行** opens once on first eligible launch
for new or upgraded installations with missing applicable basic grants. If all basic
grants are present, do not show it, even when optional capability grants are missing.
There is no dedicated manual entry in Settings; later authorization stays in the
existing feature entry or Android app settings. Use a scrollable dialog with one-line
purposes, individual Enable buttons or compact Allowed badges, Done and Skip for now.
Basic rows use one rounded card and cover notifications, microphone, explicitly
named Overlay permission / 悬浮窗, location and camera. More capabilities is a
matching rounded card with a full-width chevron header; it starts collapsed and
contains player control, cross-app actions, exact reminders and background guidance.
All of these rows, including background operation, expand and collapse together;
only enabled-tool dependencies appear. Player/accessibility actions first show a
short disclosure about the system permission and model-visible data.
Only explicit taps launch one system permission/settings screen at a time. Refresh
grants on resume and on Activity Result, including denial; opening Settings is not
authorization. Use app settings after repeated runtime denial. On older Android,
notifications use system settings and exact-alarm access is already available.
Skip/dismiss/done records completion without granting anything. Startup guidance
blocks automatic companion capture and competing voice/location permission prompts.
Voice entry waits while initial settings/tool eligibility is unknown. If no guide
is needed, process the pending entry once; if the guide is shown, discard that
entry and entries received during the guide, without replaying them on dismissal.
The optional background row opens brief OEM instructions and app settings; never
claim a detected OEM grant or uninterrupted execution. File Tools remain default-on
without all-files access; local-network and extension grants stay in their existing
feature setup, not this first-launch dialog.

**Display/language** places Appearance before App language and Fullscreen standby.
Appearance is a vertical, whole-row radio group: Dark, Light, Follow system.
Dark is the default for new and upgraded installations, with a small Default
label and the note "Dark backgrounds can reduce display power use on OLED
screens." Light uses warm ivory backgrounds, white cards and dark text with
peach/lavender accents. Follow system reacts to Android night-mode changes.
The selected row has a subtle tint and thin accent outline. Selection applies
immediately and persists; rows are temporarily disabled during the write.
A failed write restores the previous choice and shows an explicit error.
Native conversation, companion, pipeline, settings, task panels, dialogs and
system-bar icons use the resolved palette. Mascot artwork and photo/web content
are not recolored. Pure-black fullscreen standby and its timer remain independent;
returning from standby uses the latest resolved appearance. Theme changes do not
recreate the host Activity, restart Agents or audio, or clear drafts.
App language has a compact card with a system-language explanation and Follow
system, Chinese and English buttons. Selection is filled; other buttons are
outlined. Buttons stay in one horizontally scrollable row. Selecting the
current language does nothing; changes persist and refresh text in place while
preserving the Activity, screen state and drafts. Fullscreen standby uses a switch.

**Conversation/persona** includes a rounded **Daily journal / 每日小记** card.
The switch defaults off; enabling first explains use of saved records, the
selected AI service and model credits. Disabling retains earlier journals.
The Planner's Journal filter offers the same global switch and confirmation,
independent of the selected date. While disabled, an amber-accented introduction
explains the feature instead of promising generation after the day ends.
While enabled, it collapses into a compact control card above date content.
Today explains processing after the day ends; future dates explain that
journals record past days; past dates without an entry show an empty state.
Existing past entries remain visible below the introduction after disabling.
Enabling explicitly says earlier dates are not automatically backfilled.
Other agenda filters do not show this settings card.
The same setting governs **Memory Recall / 回忆检索**, first in Skills, and
`recall_memory` under **Mochi Built-ins** in Tools. Both show a grey read-only
switch with the live on/off state. Tapping the surrounding control opens
**Managed by Daily journal / 由每日小记统一管理** and explains that no separate
switch is needed. **Got it / 知道了** dismisses; **Go to settings / 前往设置**
opens Settings scrolled to the Daily journal card. Enabling discloses that
relevant journal/conversation excerpts, including earlier history, may be sent
to the selected AI while answering. Disabling stops explicit retrieval but
preserves records and existing automatic conversation context.
Past-date Planner pages show one matching rounded journal card, with a small
type badge, generated title and short preview, or an explicit waiting, writing,
empty, no-source or failed state. Today and future dates never show a journal. Month dates
with nondeleted journal entries are marked even without schedules.
Opening a card reveals a scrollable bottom sheet with the date, selectable
body, source counts, generation time and confirmed regenerate/delete actions.
No-source entries explicitly say no AI request occurred. Older entries without
source metadata are labeled unknown rather than retrospectively classified.
Failed retries
retain the last successful text. Retry requires the switch to be enabled;
deletion explains that automatic processing will not recreate that date.
These controls do not complete schedules or execute Mochi tasks.

AI connections shows named saved cards with current selection and Use/Edit/Delete.
Add opens a screenshot-protected editor; OpenAI is prefilled, and presets also
include DeepSeek, Kimi, GLM, MiniMax (China), Agnes-AI, Groq, ModelScope, Azure, and custom. Each
links to its official site or guide. Endpoint remains editable; model is chosen
by the user because account access varies. Provider APIs are not Coding Plans;
free quotas and billing depend on the account. Groq has three localized setup
steps and explicit Console signup, key creation, model-list and account-limit
links. ModelScope has three short setup steps: register/sign in and bind Alibaba
Cloud from the avatar menu, obtain and paste that account's Access Token, then
choose a model. Its external links are the ModelScope homepage,
[official account-binding guide](https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization),
Access Token account page and model-library homepage. It does not show key
comparisons, deployment, quota or credit tutorials. The third step is one paragraph explaining recommended choices or a
custom full model ID with API and tool-calling support.
The Token field precedes a model dropdown: Qwen3.8-Flash-Next (recommended),
DeepSeek-V4.1-Flash, GLM-5.2, then Custom model. New connections require an
explicit choice. Only Custom model reveals the free-text model ID field.
Existing unlisted IDs open as Custom model unchanged; switching suggestions
and back retains the custom draft. Model selection does not change keys,
endpoint, protocol, timeout or image-input policy. The official endpoint is
prefilled and its editor/restore control is under Advanced for ModelScope;
the other presets retain their existing layout.
Links open only on explicit taps in the external browser, contain no entered
credentials, and preserve editor state. An unavailable browser shows a safe error.
Agnes-AI retains its preset and links the current overview/model guide rather than
recommending model IDs from an aging Quickstart. Saved models are never rewritten.
Both require a model with tool calling and default to Chat Completions.
Azure calls its model field the deployment name and exposes API version only for
Chat Completions. Advanced settings has an API protocol selector: new OpenAI/Azure
connections default to Responses, others to Chat Completions. Existing connections
retain their protocol; changing it reuses the same key and does not change
provider, endpoint or model. Unsupported protocols fail rather than auto-switching.
Keys are masked and never loaded into the editor. Blank preserves only that
profile's encrypted key; changing provider authentication type or endpoint host requires
replacement. Each profile independently stores timeout and image-input policy.
First save activates; subsequent additions do not switch. Use cancels running
local Agents, children, current scheduled runs and journal generation before the new configuration
is selected. Editing active runtime settings has the same effect; renaming
or editing an inactive connection does not. Future schedules remain enabled.
Remote AgentLink tasks and submitted Termux processes are not stopped by this
local cancellation. Deleting the active profile requires confirmation and leaves
no active connection; there is no implicit fallback to another account.

On Android 17 and newer, **AI connections** also contains a local-network
permission card. It shows the current Android grant,
an explicit **Allow local network access** action when denied, and **Open app
permissions** for recovery or revocation. Returning from system settings refreshes
the state. It does not prompt automatically or imply that public cloud services
need this permission. Locally hosted AI endpoints can use the grant; manual
MCP, Browser and REST public-URL restrictions remain unchanged. The permission
does not make private-address manual MCP connections supported.

**Speech/wake** shows saved connection cards with Use/Edit/Delete and a separate
Add speech connection button. Android is a built-in, nondeletable default card;
iFlytek, Azure and Volcengine Doubao support multiple named accounts. Add/Edit opens a masked,
screenshot-protected dialog. New accounts never inherit another account's keys.
The iFlytek fields have a localized **Get iFlytek credentials** link to the
[Voice Dictation console](https://console.xfyun.cn/services/iat), with a short
hint to create/select a WebAPI application, enable Voice Dictation (Streaming),
and copy that application's AppID, APIKey and APISecret.
Doubao needs one new-console API key. The app selects the distinct recognition
and synthesis resources; both services need activation to use both features.
Blank secret fields preserve only the edited account. A changed Azure host
requires a new key. Adding saves without activating; Use changes the selection.
Active cloud connections cannot be deleted until another connection is selected.
Switching or changing active runtime settings stops the current voice interaction
(including its pending foreground Agent reply) and preview, but never a pure
text conversation or scheduled/background Agent. Inactive edits do not stop the
current voice conversation. Each account independently remembers its voice and
default-off **Also use this provider for speech synthesis** switch.
The adjacent disclosure explains that
assistant reply text leaves the device when enabled. Cloud voice selection appears
while enabled; the Android offline voice picker is available for the system Provider.
This is one shared Provider selection, not independent STT and TTS accounts.

Voice selection uses a common bottom sheet with **Follow app default**, named voice
rows, single-choice selection, and explicit preview buttons. iFlytek offers the five
basic presets (`x4_xiaoyan`, `x4_yezi`, `aisjiuxu`, `aisjinger`, `aisbabyxu`).
Doubao offers built-in Seed TTS 2.0 presets and a custom speaker ID. Azure
loads its region's supported voices using the saved credentials; Azure and Android
support search, the app-language filter, all languages, and explicit refresh.
Android lists only installed non-network voices and links to system TTS settings.
Cloud Providers retain an advanced custom-ID field, including previously saved IDs
that are not in the catalog. Listing does not imply account authorization or free
usage; only a completed preview earns a transient **Last preview succeeded** label.

Confirming the sheet changes the draft only; **Save speech connection** applies it.
Each connection remembers its own voice, including accounts of the same Provider.
Android voice names are device-local and are not copied in Provider shares.
Connection edits (Provider, endpoint, AppID, or replacement secrets) must be saved
before preview; save a new account then edit it to load/preview its voices.
Catalog and preview use that saved profile ID, even when inactive, without
temporarily switching the live connection. Voice-only edits can be previewed
without saving. Preview sends
only a fixed localized greeting, consumes cloud quota when applicable, never calls
the LLM or writes history, and leaves the saved voice unchanged. It cannot interrupt
an active conversation. During preview, pause wake and restore its prior enabled
listening state afterward. Switching voices, stopping, dismissing the sheet, leaving
Settings, or saving/importing connections cancels preview; stale callbacks cannot
mark newer previews successful. Synthesizing and playing have distinct cancellable
button states. Errors include safe provider/HTTP codes where available and never
silently select a different voice.

Wake acknowledgement uses bundled audio and does not require an installed Android
voice. Playback failure does not prevent listening. Cloud synthesis errors remain visible as status, preserve
the already accepted reply, and stop the automatic follow-up listening loop. There is
no silent fallback or automatic retry after partial playback. A new wake or explicit
microphone action can start another turn.

Share Providers always opens a checklist before Android's share sheet. The
active ready LLM and speech connections begin selected; other saved connections
and every Tool credential
entry begins unselected on each opening. Available Tool entries are Amap,
Tencent Docs, and each configured manual MCP server. The confirmation screen
warns that possession of the complete link grants access to the selected API
resources. Import adds LLM and speech profiles without replacing existing accounts
and selects each shared active profile, or its first selected profile when the
sender excluded its active profile. LLM changes cancel local Agent tasks; speech
changes stop only the voice interaction/preview. Android shares select the
receiver's built-in connection and preserve its device-local voice.
Included Tool settings are replaced, enabling their shared selections. Notion and Feishu OAuth,
Mi Home sessions, and Android permissions require setup on the receiving
device and never appear in the checklist.
Speech shares include the synthesis opt-in and selected voice. Older v2 speech
shares without these fields import with system speech output. New shares use
v5, include AI API protocol, and require an updated receiver; existing authenticated v2/v3/v4 links remain
importable as additional saved connections.

Skills sits between Mochi and Tools in bottom navigation.
Installed/Explore uses a dark selected segment. Explore opens with the public
skills.sh Trending (24h) leaderboard, then switches to search results after a
query. Cards show rank, source, install count, and a derived popularity label.
Every installed Skill, including app-managed built-ins, can be enabled or
disabled. A Skill cannot be enabled until all of its required aggregate Tool
groups are ready; its card names missing provider/group labels such as
**Tencent Docs MCP**, never a list of raw Tool IDs, and keeps the switch off.
A provider-backed knowledge/chat group (Tencent Docs, Notion, Feishu or DingTalk) is ready when its
provider is connected and enabled and **at least one** of its Tools is enabled.
Smart Home shows **Mi Home or Home Assistant** and accepts either available
platform; Travel Planning shows **Amap Maps or Agent Browser** and accepts either.
Operation-specific capabilities remain subject to individual Tool switches.
Other Skills require every mandatory Tool; optional Tools are not prerequisites.
A previously enabled Skill whose dependencies become unavailable remains
switchable off, shows the missing dependency (and **Suspended** for built-ins),
and is excluded from Agent discovery/loading.
Unknown readiness blocks enablement. Invalid imported Tool declarations show
an explicit repair error instead of bypassing dependencies. Built-in content is
labeled app-managed, not "read only", which could be mistaken for Tool behavior.
Existing built-ins default to enabled; the
Notion Knowledge, Tencent Docs Knowledge, Feishu Knowledge, DingTalk Workspace,
Smart Home,
Termux, AgentLink, and WebDAV Files built-ins
default to disabled.
**App Assistant** (**应用助手**) defaults to enabled and has no mandatory
Tool dependency, allowing setup guidance even when App Control is off.
It explains enabling **App Control**, selecting **Allowed apps** and manually
granting **App assistance**; actual operation still requires the corresponding
Tools and permissions.
Each MCP server's detailed Tool list starts collapsed and can be expanded
without disabling the server or changing individual Tool selections. Built-in
knowledge providers enable their core search, listing, and reading Tools on
first connection.

**Add tool** opens a choice between
**Connect MCP service** and **Connect REST API**. REST cards follow MCP cards
and precede Extensions. Save a named HTTPS origin and masked Token first;
the connection starts disabled. Its card offers **Add API tool**, shared
connection editing/deletion, a master switch, and individual Tool switches.
Each Tool has a name, usage description, method, path, scalar path/query/body
parameters, optional defaults and sample values. Advanced fields hold fixed
JSON body values and an optional business-success JSON pointer/value.
**Preview** never sends a request. **Test API** opens a native confirmation
explaining real side effects and quota use. Successful tests expose bounded,
credential-redacted field samples; users select output names and meanings/units
before saving. Editing request fields invalidates the test. Saving requires a
current successful test and matching scalar output selections. Both master and
individual switches must be on for model use. Failures keep the editor open.
Secure editors never save Token text across recreation; closing cancels local
waiting but cannot undo an already submitted request. Deletion removes local
configuration only, and cards disclose foreground-only, non-shared access.

One DingTalk card opens a scrollable bilingual setup dialog. Explicit Connect
opens official Workspace device authorization in the browser; it does not ask
users to paste marketplace keys. Documents and chat share one login but have
separate tool groups. Organization CLI access is required; Mochi never applies
to administrators automatically. No personal server or online computer is needed.
Waiting/discovery can be cancelled, and setup succeeds only after access and
required capabilities are checked. Document candidates except block deletion
default on; chat Tools and the unified DingTalk Workspace Skill are separately opt-in. Sending requires
explicit user instructions or confirmation of destination/content, including
spoken confirmation. Setup discloses ordinary-history/text-only scope and no
encrypted messages or background subscriptions. After sending, the Chat Skill
verifies the result using available enabled Tools and reports only supported
status. It may retry unchanged content only when non-send is confirmed; unknown
outcomes require explaining duplicate risk and asking the user before retrying.
Tokens are encrypted and never
shared. Old marketplace credentials are retained but inactive until successful
new sign-in or explicit disconnect; the dialog explains replacement.
Disconnect removes local credentials, not DingTalk-side consent.
Connection failure opens a dismissible dialog with the localized reason and
next step; when authorization occurs in an external browser, it remains pending
until the user returns to Tools. The same reason stays on the DingTalk card in
error styling for the current app session, even after dismissing the dialog or
leaving Tools. Retry/disconnect clears it; cancellation is not a failure.
An unconnected card with a failure says Connection failed, not merely
Authorization required. Organization, account-scope, channel and enterprise
denials are distinguished from expired authorization and unverifiable responses.
Rate limits and temporary server failures advise waiting rather than signing in
again. Reconnection retains existing tool switches; only newly discovered tools
receive their initial defaults.
Only safe local error messages are exposed, never raw authorization responses.

The Feishu MCP card opens a scrollable English/Chinese setup dialog rather
than a token-paste shortcut. It explains enterprise app creation, required
user-identity permissions (with Copy), the exact localhost redirect (with Copy),
publication and user availability, then masked App Secret entry and explicit
browser authorization. The dialog prevents screenshots and does not save secret
fields across recreation. Official console/help links leave credentials local.
It discloses the five default-on cloud-document Tools and unsupported document
deletion, sheet/Bitable/PPT operations, plus the separate Skill enablement step.
Authorization stays cancellable from the card, waits up to five minutes, and
instructs the user to return from the same-phone browser without killing Mochi.
Denied, expired, incomplete-permission, port-conflict and network states have
actionable feedback. A received browser callback is not displayed as completed
connection until token validation and Tool discovery succeed. Local disconnect
and Feishu-side consent revocation are clearly distinguished.
Tools also contains an Amap Maps provider card. It opens the official console,
stores the pasted Web Service Key and optional Security Key encrypted
on-device, and exposes a provider switch. Its connection guidance explicitly
selects the Web Service platform rather than Android, explains that release and
debug SHA1 fingerprints are not required, and distinguishes the optional
digital-signature Security Key from SHA1. Its six map and merchant capabilities
remain individually selectable in an expandable Tool list. The two built-in
Travel Planning and Merchant Discovery Skills provide route, destination
weather, train or flight research, nearby-search, merchant
detail, rating, average-cost, and missing-review guidance. Travel Planning is
available only in foreground interactions with its Amap and all five Agent
Browser Tools enabled. It reuses login and can request human login/verification,
but never bypasses site controls or proceeds into passenger, booking or payment
flows.
Current Location appears as an independent built-in Tool switch. A clearly
location-dependent Agent request keeps the current surface, continues after
the Android permission result, and returns typed permission, timeout, or
provider errors instead of silently guessing a position.
Agent Browser uses the same provider-card pattern. Its provider-level enable
switch and the five `browser_read`, `browser_navigate`, `browser_click`,
`browser_input`, and `browser_scroll` switches are grouped together in one
expandable card rather than appearing as separate built-in cards.
**Websites and logins** stays outside its collapsed Tool list as the same rounded
settings row used by App Control, with a globe icon, short detail and chevron.
Only the entry styling changes; it opens the existing secure full-screen dialog with a Bing
search/address field centered in the page, the shared peach-to-lavender Mochi entry mark above it, and
an always-visible Close action at the top right. The logo and concise
"Search the web. Save accounts safely." caption sit on the plain theme background,
using the same mark size and theme palette as central Chat, without a mascot tile.
The search field keeps its soft outline.
At large font sizes or short heights, the brand area can scroll independently
so that the search field keeps its full text height and Close remains reachable.
A separate rounded, low-contrast surface below search contains website groups and the compact data
overflow menu. There are no introductory or session-status cards.
Each website row shows its registrable domain and badges for local data and
saved credentials. Clicking it opens a second secure bottom-sheet list.
Its Cookie/site-data row uses a blue text badge and exposes only Delete;
password/SMS credentials use purple text badges and expose Edit/Delete.
Credential rows show the account identifier and exact origin; passwords use a
fixed mask. All left swipes stop halfway, even after repeated swipes or width
changes; swiping never removes a row. Explicit actions also have accessibility
alternatives. Color is supplementary, never the only type indicator.
Search opens a full-screen manual browser with only four bottom controls:
Back, Forward, Home, and Sites (Chinese: 网站), in an inset rounded navigation
bar, using the same subtle outline and flat tonal surface as Mochi navigation,
without a floating shadow. History uses arrow icons with accessible labels and disabled states;
Home and Sites use icons with short single-line labels. Sites is the
emphasized action; its English label must not wrap on a 320 dp screen.
Home reveals the search/account homepage without destroying or reloading
the current page; Return to page restores that same WebView. System Back follows
history, then returns Home. The homepage's Close action ends manual browsing.
Sites opens the same website-list component in a secure bottom sheet,
including its swipe/edit/delete interactions, without a separate management page.
Choosing a saved account for the current exact origin explicitly fills its login
form and never submits; choosing another origin opens that website. To fill after
reaching its login form, choose the account from Sites again.
A supported top-level login submission/button opens a secure Save/Not now dialog,
showing the native website origin and editable account identifier. Password
accounts show a fixed password mask; SMS accounts show a phone field and a short
notice that codes are never saved and expired logins need a new code.
This is a save offer, not evidence that authentication succeeded.
SMS rows are labelled SMS login. The account menu's Add SMS login account action
supports completed or unsupported login flows without asking the user to log out;
only website and phone are entered. Selecting an SMS account fills only its phone.
Editing supports username, website and replacement password for password accounts;
changing their website requires password re-entry. SMS editing offers only website
and phone. Confirmed account deletion preserves current login.
The overflow menu has separate cache and confirmed all-website-data deletion;
both preserve saved passwords. Closing reveals the unchanged originating Mochi or Tools page.
There is no mode selector; Mochi chooses mobile/desktop as needed. Legacy manual
preferences do not override that decision.
Website-data deletion includes shared login, unlike saved-account deletion.
Its confirmation identifies the domain, includes its subdomains, and explains
that saved credentials remain. During manual browsing it also warns that the
current page will close; the ViewModel owns the confirmed operation so closing
that browser popup does not cancel the deletion. The homepage shows its result.
An active Agent browser blocks this action rather than being cancelled.
Resource-cache clearing is separate and preserves login. Unsupported complete
deletion requires a System WebView update, not partial cleanup.

Tools places its Extensions section after all MCP and REST connection cards. The Mi Home
card always occupies one stable position there, follows Mochi's selected
Chinese or English UI language, and moves through these states:

1. **Not installed**: describe the optional unofficial connector, its
   approximate download size, and open its trusted APK download through
   an **Install extension** action.
2. **Installed, not connected**: show extension version and a **Connect Mi
   Home** action.
3. **Waiting for QR confirmation**: open the extension-owned connection
   activity, show a bounded QR expiry countdown, refresh on expiry, and allow
   cancellation. Copy explains that another phone already signed into Mi Home
   must scan and confirm the code.
4. **Connected, disabled**: show the selected homes and device count without
   registering any Agent Tools. This is the default after connection; all
   child Tool switches start checked so enabling the aggregate provider makes
   the full supported Tool set available.
5. **Connected, enabled**: show one provider switch and one collapsed list of
   individually selectable Mi Home Tools.
6. **Authorization expired**: remove every Mi Home Tool from the Agent
   registry and show **Reconnect**.
7. **Update available**: open the trusted replacement APK. Android performs an
   in-place package update; stored authorization and device selections remain
   unless the extension rejects an incompatible state version.

The optional Termux card uses the same extension section, provider switch and
collapsed individual tools. Configure opens the signed extension's setup
Activity: verify installation, grant Android command permission, then check
the connection. First-time setup exposes a single copied command with paste
instructions; returning from Termux automatically checks once. Already working
connections need no terminal visit. Returning to Mochi refreshes readiness.
**Enable tools and Skill** explicitly enables both tools and the default-off
Termux Skill; a Skill cannot silently enable the provider.

Ordinary shell execution remains in the background without switching apps.
Once the provider and relevant Tools are enabled, foreground conversations,
Scheduled Agents, and Subagents execute commands automatically. There is no
per-command/run approval dialog, voice-confirmation interception, or separate
background Shell switch. The card explains automatic execution and model-visible
output. Android command permission and explicit provider enablement remain.
Disabling the provider or an individual Tool blocks subsequent calls without
stopping submitted commands; old registries remain revoked after re-enabling.

**Termux tasks** provides submitted IDs, explicit refresh, bounded selectable
output, Stop and completed-task cleanup. Reading output here does not call a
model. Closing a dialog or conversation is not process termination. The UI
distinguishes submitted, running, succeeded, failed, stopping, stopped, timed
out and unknown. Detached descendants may outlive termination of the tracked
group; the UI never promises otherwise. Interactive commands require manual
Termux work, not automatic App switching or a silent rerun.

Static package, signing, Service, Activity, and signature-permission checks are
enough to enter **Installed, not connected**. A failed first Binder start must
not relabel that trusted package as untrusted or send the user back to
installation. **Connect Mi Home** explicitly launches the configuration
Activity, allowing Android and OEM background-start controls to start a newly
installed extension that has no launcher entry.

The extension has no launcher activity, so the Android launcher continues to
show only Mochi. Android Settings and the system package installer identify it
as **Mochi Mi Home Extension** so users can inspect or uninstall it.

After QR connection, users select homes and supported devices. Lights,
switches, plugs, fans, air conditioners, air purifiers, humidifiers, curtains,
read-only sensors, televisions, cameras, and scales derive capabilities from
each device's MIoT specification rather than from a fixed model allowlist.
Each selectable device uses a full-width rounded card with a primary device
name, separate home/room and category lines, and a checkbox. The whole card is
clickable; selected cards use a highlighted background and a checked checkbox,
with checkbox semantics so selection never relies on color alone.
Locks, alarms, garage doors, robot-vacuum maps, camera storage mutation, and
unsupported capabilities never appear. Ambiguous duplicate device names are
displayed with home and room labels.

Ordinary use remains voice-first:

- “Turn on the living-room television” may execute an available power action.
- “Turn the television volume down” invokes a bounded television control.
- “Set the bedroom air conditioner to 26 degrees” invokes only the declared
  temperature and mode properties for that selected device.
- “Set the dining-room light to 40 percent” invokes only declared power and
  brightness properties.
- “What is the study temperature?” reads the selected sensor without exposing
  unrelated devices.
- “Show the latest door-camera event” retrieves the newest available event
  image and presents it locally.
- “How much battery does the scale have?” reads only exposed device state.

Television commands report **sent** unless a later state read proves the new
state. Camera setting changes and scene execution require explicit current-turn
intent; ambiguous devices or scenes produce a clarification instead of a
guess.

A successful latest-camera-event request creates a deterministic trusted
Camera Snapshot card. The image remains local and ephemeral, with device,
home/room, event type, and capture time shown from Tool evidence. The card does
not imply that the image is live. It states whether the image is available only
inside the current run, including at most one explicit Subagent handoff, or
remained device-only. Provider settings contain a default-on **Multimodal
input** switch immediately after the conversation-context settings and tell the
user to enable it only for an image-capable model. The setting governs supported
model media input, not camera retrieval itself. The card has Dismiss but no
source, share, or save action. Leaving the card, cancelling the turn, process
death, or attachment expiry releases the image.

When a Browser Tool runs while Home is selected, Home transforms into a trusted
`BrowserSessionCard` containing the live WebView, origin, loading state, current
Agent action, and Stop Agent. This runtime card is not a
model-generated result cards and is not persisted.

Browser observation windows default to 30 seconds per call and may be changed
by the Agent. An expired window is not a failed page load: keep the live page
and actual loading state while the Agent decides to read again, wait longer,
navigate elsewhere or finish. Partial readable content may return before the
page finishes. Stop Agent still cancels immediately.

When Talk, Planner, Settings, Skills, or Tools is selected, Browser Tools keep
the current surface unchanged. No Browser Card or automatic Home navigation is
shown; the existing global pipeline indicator reports Tool progress. The
browser closes after the final model response and before TTS, and also closes
on Agent-run cancellation, timeout, or failure, not observation-window expiry.

Moving Mochi to the background does not itself pause Browser Tools. Ordinary
actions need no approval. Main can explicitly request user assistance: its
generated explanation follows the originating mode. Chat and Companion questions
use a secure bottom sheet with immediate choices; Chat offers a text field for
free-text questions or after choosing to write another answer. Companion uses
voice rather than a text-answer fallback. Dismiss cancels
the question, never submits an answer. Chat dictation fills a draft for explicit
Send. Companion speaks a short question followed by every offered choice, in
button order, then listens once alongside up to four buttons. The host appends
the choices to speech, so voice-only users need not look at the screen and the
model need not duplicate them in the question. After silence, a fresh wake in
Companion or headset repeats the current
question before listening, without restating task background.
Companion includes the same choices again on re-wake.
Companion and headset prompt once to repeat when no speech was detected or
speech could not be recognized, then listen one more time. A second silence or
no-match leaves the request pending quietly, not a loop. Permission, configuration
and network failures do not trigger this reminder.
Recognized answers go to the Agent, including unrelated requests. Answers over
2,000 characters are truncated without an error; typing and dictation use the
same limit, preserving complete Unicode characters.
Headset puts suggestions in speech rather than listing choices. Its extension
connects the input route before asking; answering on the phone interrupts headset
prompt/capture, but the headset still waits for the original task's reply.
Browser handoff presents the existing page as a secure full-screen browser,
not a help alert: compact origin header, paused-state label and two-line request,
with the full explanation/privacy information in a details sheet. The rounded
bottom bar has Accounts and **Return to Mochi**; only exact-origin saved accounts
are offered for native filling without navigation or submission. The request
banner hides while the keyboard is open; controls respect system/IME insets.
Back navigates website history; at its beginning it opens the menu, which has
**Stop Agent**. Closing details/accounts never resumes the Agent.
The ordinary Home WebView
is not mounted simultaneously and does not accept touch. While waiting, no
Agent page reads/actions run; completion is verified with a fresh read.
A private notification opens the pending handoff after unlock when enabled;
no automatic Activity launch or process-death resumption is promised. Chat
waits ten minutes, Companion and headset three. Re-waking never extends the
deadline. First visible browser takeover gives ten minutes to finish.
Before that takeover, a fresh Companion wake or headset gesture repeats the
browser request/phone cue without capturing an answer or starting a new task.
After takeover, it must not repeat that cue or interrupt website interaction.
Timeout queues a short pending update, not a resumable operation.
Selecting any card opens a rendered Markdown preview; market skills can switch
between Preview and Edit after installation. The reader hides YAML frontmatter
and renders headings, paragraphs, ordered/unordered lists, quotes, fenced code,
inline emphasis/code/links, dividers, and horizontally scrollable tables.
Skills and ordinary assistant chat bubbles share the native, selectable
CommonMark/GFM-table renderer. Nested lists and reference links are supported;
code and tables scroll horizontally, while the Skill reader retains its bounded
outer vertical scroll. User messages remain literal text and trusted cards keep
their own renderer. Only validated explicit HTTP(S) links are interactive. Images
show alt text without fetching resources; HTML is never executed. Document parsing
runs off the UI thread and is remembered only for the current text/composition.

Option controls use filled color only for the selected value and an outlined
transparent style for unselected values. Bottom navigation is the exception:
the selected destination is filled while unselected destinations remain plain
without individual borders.

## 5. Calendar day composition

```text
Date header
Mochi scheduled tasks: run now / edit / results
User schedules: edit / complete this occurrence
Add schedule / new Mochi task
```

Events and todos remain distinct domain objects but share the day timeline.
Use restrained rounded cards, readable content hierarchy and explicit status
labels. Editing opens a scrollable bottom sheet with native date/time pickers;
recurring user edits select this occurrence or this and future. Saving is
single-dispatch, with inline validation and permission warnings. Delete remains
secondary and requires native confirmation. Result sheets show persisted
execution outcomes and support history paging; queued is never labeled complete.
An explicit Agent navigation request can open a plan's results or a specific run.
Month markers come from the same expanded user occurrences as the day view.
Reminders start off. Enabling one uses a system notification, not automatic TTS;
timed items initially use ten minutes before, date-only items 09:00 on that date.
Existing custom reminder offsets are preserved while editing.
Overdue todos are visible without being silently moved to today.
Active todos are listed before completed todos. New todos always receive an
explicit date; when no date is supplied, the current local date is used and the
user is told about the default.

Today also includes active todos scheduled on earlier dates. These items retain
their original scheduled date and are labeled as carried over; completed and
future-dated todos are not carried into Today.

## 6. Accessibility and localization

- Support Chinese, Japanese, and English date/relative-time parsing.
- Follow the system language by default: Chinese locales use Chinese and all
  other locales use English.
- Settings provides explicit Follow system, Chinese, and English choices.
- Render app labels, notifications, spoken summaries, and Calendar headings in
  the selected UI language.
- Localize **Agent Browser** as **智能体浏览器** in Chinese, including Tool
  cards, accessibility labels, and Skill prerequisite messages. English Agent
  instructions and Tool identifiers remain unchanged.
- Use system 12/24-hour preference.
- Provide content descriptions and scalable text.
- Never communicate state through color alone.
- TTS response and visual transition must describe the same resolved date.
- Keep default SOUL, USER, AGENTS, Tool schemas, and model system prompts in
  English; UI localization must not rewrite Agent instructions.

## 7. Unified extension experience

**Headset assistant** is an input extension, not a model-facing Tool. Its card
always appears under Tools > Extensions, including before installation; it
does not live under Settings > Speech or Wake word. The card offers the matching
release APK when absent and rejects untrusted installs. It shows only generic
installation/trust status and an **Install extension** or **Open extension**
action, using the same full-width icon/status/chevron row as other extension
entries, not a separate button. Status appears once in that row, not again below
the card title. Installation and opening reuse the shared download and Activity
actions; opening uses the existing localized extension Activity launcher.
Default-assistant status, headset settings and all permission/gesture guidance
live inside the extension, without a fake Tool enable switch.

The guide is a compact readiness dashboard using the shared theme and cards,
not a multi-step wizard. Headset, default assistant, host microphone and applicable
OEM lockscreen permission remain visible with explicit status, including after
authorization. Permissions show **Allowed**, **Not allowed** or **Cannot check**;
opening settings never implies a grant. Returning rechecks every prerequisite.
One fixed primary action advances connection, assistant selection, microphone,
denied lockscreen permission, then optional gesture testing. An unreadable OEM
permission shows **Lock screen unverified**, not **Ready**, without blocking testing.
Microphone settings target Mochi; Xiaomi/Redmi/POCO lockscreen settings target
the earphone extension. Rows remain available to inspect or change grants.

Copy stays short and Help is collapsed by default. Default-assistant scope is
explained before selection and remains in Help. Select Mochi Headset in Android
settings, then configure an available earbud gesture as **Voice assistant**;
no universal double-tap or long-press is promised. Wired headsets use their
documented assistant shortcut. **Test headset** explicitly starts a 20-second
wait for a real assistant signal, without recording or sending a message.
Waiting, received and timeout states have distinct short text and one action:
cancel, exit or retry. Back cancels a test before leaving setup; leaving or
changed prerequisites cancel a pending test. A signal outside an active test
never counts as success. The host never intercepts ordinary music keys.

To talk, exit setup, trigger the same gesture again,
and wait for the acknowledgement or Listening screen before speaking.
The acknowledgement plays only after the headset microphone route is ready. One
answer ends the turn; another question needs another trigger. Troubleshooting
explains that vendor-only assistants and headsets without a system-assistant
gesture may not work. Choose another default assistant to turn the extension
entry off. Initial microphone permission requires an unlocked phone. Lockscreen
invocations show an extension-owned, screenshot-protected bottom voice panel,
not a full-screen Mochi page. On Android 12+ while unlocked, the assistant session
does not open an Activity or its own panel. It feeds listening and speaking
states into the existing Chat task overlay; submitted requests use the same
task queue and selection rules. The existing status labels, three-second
running hint, compact avatar, drag/snap, return-to-chat, hide gesture, permission
and preference gates are reused unchanged. The current app remains visible
and interactive. Lockscreen and older Android entries retain the private
Activity over wallpaper. Its
light frosted background uses system blur when available, an opaque fallback
otherwise, and explicit dark text/controls for contrast. It shows
a small face, current voice status and a close button. It may wake the display
without dismissing keyguard; no conversation text or history appears there.
Dismissing the assistant window or leaving the lockscreen Activity ends local
audio and unbinds the shared host speech session.
Connection or operation expiry also closes the window with a short timeout
message; it cannot leave the screen held on indefinitely. If the actual output
cannot be confirmed or changes, speech stops rather than intentionally falling
back to the phone. Closing a submitted turn stops its local audio, not its Agent task.

**Implementation status:** the shared shell, Termux/Mi Home setup, Mochi-owned
integration cards, and explicit enablement are implemented. AgentLink's external
native pages and full real-device/usability acceptance remain outstanding.
This section defines the common contract, including remaining acceptance targets.
Shared visual tokens, measurable layout/accessibility
targets, and acceptance criteria live in
[`android/extensions/README.md`](../android/extensions/README.md).

### Common structure and trust boundary

Use a shared Mochi connection wizard rather than a page of setup commands and
equally prominent buttons. The structure is **Prepare > Authorize > Verify**,
with provider-specific content and a final, explicit host enablement action.
Only the current incomplete step is expanded. Users can leave and continue;
already verified prerequisites are not presented as work to repeat.

Connection, user authorization, Tool enablement, and Skill enablement remain
separate facts. Show **Connected - not enabled** when appropriate, not a
premature ready-to-use success. The completion summary names the capabilities
about to be enabled. **Enable tools and Skill** is an explicit host action;
**Not now** preserves the connection without enabling execution. Preserve
existing individual choices when reconnecting. If a required Tool is disabled,
explain the Skill dependency and ask before restoring that Tool; never silently
overwrite a user's selection.

Every Mochi integration card uses the same structure and state vocabulary.
The protocol does not change: Termux/Mi Home are same-signer extension APKs;
AgentLink is a separately authorized companion. Its native authorization and
access-management pages require a coordinated change in
[`android-agent-link`](https://github.com/gongpx20069/android-agent-link).
This repository owns the Mochi card, preflight, handoff, return, and status
presentation, not Android or third-party screens.

State labels distinguish **Not installed**, **Setup required**, **Awaiting
authorization**, **Checking**, **Connected - not enabled**, **Ready**,
**Authorization expired**, **Unavailable**, and **Outcome unknown**.
Do not map every transport failure to expired credentials or reinstall.
Readiness comes from a fresh validated result, never a timer, app return, or
the user's statement that a step is done.

### Termux: guide the user through the necessary work only

The setup page presents the following evidence-driven sequence instead of a
flat list of permission, command, and testing buttons:

| Step | Display and primary action | Advance condition |
| --- | --- | --- |
| Prepare | Detect Termux installation. If missing, **Install Termux** opens official installation guidance. Explain first-run initialization and how to return. | Package availability is verified; initialization is not assumed from installation alone. |
| Authorize: Android | Explain that Mochi Termux Extension needs Android's permission to run commands in Termux. **Allow command access** opens the system permission request. Skip when already granted. | Actual Android permission is granted. A denial stays on this step; open app settings only after another explicit action. |
| Authorize: Termux | After permission, a user-initiated connection attempt checks whether setup already works. Otherwise guide the one-time external-access setup when evidence supports that recovery. **Copy command and open Termux** is the only primary action. | Returning from the pending terminal handoff starts one verification attempt; neither copying nor returning counts as success. |
| Verify | Show actual phases: checking access, installing/updating the bundled helper, checking shell prerequisites, and receiving a callback. | Validated callback and required shell checks succeed. |
| Finish in Mochi | Show **Connected - not enabled**, capability/privacy summary, **Enable tools and Skill**, and **Not now**. Return via the validated native Activity path; no separate Done/Refresh/Test sequence. | Host revalidates connection and applies only the enablement explicitly chosen by the user. |

The first Connect action explains that verification may write Mochi's bundled
helper into Termux private storage; it does not execute a user task or call a
model. Fully configured users bypass the manual-command branch. A saved
connected flag alone is insufficient to skip fresh checks.

For the terminal handoff, show concrete instructions before leaving:
**Wait for Termux initialization if needed. Long-press the prompt, paste the
copied command, press Enter, then return to Mochi.** Show what the command
changes and make its complete text inspectable/selectable in an expandable
code panel. Copy the exact inspected command; no remote bootstrap download,
invisible auto-paste, accessibility clicks, or simulated Enter.

Stock Termux does not let another app change its private
`allow-external-apps` setting before access is authorized. Therefore a fresh
setup still needs this one manual command; do not promise zero-touch setup.
Explain that this setting permits requests from externally authorized apps,
not only Mochi, and that Android permission and Mochi authorization are
additional checks. Preserve other Termux settings and installed data.

On return, use the pending attempt identity to resume once. Rotation, repeated
onResume, late callbacks, or cancellation must not start duplicate probes or
install helpers concurrently. Losing the Activity can require a new check,
never a silent replay of the bootstrap command or a previously submitted task.

| Observed problem | User-facing recovery |
| --- | --- |
| Termux absent | Install from official guidance; do not show permission/test buttons yet. |
| Android command permission denied | Explain which permission was denied; offer retry or, when necessary, an explicit Open settings action. |
| Explicit external-access rejection | Return to the one-time command step with its purpose and paste instructions. |
| Shell executable/helper prerequisite error | Explain initialization or the named missing prerequisite; do not run package installation without consent. |
| Callback deadline expired | Say the connection was not confirmed. Offer Retry and collapsed checks for terminal setup/background restrictions; do not assert which setting is wrong. |
| Android reports background start blocked | Offer Open Termux, then retry after return; do not require disabling battery optimization for every user. |
| Protocol/package trust mismatch | Explain compatible in-place update/signing requirements; never suggest uninstalling as the default repair. |

Use typed, localized check-stage/error evidence, not string matching on
untrusted shell output. Generic missing evidence stays unknown. Do not show
raw provider payloads, credentials, or arbitrary command output in diagnostics.

There is no separate background Shell authorization step. Connection alone
does not enable the provider. Once enabled, all three execution scopes run
commands automatically; Skill enablement never overrides provider/Tool
switches. Stop semantics remain unchanged.

### Mi Home: the same shell, with QR and selection content

Prepare explains **another phone already signed into Mi Home must scan and
confirm** before showing a QR code. Do not promise an unsupported same-phone
login shortcut or ask for account passwords.

Authorize shows one QR card, clear scan/confirm state, actual expiry countdown,
and a refresh action only when appropriate. Keep one active challenge; Cancel,
expiry, and stale callbacks cannot complete a different challenge. After
authorization, discover the region and devices with visible progress.

The selection step groups supported devices by home/room and offers search,
per-home selection, and a persistent selected count. Only supported visible
devices are selectable; bulk selection never silently includes unsupported
devices. Preserve saved choices on re-entry and retain unsaved choices across
rotation; leaving with unsaved changes asks whether to discard them.
Zero supported devices is an explained empty state, not an enabled success.
Saving an intentional empty selection disables usable device access rather
than inventing a device or failing silently.

Save returns to the common Mochi completion/enablement summary. Manage devices,
reconnect, and disconnect share the common management area. Disconnect requires
confirmation; it must not sit beside Save as an equally prominent primary
action. Camera descriptions still say latest available event, not live video.

### WebDAV Files: a scoped connection and explicit file transfer

Show a stable **WebDAV Files** card alongside the other extensions, with
installation/trust/connection/provider states and **Connection and files**.
The setup uses the shared shell with HTTPS address, allowed root, account and
masked application password; a Nutstore preset fills only its service address.
Explain that `/` includes the configured endpoint's entire tree. LAN access is
separately opt-in, with the extension's Android 17 permission prompt; certificate
errors never offer a bypass. Connection testing reads metadata, never writes.

Successful setup returns to the common explicit **Enable tools and Skill**
dialog. Only the required read Tools are enabled by that action; saved mutation
Tool choices are preserved. Explain that write, management and transfer are
default-off and that file contents may reach the selected model Provider.
The Skill becomes unavailable when the extension or either read Tool is disabled.

**Connection and files** also imports through the system picker and lists private
staged transfers. A download is labelled ready to export, not saved to Downloads;
**Save to device** launches the system destination picker. Show file/total/expiry
limits and distinguish **Remove staged copy** from remote deletion. Reconfiguration
discards previous staged capabilities. Failed or interrupted exports warn that
the chosen destination may contain a partial file. No broad storage permission,
chat password entry, hidden file selection or unattended background sync.

### AgentLink: distinguish app authorization from computer availability

Prepare checks installation and protocol compatibility independently. A
missing app links to AgentLink downloads; an incompatible version offers an
update. Explain that remote work also needs a connected desktop Bridge, with
a link to its official setup instructions rather than an unexplained failure.

Authorize names the destination before opening AgentLink's native scoped
consent page. Preserve nonce/signer validation and exact granted scope. On a
validated return, refresh once without requiring a manual Refresh click.
Cancellation or a stale Activity result never grants access.

Verify checks companion authorization and connectivity; authorized read-only
machine/workspace discovery may present available targets. Do not send an
Agent prompt, create a workspace, change configuration, or broaden access as a
connection test. If evidence specifically shows a Bridge is offline, say
**Authorized - computer offline** and offer to open AgentLink/setup guidance.
If the failure source is unknown, say so rather than diagnosing the Bridge.
Do not force repeated authorization to repair mere transport unavailability.

Completion follows the same host enablement summary. Move linked chats to a
separate expandable management section with freshness/unknown-outcome labels;
cached links are not live task state. Access management and revoke stay
explicit, discoverable native actions. Revoke reports unconfirmed remote
results honestly; neither leaving the wizard nor closing Mochi stops remote
tasks. AgentLink remains unavailable to Scheduled Agents and Subagents.
