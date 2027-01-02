# Mochi Product Requirements

## 1. Product definition

Mochi is an Android-only, voice-first AI desktop pet. The phone is Mochi's face,
planner, and local agent host. The product is implemented directly with native
Android APIs and does not require an account or an official Mochi cloud
runtime.

## 2. Product principles

1. Local-first: persona, conversation, calendar, todo, and settings stay on the
   device by default.
2. BYOK: intelligent chat uses Azure OpenAI, OpenAI, or a user-configured
   OpenAI-compatible provider.
3. Native-first: UI, voice, persistence, tools, permissions, and background
   work use Android platform components.
4. Voice-first: speech can change data and move the UI to the most relevant
   Mochi surface.
5. Explicit side effects: destructive or sensitive actions require clear user
   intent and platform confirmation where appropriate. Enabled Agent Browser
   and Termux Tools execute without Mochi per-command approval prompts.

Optional Termux execution is unrestricted shell capability, not a sandbox.
It requires a separately installed, trusted Mochi Termux extension and Termux,
explicit Android permission, connection, and Mochi provider/Tool enablement.
Once enabled, commands execute automatically for foreground conversations,
all Scheduled Agents, and both Subagent roles. There is no per-command/run
approval, voice confirmation, or separate background authorization setting.
Each call still checks provider and Tool switches; disabling or disconnecting
blocks new calls without stopping submitted commands. Existing enabled
providers adopt this policy on upgrade; their individual Tool choices remain.
Command output used by the Agent is
sent to the selected model Provider. Installation,
authorization and manual interactive-terminal work may open another App;
ordinary commands run in the background without switching away from Mochi.

## 3. Core experiences

### Messaging channels

Channels are message routes, not Skills or Tools/MCP. Feishu, DingTalk and
personal WeChat support multiple independently configured connections with
automatically generated, editable names. WeChat is offered first. The connection
page explains Channels when empty; task/delivery records are behind Activity,
not repeated in the default connection list. The initial scope is owner-bound private chats only.
Local/channel requests use the same Main Agent, enabled capabilities and
source-tagged history, but retain separate task trajectories and reply routes.
Local requests queue ahead of channel work; a channel task can pause at a safe
round boundary and resume in the same process after local work. Wake acknowledgement
and speech recognition do not wait for the queue. Local voice input reserves
priority until its request is queued or listening ends without a request.
Automatic Agent browsing does not disable foreground Companion wake capture.
New sends do not implicitly cancel accepted tasks. Process death is reported as interruption,
not replayed execution. See [Channels](architecture/CHANNELS.md) for connection,
consent, delivery and Android availability boundaries.

### 3.1 Mochi face

- Full-screen animated Mochi face.
- Listening, thinking, and speaking states.
- Touch and gesture navigation remain available alongside voice navigation.
- [Lab (工坊)](architecture/LAB.md) keeps interactive mini apps created and
  revised in conversation. Planner opens from the Chat and Companion header.
- Bottom navigation has **Lab / Channels / Mochi / Skills / Tools**, with a
  compact earless Mochi face on a warm circular background at the center. This is a navigation tab, not a voice
  trigger or new-task action. Mochi contains
  **Chat / Companion** (Chinese: **对话 / 陪伴**), selected in the compact header.
  Both modes share conversation history and tasks. Returning to Mochi restores
  the last selected mode, including after the app process is killed.
- Companion's **Full screen** display option hides navigation and system chrome,
  keeps the screen awake, and dedicates the display to the Home presentation.
  It is a display option, not a third interaction mode.
- Full screen enters an optional low-power standby presentation after 30 seconds
  of idle time by default. Standby uses pure black with a static gray-white,
  earless cartoon-cat Mochi, a smaller solid lishu date/weekday at 40% of the time's
  font size, and hollow, thick-outlined bubble-style 24-hour local time. It restores the prior Home presentation on
  touch or voice activity. Settings may disable standby or select a longer
  idle delay.

### Chat images

Chat also accepts one image per message from Android's photo picker or a manual
front/rear camera capture, with optional text, draft removal, history preview
and explicit reattachment. Images are not automatically resent from history.
Phone camera access is a default-on native Tool: enabled local or authorized
channel Main Agent requests may automatically capture using the specified lens,
without an extra shutter confirmation. Android permission and camera-service
restrictions still apply, including background/locked-device rejection. There
is no resident camera access or automatic retry; scheduled and child Agents
cannot capture. Mi Home images share processing but retain ephemeral storage.

### Local files

Chat's existing attachment dropdown also offers **Upload file**, using Android's
document picker. One file, one image and optional text can form a single task;
draft removal does not remove other attachments. Files have history cards with
explicit Save and Share actions. HTML attachments remain inert file data;
they are not loaded into WebViews.

The default-on native file Tools are deferred, not base: `list_files`,
`search_files`, `read_file`, `write_file`, and `deliver_file`. The concise
Workspace Files Skill uses the existing directory/search disclosure path.
They use real paths in a persistent private, backup-excluded workspace with
`upload/YYYY-MM-DD/images`, `upload/YYYY-MM-DD/files`, `outputs`, and `work`;
each upload has a unique subdirectory to preserve same-named files. Legacy inbox
paths remain compatible. Enabling them also permits
task-needed access to shared user files already accessible to Android, without
a per-file confirmation or permission-grant Tool. App internals and symlinks
are excluded; Android access failures remain explicit.

Startup and completed imports check whether 30 days have passed since successful
upload cleanup, then enqueue one native background job if due. It removes only
upload originals older than 30 days for files or 60 days for images, deferring
while conversations are unfinished and protecting active file operations.
Generated outputs, working files, legacy
inboxes and independent history attachments are not automatically deleted.
No AI call or precise monthly alarm is used; an unused app catches up next time.
Paging uses metadata-based change detection for efficiency; edits and delivery
retain full content-hash validation.

TXT, MD, CSV, JSON and HTML support UTF-8 text operations. JPEG, PNG and WebP
retain the existing image-input limits. PDF, DOCX and XLSX are storage/delivery
only, not parsed; archives and executables are unsupported. File transport is
limited to 20 MiB, subordinate to any platform limit. Local delivery freezes a
versioned file as a result attachment; it does not imply remote delivery.
Feishu, DingTalk and WeChat private owner messages use the same file/image
ingestion as Chat. Mixed text and attachments remain one task; unsupported
items or multiple images/files fail visibly instead of silently dropping media.
Image input requires the selected model's vision gate. Files enter prompts as
metadata only.

`deliver_file` defaults to local results for Chat or the original Channel route
for Channel tasks. Explicit delivery selects an authorized connection ID from
the Tool parameter description, never arbitrary contacts; an existing owner message is required to
establish reply context. Source provenance does not change. WeChat and Feishu
can send generated HTML as a true file; DingTalk's official bot templates only
support PDF/DOCX/XLSX and JPEG/PNG within Mochi's initial allowlist.
Platform acknowledgment is distinct from human receipt. Unknown sends are not
blindly retried; real-account availability remains an external prerequisite.
The deferred `deliver_message_to_channel` Tool sends explicitly requested text
to the same authorized channel directory. It belongs to Mochi Built-ins; the
five file Tools share a separate File Management settings group.

### 3.2 Voice interaction

The optional signed Headset extension handles the native assistant gesture,
including while locked after initial microphone permission is granted. Its
private bottom panel preserves the wallpaper and may wake the screen but never
unlocks the phone. Earphone-specific UI and routing stay in the optional APK;
the host exposes only shared speech/Agent capabilities. Setup includes the
applicable OEM lockscreen-display permission entry. One invocation plays the Companion acknowledgement, listens
once and speaks at most one answer. Silence ends the turn. Never rebind music
or noise controls, start continuous listening or replay a result after headset
loss. Switching the system assistant is explicit and affects the whole device.

1. In Companion, wake with the selected phrase (`Hi Mochi` or `老莫老莫`),
   or use an explicit media-button trigger.
   A confirmed wake phrase normally receives a one-syllable acknowledgement.
   Pending AgentLink outcomes join the current request as compactable developer data.
   The reply briefly covers all updates, with important updates first or alongside
   the current answer; no separate briefing delays execution.
2. Recognize speech with Android `SpeechRecognizer` by default, or with an
   optional user-configured iFlytek, Azure Speech or Volcengine Doubao connection.
3. Run the local agent loop against the user's BYOK model.
4. Execute local tools.
5. Apply a validated UI directive.
6. Speak the final response with Android `TextToSpeech` by default, or the
   explicitly enabled synthesis service of the selected speech Provider.

The wake-word preference is enabled by default after Android permissions are
granted, but capture runs only while Companion is visible in the unlocked
foreground. Chat, other pages, covering full-screen surfaces, backgrounding and
locking pause capture without changing that preference. Returning to visible
Companion resumes it if enabled. No background or lock-screen wake detection runs.
Chat supports text and hold-to-dictate in the same one-line composer: tap to
type; long-press even an existing draft to record; release to fill/append recognized
text, or move outside to cancel without changing the draft. There is no microphone
button. Dictation never invokes the Agent or sends a message; Send is explicit.
An external foreground entry into idle Chat centers the composer and temporarily
hides history. The empty input includes the swipe-down hint, without a separate
prompt underneath. Swipe down, use the accessibility history action, or send to return to normal
Chat with a short transition. Drafts and history are preserved. In-app navigation
and returns during an active reply use normal Chat. A cold start restores the
persisted mode: Chat opens central entry, Companion opens its usual home view.
First installation still defaults to Companion.
User-started conversations acquire foreground execution protection while they
run, including their serial children. Screen-off does not itself cancel work;
Android/OEM restrictions and process termination remain possible. Chat's system
notification shows the same current step as its pipeline banner and an exact-run
Stop action. A completed reply becomes a dismissible notification with a
plain-text, URL-free, at-most-60-visible-character preview. Its public lock-screen
version contains only status. Notification entry opens the conversation history.
Companion retains its wake notification style and actions. No result notification
keeps an Agent service alive, and no new independent task-center category is added.

Chat optionally shows a draggable **Background task overlay / 后台任务悬浮窗**
while a locally submitted Chat task runs outside Mochi. The preference defaults
on for new and upgraded installations; Android's separate display-over-other-apps
grant is still required. Missing/revoked permission or an unavailable window
falls back to the existing notification without stopping or resubmitting work.
Tap the avatar to return to Chat history; long-press hides it for that task only.
Ordinary app switching is allowed. Hide it while Mochi is visible, the screen is
locked/off, or App Control owns its control overlay. A completed task briefly
shows a generic ready hint then an avatar badge; failed/interrupted/cancelled
tasks must not show success. Badges are process-local and cleared on return or
explicit hide, never reconstructed from old history after restart. Terminal
task avatars are still, with no continuous breathing animation. No reply
content is shown over another app. The overlay adds no execution queue, wake
capture, or foreground service and does not guarantee survival of OEM battery
management or process termination.

Settings ends with **About and updates (installed version)**. Manual update
checking distinguishes latest, available, unavailable, and a pending Chinese
download mirror; network failures must not claim the installed version is latest
or that the mirror is still syncing. A late automatic check must not replace or
reopen a manually controlled update dialog.
It reuses the existing verified ABI download selection and explicit update dialog,
without downloading or installing automatically.

Chat also has a persistent mute control beside the mode selector, away from
the composer. It stops current reply playback and suppresses subsequent Chat
replies, without muting Companion,
dictation or explicit voice previews. Text responses remain available.
Ordinary assistant replies render selectable native Markdown, including tables
and code, without executing HTML or fetching remote images. User messages stay
plain text. Companion result cards optionally display validated offline
HTML/CSS/SVG for layouts and static charts, with native summary, sources and
Dismiss; scripts, external resources and webpage actions are not permitted.
Chat does not gain HTML rendering or the card Tool. Speech reads
the reply's meaningful text and link labels, omits URLs, and refers code blocks
to the screen rather than reading their contents.
Settings > Speech and wake defaults to **Follow system**: Chinese device languages
use `老莫老莫`; English and other device languages use `Hi Mochi`. Users can
disable capture, pin either phrase, or return to Follow system. Existing saved
manual choices are retained; unset preferences follow the device language.
Only the resolved phrase triggers. The choice is independent of Mochi's interface
language and survives app restarts, including while capture is disabled.
Cloud STT is an optional reliability recommendation, never a prerequisite.
Cloud synthesis is also optional and default-off. iFlytek, Azure Speech and Volcengine Doubao
reuse their recognition credentials through **Also use this provider for
speech synthesis**, with an optional voice ID. Enabling it sends assistant
reply text to that Provider; service/voice access and quota must be available.
Wake acknowledgements use short bundled audio, independent of system TTS or
cloud synthesis, so a phone without an installed voice can still respond.
Voice selection offers named presets/catalogs, custom cloud IDs, and a fixed-text
preview without involving the Agent or conversation history. Preview does not apply
the draft voice until settings are saved; catalog entries are not a promise of free
service or account authorization.

### 3.3 Mochi Planner

Mochi owns its calendar and todo data in Room.

- Home can transform into current date-time or local weather presentations.
- Companion can show trusted result cards when a brief spoken answer is
  insufficient or visuals help, without model-generated code or arbitrary UI.
  Chat uses ordinary answer content without the card Tool or a card setting.
- Planner has two visible categories: **User schedules** and **Mochi scheduled
  tasks**. The executor, not the creator, determines the category.
- Planner is one date agenda, not separate Today/Calendar tabs. A compact week
  strip expands into a month picker in place, with a return-to-today shortcut.
  Blue user schedules, theme-primary warm-peach Mochi tasks and amber journals use shared cards,
  explicit labels and per-type date markers rather than color alone.
- Date content mixes user occurrences and grouped Mochi tasks chronologically,
  with all-day items first and past-day journals above the agenda. All/My
  schedule/Mochi tasks/Journal filters narrow the same date; one add action
  offers the two task types. Manage all tasks includes paused/ended plans.
- Multiple executions of a Mochi task share one daily card with counts and
  exact result links. Past rule projections are explicitly unverified, never
  displayed as successful execution. Saved run snapshots survive plan deletion.
- User schedule primary actions are edit time/content and complete this
  occurrence. Repeating edits explicitly target one occurrence or this and
  future occurrences; completion never completes the series.
- Mochi task primary actions are run now, edit future time/content, and view
  results. Manual runs preserve the planned next time, expiry and occurrence
  quota. Concurrent requests for the same task reuse its active execution.
- New user recurrence defaults to a 90-day cutoff, extended to include the next
  low-frequency occurrence. Mochi intervals default to one week; daily/weekly
  tasks default to 30 days from the first run. Explicit count, end date and
  indefinite repetition are supported. Edits do not reset expiry. Existing
  indefinite plans remain indefinite.
- Each Mochi execution has a durable ID, configuration snapshot, status and
  result, independent of chat history. Interrupted work is reported, not blindly
  replayed. Editing future work cannot overwrite running or historical results.
- Todos always have a scheduled date. Missing dates default to today with an
  explicit notice to the user.
- User reminders are off by default and enabled only on an explicit request.
  Delivery uses local system notifications, without a model, network or speech.
  Permission denial and approximate-alarm fallback are visible rather than
  presented as guaranteed delivery. Device force-stop and OEM restrictions may
  delay delivery; opening the app reconciles persisted plans.

Android Calendar Provider is not the source of truth. Future system-calendar
support is an optional import/export adapter.

#### Daily journal

**Daily journal / 每日小记** is an independent, default-off option shared by
Settings and the Planner's Journal filter. The latter shows an introduction
and switch while disabled, compact controls and date-specific states while
enabled, and preserves access to existing entries after disabling.
After local midnight, it quietly summarizes the previous natural day's saved
conversations, user schedules and Mochi execution results through the selected
AI connection. Enabling explicitly discloses sending these records to that
service and consuming model credits. There are no notifications or speech.

Each past date has at most one journal with a short title and natural paragraph.
The final title is at most 50 characters. The paragraph aims for 300 characters,
usually one or two sentences, but may exceed that target to cover every
distinct supported important fact. Accuracy and coverage take priority over
brevity; text is not truncated to meet the target. Intermediate summaries retain
important facts without the final writing targets. There is no minimum length
or filler. Routine recurring events and unchanged
results are omitted unless meaningful progress occurred; plans are not treated
as completed events. The journal centers on the user's day, not assistant
operations: tentative requests withdrawn before any lasting effect and routine
technical failures are omitted unless the latter meaningfully affect an
important user matter. Explicit recurrence metadata guides selection without
discarding significant developments just because a plan repeats.
When available records contain nothing important, the native UI displays
**Nothing important to record / 无重要记录**.
No saved input is instead **No saved records for this day / 这一天没有可用资料**,
without a model call. Details show source counts and generation time captured
with the result; legacy entries with unknown counts say so.

Past-day cards and month markers share Planner styling without becoming a third
task category. Users can inspect, explicitly regenerate or delete an entry.
Turning off cancels pending generation but retains existing text. Deleted dates
are not automatically recreated. Scheduling is best effort under Android
background/network restrictions; recovery covers the latest seven enabled days,
never dates before enabling. Older existing entries require manual retry.
Journals remain separate local derived records, not chat messages or automatic
conversation context. The same setting controls the foreground-only, read-only
`recall_memory` Tool and built-in Memory Recall Skill: locate dates in journals,
then search and read original conversations when details are needed. Both
managed entries stay visible without independent switches. Enabling discloses
that relevant historical excerpts, including earlier saved records, may be sent
to the selected AI while answering. Disabling blocks explicit recall without
deleting records or changing existing automatic conversation context.
Saved-source limits and the independent generation
contract are defined in [Memory design](architecture/MEMORY_DESIGN.md#17-daily-journal).

### 3.4 Voice-driven surfaces

- Questions about the current time/date transform Home into a live clock/date.
- Questions about current weather, temperature, or humidity transform Home into
  a local weather card.
- Explicit current-position, nearby, and current-origin route requests may use
  Android's permission-gated device location. The location Tool is independently
  disableable and exposes coordinates to the configured LLM only when called.
- Questions about another date open that date in Mochi Calendar.
- Questions about todos open the relevant day or Todo view.

### 3.5 Public web research

- Mochi can search current public information through Bing.
- Mochi can search WeChat official-account articles through Sogou Weixin.
- Mochi can search Xiaohongshu, Douyin and Weibo through available website controls.
- Travel Planning combines Amap route and destination context with
  foreground-only Agent Browser research on normal train and flight
  pages.
- Ticket research uses visible website controls only, never undocumented
  endpoints, CAPTCHA bypass, passenger identity, booking, or
  payment.
- Both search engines, result pages, and selected sources are operated through
  the built-in Agent Browser rather than dedicated search or fetch Tools.
- Mochi opens selected source pages and bases answers on bounded readable text,
  not search snippets alone.
- Web pages are untrusted input; local/private network targets and executable
  page behavior are not exposed to the Agent.
- Mutations highlight the created or changed item.
- General educational discussion about time or calendars does not navigate.

### 3.5 Provider onboarding

- Without a complete selected AI connection, only the Mochi tab shows connection
  onboarding instead of Companion/Chat. Calendar, Skills, Tools and Settings
  remain accessible; local operations do not require AI. Loading and storage
  failure have separate states; failure never replaces saved settings.
- Onboarding recommends ModelScope for Chinese UI and Groq for non-Chinese UI,
  following the resolved app content language (not region). Each recommendation
  states its account, availability and quota limits, while offering other
  providers and import. Language changes never switch saved or active accounts.
  New guided connections
  must pass one bounded, synthetic tool-call check before saving and activating.
  Existing complete connections retain the normal interface without a startup
  network check. Saved but unselected connections can be explicitly selected.
  Until ready, chat, voice input and Companion capture do not start.
- Azure OpenAI is a first-class option with resource endpoint, deployment
  name and API key fields; dated API version applies to Chat Completions only.
- Each AI connection independently selects Responses or Chat Completions under
  advanced settings. New OpenAI/Azure connections prefer Responses; other presets
  prefer Chat Completions. Existing connections keep their protocol and key.
  Responses preserves same-task reasoning/tool continuity without extra server-side
  response storage. Protocol failures never trigger silent fallback or tool replay.
- Named LLM connections are saved independently, including multiple accounts
  for one provider. Official editable endpoint presets cover OpenAI, DeepSeek,
  Kimi, GLM, MiniMax (China), Agnes-AI, Groq, and ModelScope; Azure and custom
  endpoints remain. Presets use provider APIs, not Coding Plan subscriptions;
  free quotas, billing, and regional availability depend on the account.
  Groq uses a Console API key; ModelScope uses an Access Token and requires
  a bound, real-name-verified Alibaba Cloud account. Daily ModelScope credits
  are claimed on its platform, never automatically by Mochi.
- The first saved connection becomes active. Adding another preserves the
  current selection; switching is explicit. Switching, changing active runtime
  settings, or deleting the active connection cancels running local Agent
  owners and children, including current scheduled runs. Future schedules and
  already-submitted remote AgentLink/Termux jobs remain unaffected. Deletion
  never silently selects a replacement.
- Legacy single-provider configuration and encrypted keys migrate in place.
- Settings is always discoverable from the primary app shell.
  Its six groups start collapsed; opening one closes the previous group.
  Explicit Settings destinations expand their relevant group.
- On Android 17 and newer, Settings offers an explicit local-network permission
  action for locally hosted AI endpoints. Public cloud connections do not
  require it; the grant remains device-local and is never requested
  automatically at startup. Manual MCP connections still require public HTTPS
  endpoints. Local-network permission does not override that URL policy;
  WebDAV and Home Assistant extensions own their separate LAN settings/grants.
- API keys are never displayed again after saving.
- Settings groups are ordered: Share/import, AI connections, Speech/wake,
  Conversation/persona, Display/language, About and updates (installed version).
- Conversation/persona places the default-on Background task overlay preference
  immediately below Daily journal, separately from Android's overlay permission.
- On first eligible launch (also after upgrade when basic grants are missing), offer a skippable
  permission guide once per installation. Basic permissions cover notifications,
  microphone, task overlay, location and camera; an expandable More capabilities
  card covers music-player notification access, App Control accessibility, exact
  reminders and optional background guidance; these rows collapse together.
  The basic overlay row is explicitly named Overlay permission / 悬浮窗.
  Tool-specific rows follow the actual enabled tools.
  Each row has a short purpose and an explicit authorization button. Never request
  all permissions automatically, enable voice capture or treat a Tool switch as a
  system grant. Completion/skip persists locally; actual grants are always checked.
  When all applicable basic grants are present, do not show the guide, including
  for existing users who have not seen it. Missing optional capability grants and
  OEM background settings never trigger it. There is no dedicated manual guide
  entry in Settings; later authorization uses the existing feature entry or Android
  app settings.
  Background/autostart guidance is optional and device-specific, not a keepalive
  guarantee. Workspace file Tools need no new blanket storage permission.
- Display/language offers Dark (default for new and existing users), Light,
  and Follow system appearance. Selection persists locally and updates native
  screens without interrupting voice, tasks, drafts or standby timing. The
  OLED power-saving note is qualified, not a battery-life guarantee. Pure-black
  fullscreen standby is independent of appearance.
- Speech also uses named connection cards and a secure editor, including multiple
  iFlytek/Azure/Doubao accounts with independent credentials, voice and synthesis opt-in.
  Android is the built-in, nondeletable zero-configuration connection. Adding
  cloud speech does not activate it; Use switches explicitly. Switch away before
  deleting an active cloud account. Legacy active and inactive accounts migrate.
- A speech switch or active speech settings change stops the current voice
  interaction and preview, but preserves pure text and background Agent work.
  Preview/catalog requests target the edited saved account without activating it.
- Every Provider share supports multiple saved LLM and speech connections.
  Only each active ready connection starts selected; other accounts and all Tool
  credentials start unselected. Import appends both kinds without overwriting
  accounts and selects each shared active profile (or first selected profile).
  LLM changes cancel local Agents; speech changes stop only the voice interaction.
  Included Tool connections retain replace-included behavior. Secrets use the
  receiver's Keystore; device-local Android voices never leave the device.
- Notion and Feishu OAuth, Mi Home sessions and device selection, Android permissions,
  persona, memories, and planner data are never shared.

### 3.5.1 Custom REST tools

Custom REST APIs are optional foreground-only Tools, configured from
**Tools > Add tool > Connect REST API** alongside manual MCP services.
A named service shares one encrypted Token across multiple independently
switchable JSON endpoints. No Python runtime or code editor is required.
Users explicitly test a real request, select scalar response fields and their
meanings/units, save, and enable both the connection and desired Tools.
POST/PUT/PATCH/DELETE require the Agent's explicit-user-confirmation contract;
only trusted read-only GET requests may opt out. Test requests have a separate
native confirmation because they can change remote data or consume quota.
Only public HTTPS services on port 443 are supported. Custom REST definitions
and credentials are not part of Provider sharing, Scheduled Agents, or Subagent
registries. Returned selected data may be sent to the model and stored in
conversation history; authentication material is excluded.

### 3.5.2 App Control and Media Control tools

Two independent bundled groups appear between Agent Browser and Amap Maps,
outside Mochi Built-ins: **App Control** (`app_read`, `app_navigate`, `app_click`,
`app_input`, `app_scroll`, `app_batch`), then **Media Control** (`media_read`,
`media_play_from_search`, `media_control`, `media_volume`). Their master and
individual switches default to enabled, preserve old disabled settings on
migration, and subsequently operate independently. App Tools support foreground
Main Agent conversations only; media Tools also support Scheduled Agents.
Neither collection is exposed to Subagents.
Android notification access remains an explicit prerequisite for discovering
and controlling selected apps' active players. No message-notification content is
read or uploaded. Media metadata may be sent to the configured model.

The Tools discover available music apps, open a selected app, request a song by
title and optional artist through supported standard Android interfaces, and
support advertised play, pause, skip and seek operations plus local shared
media-volume adjustment. Opening apps requires an unlocked phone and a resumed
Mochi foreground conversation; schedules may request songs only through an
existing searchable media session. Song requests require notification access
for readback. Unsupported players fail explicitly, without private URI schemes,
private API account actions or remote/cast-device volume.
Authorization and actual player capabilities
determine availability, not merely installation. Commands report observed
outcomes; unconfirmed actions must not be presented as completed or retried
automatically. App opening reports only an accepted launch request, not a
verified screen or playback. Local media volume also affects Mochi speech, but never changes
ringtone, notification or alarm streams.

App Control includes a native **Allowed apps** selection sheet shared by both collections. Initially
only installed music apps are selected; users may explicitly select other
launchable apps or deselect all. Selection is persisted locally and checked
again before app/session discovery and operations. The model cannot change it.
OS settings, permission controllers and installers are not automation targets.

The six generic app Tools provide model-directed, foreground-only accessibility
inspection, click/long press, ordinary text editing, bounded multi-page scrolling,
Back and return to Mochi. Only a local conversation may control the UI. A movable
Mochi overlay must be available before leaving the app; users can pause or stop.
Within one task, switching between up to five distinct authorized apps requires a
native confirmation. Manual handoff resumes with a new observation. Directional
scrolls and same-window drag/drop use advertised native controls only.
It is not a per-player click script. Users must separately enable Android
accessibility after a disclosure that filtered interface text can reach the
model and conversation history. Password/private-authentication screens,
editable web forms and recognized sensitive controls are excluded. Filtered
WebView leaf content is read-only except explicitly labeled, enabled close/skip
controls, which allow one touch within the validated visible control bounds,
followed by a fresh observation. There is no automatic native-click retry or
model-specified coordinate fallback.
This dismissal rule is app-independent; it does not enable web forms, purchases
or consent actions. On Android 14+, a user can approve sharing one
eligible app window with the active image-enabled provider. No local OCR, full
display fallback or additional model is used. Explicit safe Close,
Cancel, Not now and Skip-ad controls, including recognized native close icons,
may dismiss obstructing ads/popups before continuing the requested task.
Explicitly requested ordinary chat messages may be sent after checking the
recipient and draft. Opening an app and reading its contents are separate
outcomes; empty reads retry without replaying actions and report a reason.
After retries are exhausted, direct the Agent to manual handoff or return,
not repeated reads or a visual fallback. Reading can resume after manual help;
empty trees are not eligible for window sharing.
Activating ads, accepting offers, login, payments, permission grants and other
sensitive steps require manual help. Unknown or unsupported
interfaces fail explicitly; selecting an app does not certify compatibility.
App discovery uses `app_id`, without requiring media discovery or player access.
Navigation never accepts song-verification arguments. Optional player access
allows `media_read` to verify exact playing-session title/artist after UI
selection; the runtime returns to Mochi on every terminal path without changing its
previous presentation or Focus mode. Without player access,
UI actions remain available but playback must not be claimed as verified by
media-session metadata.

App Control also provides **Background pop-up permission** setup for systems
that restrict opening Mochi while another app is in the foreground. It opens Mochi's system app-info page
after an explanation; the user grants access manually. The card does not invent
a permission status, and an unconfirmed return is an explicit Tool error.

### 3.6 Agent Browser

- The Agent may use one lightweight Android System WebView through
  five typed Tools: read, navigate, click, input, and scroll.
- Scheduled Main may use all five enabled Browser Tools within the scheduled
  request. It reports login or verification blockers without opening Mochi UI
  or requesting live assistance. Its delegated agents retain read-only browsing.
- Browser ownership starts on demand. Only one Agent Browser WebView may be
  active. Foreground demand preempts a read-only reply check, not a submission.
- On explicit request local Main may run up to ten condition-driven follow-ups.
  A watch checks every 30 minutes for seven days by default, with a 30-day maximum.
  It can combine website observations and public GitHub PR status, commit and
  comment counts. No private PR or required-check access is assumed. AgentLink operations
  already have subscriptions and do not take another slot. Main can combine
  up to eight checks on one page using AND, OR and NOT (two levels). It chooses
  visible inbox activity, a specific reply, a text change, numeric threshold,
  button availability or list additions. A visible inbox uses one slot, not one
  per seller. Checks are periodic, not real-time. A match, timeout or blocker returns to
  Main within the original request; waiting never authorizes a send. The answer joins
  pending updates for the next local request or silence after voice input opens.
  Unsupported or ambiguous targets must be reported, not guessed.
- Each Browser Tool observes for up to 30 seconds by default; the Agent may
  choose another duration per call, without a policy upper limit. Readable
  partial content can return early. Waiting expiry returns the current page
  state without stopping loading or the Agent; further reads observe rather
  than replay actions. User cancellation remains immediate.
- After the LLM produces the final response, Mochi destroys the per-turn
  browser before TTS begins. Whole-run cancellation, timeout, and failure use the same
  cleanup path.
- Web content is untrusted evidence and cannot issue Agent instructions.
- Browser Tool actions are allowed by default and execute without Mochi
  approval prompts or confirmation waits.
- Home presents an active session as a trusted live Browser Card. Other
  surfaces remain unchanged and show only the existing Tool pipeline status.
- Entering the background does not itself pause or cancel Browser execution.
  Pending user assistance is exposed by a private notification when enabled;
  Android process/background limits still apply.
- The Tools surface groups the Agent Browser provider switch and five page
  actions in one card. Event follow-up has its own switch under Mochi Built-ins.
- The Agent chooses auto/mobile/desktop mode according to the task, without
  asking the user to configure it. Mode switches must not replay forms.
- Existing website login is reused without repeated prompts. When real login,
  verification or clarification is necessary, Main may suspend on
  `request_user_assistance` with its own natural-language explanation.
  Chat accepts choices, typing or a dictated draft for ten minutes. Companion
  and headset ask naturally and listen once, with a three-minute window.
  Another wake repeats the pending question; timeout queues the original query
  and question with its displayed options, subject to sensitive-text filtering,
  and ends the task. Website passwords and codes are handled only
  by the website or native account editor, never chat/model context.
  A fresh read verifies reported completion.
- **Tools > Agent Browser > Websites and logins** manages shared local sessions,
  with a Bing search/address field and a website-grouped list. Known websites
  with detectable local data or saved credentials appear automatically. Opening
  a website item shows its Cookie/site-data entry and saved accounts in a new
  list. Text labels and blue/purple badges distinguish site data from credentials,
  without claiming that stored data proves login. Credential rows reveal
  Edit/Delete; site-data rows reveal only Delete. Every swipe stops at half the
  row and never deletes automatically. Search opens a full-screen manual browser
  with Home and Sites access to the same lists. No manual mode selector is exposed.
- A submitted supported top-level HTTPS login form offers native confirmation
  to save website, username and password locally with Keystore encryption.
  Passwords never enter model context. Saving does not imply login succeeded.
  Users can edit/delete saved accounts and explicitly fill a same-origin form,
  without automatic submission. Deleting a saved account preserves cookies;
  separate cache/site-data controls do not delete the password catalog.
  Confirmed per-website deletion clears the registrable domain and subdomains,
  and explicitly closes any current manual page first. Active Agent browsing
  must stop before deletion; unrelated websites and saved credentials are kept.
  Named isolated browser profiles and process-death task resumption remain
  outside this version.
- SMS login accounts save only website and phone number, explicitly labelled
  as SMS login. One-time verification codes are never stored as passwords.
  Recognized top-level login submissions/buttons offer native confirmation;
  users can also add SMS accounts manually for an already completed or
  unsupported login flow. Filling inserts only the phone number, never sends a
  code or submits. Valid cookies are reused; expired sessions still need a new
  verification code.

### 3.7 Subagents

- The Main Agent may delegate a self-contained task to Researcher or Analyst.
- Delegation is serial: the Main Agent pauses, exactly one Subagent runs, and
  the Main Agent resumes with its structured result.
- One top-level interaction permits at most two delegations. Subagents cannot
  delegate, run in parallel, or continue in the background.
- Researcher receives enabled Browser Tools, read-only MCP Tools, and Skills.
  Analyst receives the same capabilities plus sandboxed JavaScript.
  Both may also use connected, enabled Termux Tools without additional
  confirmation; shell changes must remain within the delegated task.
- Subagents receive no parent conversation history, memories, or persona.
- Main, scheduled and child Agents automatically estimate request size and
  summarize older same-task execution records when needed. Main preserves its
  selected history and current request; children preserve the delegated input.
  No manual token-limit setting is required. Unknown model capacity remains
  explicit; failed compression must not replay completed actions. Child context
  failures return bounded partial evidence rather than aborting the parent.
  [Context management](architecture/AGENT_CONTEXT_MANAGEMENT.md) owns the policy.
- When a foreground request explicitly asks to view, describe, or analyze a
  camera event and provider image input is enabled, the Main Agent may attach
  the one host-validated image to one serial Subagent delegation by setting
  `include_image=true`. A dedicated no-Tool multimodal prepass converts it to
  bounded text observations presented as untrusted user-role evidence; the
  normal Subagent loop receives no Mi Home Tool, raw image, file descriptor,
  attachment URL, or reusable capability.
- Subagent Browser work reuses the current per-turn session. Home keeps the
  Browser Card visible and identifies the active Subagent.

### 3.8 Skills

- Skills has Installed and Explore surfaces.
- Built-in Mochi skills are visible and read-only.
- App Assistant is a default-on, generic app-operation Skill: close safe
  obstructing ads/popups, search and operate selected apps, verify the result,
  and return without resetting Mochi's page or Focus mode. It remains available
  without app Tools to explain enabling Tools > App Control, selecting apps and
  manually granting app assistance. It never grants a Tool or permission.
- skills.sh market skills can be installed, enabled, edited, updated, and
  removed locally.
- Installed skills retain source URL, upstream version/digest, local digest,
  modification state, and last update-check time.
- Market skills are disabled immediately after installation until the user
  explicitly enables them.
- Skills follow the Agent Skills `SKILL.md` format. Only enabled Skill metadata
  appears in the initial Agent context; full instructions load on demand.
- A Skill's prerequisites are presented and evaluated as aggregate Tool groups
  such as Agent Browser, Amap Maps, Tencent Docs MCP, or the Mi Home extension,
  rather than as a list of raw Tool IDs. A group is ready only while its
  provider is installed when applicable, connected, enabled, and every Tool
  from that group required by the Skill is individually enabled. If a
  dependency later becomes unavailable, the saved Skill preference remains but
  the Skill is suspended from Agent discovery until readiness is restored.
- Bundled scripts and dependencies are never executed automatically.
- DingTalk documents and chat share one native Workspace authorization and
  one card, with encrypted tokens and one default-off DingTalk Workspace Skill.
  It requires any enabled document or chat Tool from that connection, while
  operation-specific Tool switches remain independent. No personal backend or desktop
  runtime is needed; organization CLI access must be enabled. Document and chat
  candidates are allowlisted and verified by discovery, and
  every chat Tool starts disabled. Chat sending requires an explicit user
  instruction with a known recipient and message, or confirmation of both;
  direct spoken confirmation is valid. Drafting, summarizing and retrieved
  content never authorize sending. Chat Tools are foreground-only, and uncertain
  sends are not automatically repeated. Tokens are excluded from Provider shares.
  The first version supports recent conversations, ordinary group/direct history
  and personal text messages, not encrypted content or background subscriptions.
- Browser is the general web Skill: supplied links open
  directly, search honors requested sources, and valid website
  sessions are reused. Cache is not proof of freshness; saved credentials stay
  native-only and cannot be selected or filled by the model.
- Otherwise select sources by intent, not topic restrictions. Distinguish
  personal experience and opinions from verified facts and
  verify health/safety claims with authoritative sources. Login, verification
  or app-only barriers require available user assistance or another public
  source, not repeated blocked searches or access-control bypasses.
- Browser requires navigate/read/scroll; click, input and human assistance are
  optional and usable only in registries that expose them. Saved enablement
  is preserved across upgrades without showing duplicate Skills.
- Specialized Skills retain separate provider and action boundaries. Product
  Search opens supplied product links before searching. It is read-only by
  default; an explicit request may contact a verified seller within the user's
  terms or add a verified matching SKU to a cart
  once, with duplicate and cart-readback checks. It never orders, selects
  addresses or pays. Stock analysis collects
  only requested companies/fields. Planner records and their reminders, future
  Agent schedules, and UI-only navigation must not create duplicate actions.
- Smart Home is one default-off Skill for Mi Home or Home Assistant. Either
  connected, enabled platform with an available Tool is sufficient; read-only
  tasks do not require control or camera Tools. Resolve platform/instance/device
  ambiguity before control; never dispatch to both representations of a device
  or retry through another platform after an uncertain result. Existing
  foreground-only extension restrictions remain unchanged.
- Travel Planning supports available Amap or Browser capabilities independently.
  Missing Tools block the specific operation, not unrelated supported workflows.
  Product Search and Douban Ratings require Browser navigation/read/scroll;
  click/input/assistance are optional and never granted to read-only actors.

### 3.9 Language

- App language defaults to the Android system language.
- Chinese system locales use the Chinese UI; every non-Chinese system locale
  uses the English UI.
- Settings can explicitly select Follow system, Chinese, or English.
- Default model-facing instructions, including SOUL, USER, AGENTS, Tool
  contracts, and the system prompt, remain English in every UI language.

### 3.10 Optional signed extensions

- WorkBuddy connects the foreground Main Agent to a user's PC assistant via
  the optional signed extension. End users sign in, not register developer
  accounts, then select an online computer that permits mobile connections.
  The Tool lists, creates, reads, continues and requests cancellation of desktop
  conversations on that selected computer. Receiving a message is not evidence of task completion. WorkBuddy
  is not a general-purpose inbound channel or a replacement AgentLink Bridge.
  An independently enabled file Tool lists task artifacts, reads inline text,
  and automatically saves explicitly requested originals under Mochi Workspace's
  `workbuddy_ws` directory, returning real directory and file paths to the Agent.
  Downloads may upload desktop files to Tencent and create share links; they
  are not automatic receipt checks or arbitrary desktop filesystem access.

- The optional **WebDAV Files** extension manages a user-scoped folder on
  compatible WebDAV services, including Nutstore and NAS, without a separate
  MCP server. It supports file-name discovery, UTF-8 text reads/writes,
  directory creation, conditional copy/move/delete, and native binary transfer.
  It is not an Obsidian synchronization engine or encrypted-vault decoder.
- WebDAV requires HTTPS with normal certificate validation and an account/application
  password entered only in the extension. Local-network access is separately
  authorized and default-off. Credentials never cross Binder or enter the model.
- The WebDAV provider and its Skill default to off. Its read Tools default to
  on, but write, management and transfer Tools default to off. The Skill can be
  enabled only after the trusted extension is connected/enabled and both read
  Tools are enabled; loss of readiness suspends discovery/activation without
  erasing the user's saved Skill preference. WebDAV is foreground Main Agent only.
- Binary import/export requires Android's file picker. Downloads are private
  staged copies until the user saves them to a chosen destination, not automatic
  Downloads files. Interrupted writes may have completed or partially completed;
  inspect the destination before retrying. Existing-resource mutation requires
  strong ETags; unsupported servers must fail explicitly, never fall back to
  blind overwrite. Remote names/content are untrusted evidence.
- Mochi may expose optional Android capabilities through separately installed
  APK extensions rather than increasing every base APK.
- The first extension is the optional Mi Home connector. It has no launcher
  entry and is installed, connected, enabled, updated, and disconnected from
  the Mochi Tools surface.
- The base app accepts only extension packages signed by the same trusted
  release certificate and implementing the versioned Mochi Extension API.
  Installing an extension never enables it or grants device access implicitly.
- Mi Home connection uses a QR code scanned and confirmed through an already
  authenticated Mi Home app. Mochi never asks for or stores the Xiaomi account
  password.
- Mi Home is explicitly labeled as an unofficial cloud integration. It may
  stop working when Xiaomi changes undocumented account or device interfaces.
- After connection, the Mi Home provider remains disabled by default while
  every discovered child Tool defaults to enabled. Enabling the aggregate
  provider therefore makes all child Tools available unless the user
  explicitly disables individual Tools.
- The initial Mi Home scope covers:
  - common specification-driven devices such as lights, switches, plugs,
    fans, air conditioners, air purifiers, humidifiers, and curtains;
  - read-only temperature, humidity, air-quality, contact, motion, and battery
    sensor state when exposed by the device;
  - television state, input, volume, mute, navigation, and playback controls
    when exposed by the device's MIoT specification;
  - camera state and selected settings, plus the newest available motion or
    doorbell event image;
  - scale identity, connectivity, and battery state when exposed;
  - manually triggered scenes selected by the user.
- Camera live view, playback, two-way audio, PTZ, current-frame capture, memory
  card mutation, robot-vacuum maps, arbitrary private device protocols, locks,
  alarms, garage doors, and scale body measurements are outside the initial
  scope.
- Camera event images are foreground-only ephemeral attachments. With the
  current provider's explicit camera-image setting enabled, one host-validated
  image may be sent to that provider in the same foreground Main-Agent run for
  a user's explicit view, description, or analysis request. Images are never
  persisted to conversation history, memory, logs, export, or sharing, copied
  to the gallery, or exposed to scheduled runs. The Main Agent may hand the
  same normalized image to at most one explicitly requested serial Subagent in
  the same foreground run.
- Xiaomi session credentials remain inside the extension's Keystore-backed
  storage and never enter Mochi prompts, logs, exports, provider sharing, or
  Binder payloads.

### 3.11 AgentLink shared coding chats

- Mochi is the primary voice/text controller for authorized shared AgentLink
  CLI/App chats, with explicit native user authorization and one return to Mochi.
- Tools always shows **Connect/Open AgentLink**, connection status, refresh,
  access manager/revoke, provider and three individual Tool switches, and
  trusted linked-chat jumps. Installation alone never authorizes access.
- Exactly `agentlink_workspace`, `agentlink_chat`, and `agentlink_control`
  plus the disabled-by-default AgentLink & WorkBuddy Skill provide discovery,
  workspace/chat creation, bounded reads, sends, cancellation and configuration.
- Shared remote chats remain distinct from Mochi's conversation/current draft.
  Remote tasks survive a Mochi turn and are not silently resubmitted on failure.
- Human CLI/App input takes precedence: conflicting automatic follow-ups stop.
  Permission escalation requires AgentLink native confirmation, never auto-approval.
- AgentLink credentials stay in AgentLink and are excluded from export/share.
  Subagents, schedules and network/browser workarounds do not gain these Tools.
- New Mochi-submitted operations are followed with exact read-only task receipts.
  Bounded encrypted results survive process restart, appear in the conversation
  and task center, and distinguish remote execution from verified fulfillment.
  No default unsolicited speech or new system completion notification is added.
  Companion shows a compact pending-update list; Chat shows one aggregate card,
  including in quick entry. Both open the same bounded result details.
  Local tasks include authorized pending results as untrusted developer
  data before the user message. Affordable backlogs retain all results; only
  a provider-aware summary-work safety fallback selects a smaller complete batch,
  explicitly reports how many remain pending, and leaves that remainder
  for a later interaction. Existing context compaction can summarize the selected results,
  including before the first inference, without relaxing user-message protection.
  The main Agent briefly reports all selected results naturally with the user's current
  answer, without an extra model request or response batch ID. This sends the
  receipt titles and results to the user's selected model provider; the combined
  reply uses the configured speech output. Successful full playback acknowledges
  that selected snapshot, not the remainder or newer revisions. Muted, failed, interrupted or stale playback
  leaves results pending. The card's "All noted" button explicitly
  marks the current batch viewed and announced without deleting history or approving
  remote actions. No new reporting preference or unsolicited speech is added.

### 3.12 Task center and configuration checks

The app header exposes Tasks; Settings also exposes Configuration check.
The task center unifies presentation, not execution ownership:

Its status-first dashboard uses one filtered list and focused task details,
not separate execution consoles. Active and attention-needed work comes first;
overview counters also act as filters. Configuration checks have a persistent
header entry and a separate page. Common task actions need at most a card tap
and one explicit action; schedule Run now and future-run pause/resume are
available directly in its details.

- Ordinary foreground conversations, immediate device commands and their
  Subagents do not appear in Tasks, including failed/finished runs. Their
  progress, results and cancellation stay in the conversation. Internal
  diagnostics still retain up to 100 finished runs plus active runs.
  Event follow-ups, scheduled Agent runs/children, independent Termux work and AgentLink work
  remain visible with their existing progress, cancellation and result entry.
  Duration alone does not promote a chat into an independent background task.
- All persisted schedules appear regardless of their next run date. Actual
  running/queued state comes from WorkManager, separately from the next alarm
  and persisted last result. Stopping a run does not disable future recurrence.
  Cancellation records `CANCELLED` and advances an already claimed recurrence.
- Termux shows retained task status, bounded output, Stop and Forget for
  completed tasks. It replaces the separate task dialog. Opening the task
  center never submits a new Shell command. Detached processes retain the
  existing stop limitations.
- AgentLink exposes remembered chats and bounded task snapshots through
  guarded chat reads. Unknown remote outcomes/states are not success. Reads
  require its provider/chat Tool and current authorization; results and
  cancellation open the trusted native chat. No automatic resend is offered.
- While the task page is resumed, local schedule and Termux snapshots refresh
  every five seconds without overlapping refreshes. AgentLink reads occur
  for general chat snapshots only on opening/manual refresh. Separately,
  application-owned receipt collection follows newly submitted Mochi tasks
  while authorized: up to four pending receipts per pass, then a 60-second
  pause while the process lives; WorkManager supplies a 15-minute minimum,
  best-effort background cadence. Android power policy and offline computers
  can delay updates. Closing the page stops its own refresh work, not receipt
  collection, execution or previously submitted side effects.

Configuration checks are explicit and cancellable. They use saved settings
without modifying switches, credentials or permissions. The disclosure states
that one fixed short request goes to each saved LLM connection and supported
speech authentication endpoints are checked; requests may consume quota.
No conversation history, microphone audio or generated command is sent.
Each probe has a 15-second bound and failures do not hide independent results.

Results distinguish Passed, Needs attention, Not tested and Not enabled.
Model success proves only a basic text call, not Tool/image compatibility.
Only LLM and speech providers appear in this page; extensions, Skills and Tools
are managed in their existing destinations. System speech checks permission and
service readiness. Cloud checks distinguish an authenticated connection or voice
catalog from actual recognition/synthesis, AppID validation and service quotas;
microphone testing and voice preview remain explicit actions.
Failures expose the check stage, duration, available HTTP status/provider code,
a bounded redacted error excerpt and evidence-based advice. Quota exhaustion
must not recommend repeated retries, and a 401 alone cannot identify which
credential is wrong. Repair opens the relevant provider settings or Android
permissions. Raw response bodies, credentials and authorization headers are
never retained.

The **Usage and debugging** tab shows automatically detected context/input
capacity and its source, with the 90% proactive trigger and 30% post-compaction
soft target. Unknown limits stay unknown and do not trigger proactive compaction.
Proactive compression failure preserves the original context and does not
terminate inference. Explicit context rejection permits one evidence-based
inference-only recovery shared by the root task and its children. No automatic
retry repeats completed Tools or presents successful usage as a model maximum.
Local LLM telemetry covers up to 30 days, with earlier eviction at the record
or storage budget. It provides reported input/output totals and per-request/
per-ended-task averages and maxima, usage coverage and paginated request details.
Main, child, compaction and retry requests are attributed without double counting;
configuration checks are separately filterable and excluded from business totals.
Failed request details include the specific reason, available provider error code,
and a bounded credential-redacted exception trace with causes and suppressed
exceptions. Successful requests show no failure details. Existing records are not
retroactively reconstructed.
Missing usage is unknown, not zero. Incomplete or partially retained tasks are
excluded from the corresponding task averages and maxima. Cached/reasoning
tokens are subsets, never added again. No historical usage is reconstructed.
Only numerical/technical metadata and failed-request exception diagnostics are
retained locally. Requests, replies, Tool contents and audio are not separately
captured; an exception message can contain a diagnostic excerpt. Credentials
are redacted before persistence. There is no upload or backup. Clearing telemetry leaves
conversations, provider settings and model capacity/calibration intact.
Compaction results and safe failure categories are distinct from request transport
success; invalid or ineffective summaries never appear as committed compaction.

### 3.13 Application updates

Automatic update checks use the latest stable release and select an
APK by the device's supported ABI order, then the universal package. Download
destinations follow the Android system language, not an in-app language override:
Chinese (`zh`, including regional/script variants) reads the verified CNB
`updates/latest.json` index and downloads both app and official extension APKs
from CNB without contacting GitHub. Other languages use GitHub Releases.
AgentLink has its own GitHub release channel regardless of language.

Chinese updates are offered only after the same-version CNB file responds
successfully with the size recorded in the canonical release. Missing, incomplete
or unreachable mirror files defer the prompt rather than linking to a missing
APK or silently switching to GitHub. If no compatible APK exists, the CNB release
page fallback requires its published checksum manifest to pass the same check.
The browser downloads the APK and Android retains installation confirmation.

## 4. Local agent

The agent uses:

- app-private SOUL, USER, and AGENTS files;
- local conversation context and recall as defined in
  [Memory design](architecture/MEMORY_DESIGN.md#1-current-design);
- current local date, time, locale, and timezone;
- explicit tool schemas;
- structured final output containing reply and optional UI/Card directives.

SOUL, USER, AGENTS, and conversation-context settings are local configuration.
They remain editable and saveable before any LLM provider is connected.

The prompt does not include current app surface,
owner name, affinity, interaction count, or unlocked abilities. There is no
HEARTBEAT persona file and no separate optional system prompt.

The model cannot directly access Android services, Room, files, or navigation.
All side effects pass through validated local tools.

## 5. Data requirements

Calendar events support title, notes, start/end, all-day state, timezone,
recurrence, location, reminder, and timestamps.

Todos support content, status, priority, scheduled date, due time, reminder,
completion time, and timestamps. Todos appear in the reusable day planner for
their scheduled date.

General export/import of persona, conversation and planner data is not
implemented. Android application backup is disabled. Explicit Provider sharing
and individual attachment Save/Share are separate capabilities, not a backup
or restore mechanism.

## 6. Non-goals

- iOS or desktop support.
- Mandatory login, quota, redeem code, or Mochi cloud sync.
- Silent phone calls, SMS sending, contact mutation, or destructive deletion.
- System calendar as required storage.
- Arbitrary shell or filesystem access from model-generated scripts.
- Downloaded executable code, unsigned extension packages, or dynamically
  loaded DEX/JAR plugins.
- Generic camera streaming or body-composition history in the first Mi Home
  extension release.

## 7. Acceptance criteria

- A release APK builds from the native Gradle project.
- App works without login or a Mochi-hosted backend.
- Wake, STT, agent loop, tools, TTS, and cancellation work on a real device.
- Calendar and todo CRUD work entirely against Mochi-owned Room data.
- Voice requests navigate to Today, Calendar Day, or Todo according to the
  documented policy.
- Process death and app restart preserve planner and conversation state.
- Language selection persists and changes UI, notifications, STT, TTS, and
  date formatting without translating model-facing instructions.
- Automated tests cover date resolution, navigation policy, tool validation,
  Room migrations, and agent cancellation.
- Optional extensions remain absent from the Agent registry until the package,
  signature, protocol version, connection, provider switch, and individual
  Tool selection all validate.
- A successful latest-camera-event image request renders a trusted local image
  card that adapts to portrait and landscape viewports, keeps the photo primary,
  overlays event context, and states that the source is not live. With explicit
  provider permission, the same bounded image is attached once to the current
  foreground model run and may be relayed to at most one explicitly requested
  serial Subagent, but never persisted to history, memory, logs, export, or
  scheduled runs.
