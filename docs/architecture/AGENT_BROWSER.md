# Agent Browser

## 1. Goal

Mochi may create one lightweight Android WebView for an Agent turn.
The Agent controls it only through typed Tools. It cannot execute arbitrary
JavaScript, CSS selectors, coordinates, or AccessibilityService actions.

The browser uses the installed Android System WebView. Mochi does not embed a
second Chromium runtime or copy a third-party browser codebase.

## 2. Tool contract

The initial Tool set is intentionally small:

| Tool | Responsibility |
| --- | --- |
| `browser_read` | Return the current bounded semantic page snapshot |
| `browser_navigate` | Open an HTTPS URL, go back/forward, or reload; select `mode=auto/mobile/desktop` |
| `browser_click` | Click a current snapshot element reference |
| `browser_input` | Type text, select an option, or send a supported key |
| `browser_scroll` | Scroll the page or a referenced scrollable element |

Each Tool returns a fresh `mochi-semantic-v3` snapshot when available, or an
explicit current-page observation with `snapshot_available=false`. Cached
snapshots are marked `snapshot_fresh=false`; they are not fresh evidence.
`browser_read` is needed for the initial observation, recovery after user
interaction, and pages that change without a preceding Agent action.

All five Tools accept an optional integer `wait_seconds`, defaulting to 30 on
every call. Zero returns immediately with available state. There is no policy
upper limit; values must be non-negative and representable in milliseconds.
The observation returns early when bounded readable content or page state
changes, including partial content while loading. An unchanged page is sampled
locally without model polling, with at most one outstanding page operation.

Expiry returns `observation_status=waiting`, not `TIMEOUT`. It does not stop
loading, destroy the page, cancel the pending read, or replay a submitted action.
`browser_read` continues observing that same page, including a response arriving
after a previous observation window. Native URL/title/loading metadata remains
available when no snapshot responds; unavailable/cached snapshots are explicitly
not proof that the renderer is responsive. The browser card retains the actual
loading state instead of reporting load completion after a partial snapshot.

`action_pending` and `action_outcome=unconfirmed/acknowledged` distinguish a
dispatched operation from its acknowledgement, not business success. A pending
observation must be consumed by `browser_read` before another click/input/scroll;
none is automatically replayed. Explicit navigation abandons the old observation
without undoing submitted actions. Document changes discard old snapshots;
late callbacks cannot overwrite a new document. User cancellation/turn closure
release pending observations and renderer termination fails them immediately.
Human assistance cancels background observations and drops cached snapshots.
It does not stop WebView loading: pending scripts, frames and page requests must
continue so the page remains functional under user control. Only Agent
observations and operations are paused; handoff does not reload or replay the page.
Browser handoff requires first observing a pending mutation, so a queued action
cannot overlap user control; an answered handoff always requires a fresh read.

Agent snapshots combine viewport-scoped Markdown for reading with a separate
`interactive_elements` list containing roles, accessible names, states, bounds,
and opaque references. Markdown never becomes the user-facing browser UI and
does not contain actionable selectors. The Home card continues to render the
original WebView.

Element references are temporary and session-monotonic. A surviving DOM node
keeps its reference across reads and scrolls. A replaced or removed node becomes
stale, navigation starts a new document generation, and an old reference is
never reassigned to a different element during the turn.

The browser does not expose tabs, screenshots, file upload, standalone sleep Tools,
schema extraction, JavaScript evaluation, CSS/XPath selectors, or coordinate
input.

`auto` uses the exact host's remembered mode, otherwise desktop, for both Agent
and manual browsing. Explicit mobile/desktop choices still win; saved catalog
entries with an omitted `lastMode` decode as mobile. Mochi chooses
the presentation without asking users to configure it. Desktop
mode derives its UA from the installed Chromium version, requests a wide
viewport (980 CSS pixels), and sets desktop client hints when supported.
It remains Android WebView, not desktop Chrome or an anti-detection bypass.
Mode changes invalidate references, are limited to four per turn, and cannot
follow page interaction; reload is also blocked after interaction to avoid
replaying submissions. Back/forward remain available after interaction and
accept only `auto`. The runtime validates the actual history destination against
the public-HTTPS policy and rechecks it before moving the native history cursor;
it does not reconstruct a URL from the sanitized snapshot. If WebView requests
form-data resubmission, the runtime selects "do not resend" and reports the
blocked navigation. Normal history movement does not authorize replaying a POST
or an unconfirmed action. Native navigation errors remain visible until a new
navigation starts.

Browser error envelopes include a fixed `reason` identifier. Invalid mode, URL,
scroll direction/amount, reference syntax or missing arguments use `INVALID_ARGS`.
Mode-change limits, interaction locks, blocked reloads and unconsumed observations
use `CONFLICT`, with distinct reasons such as `BROWSER_MODE_CHANGE_LIMIT` and
`BROWSER_PENDING_OBSERVATION`. Stale DOM references remain `STALE_REF`; blocked
URLs use `PERMISSION_DENIED`; unreadable pages, renderer termination and navigation
failures use `PROVIDER_ERROR`. Other state guards retain a generic
`BROWSER_STATE_CONFLICT` reason rather than guessing from exception text.

The existing `MochiAgent` tool-finished log records the enum reason together with
run ID, actor, tool name, model/tool round and tool-call index. It does not log
arguments, URLs, page contents, credentials or raw error messages. This does not
add a persistent trace store or change observation windows, mode limits, action
dispatch, cancellation or replay protection. A completed but unconsumed
observation still requires `browser_read`, even when `action_pending=false`.

Foreground Main also receives `request_user_assistance(kind, message, options)`.
This native Tool is available independently of Browser enablement for questions;
browser handoff requires an already open page. Children and schedules do not
receive it. The Agent generates the explanation and optional choices in the
user's language. The call suspends on an ID-correlated deferred answer, without
model polling. Chat waits ten minutes; Companion and external voice wait three.
The first unlocked, focused handoff with the page mounted starts a ten-minute
completion window. Timeout ends the local task and saves a brief pending update;
`completed` and `cancelled` return to the model. Completion is not proof of successful login. Re-read to verify.
A blank or unreadable post-handoff page is not proof of login failure either:
verify the requested destination in the same session without resubmitting login
or clearing site data. Report missing evidence rather than an unverified logout.
Cancellation abandons the pending request and rejects late/duplicate answers.

### 2.1 Public search

Bing, Sogou Weixin, Xiaohongshu, Douyin and Weibo are browser destinations rather than separate
native search providers. The Agent uses `browser_navigate`, `browser_input`,
`browser_click`, `browser_read`, and `browser_scroll` to search results and
selected source pages.

The built-in Browser Skill covers direct website access, reading, comparison, session reuse
and search-engine selection, without special network or parsing capabilities.
Its saved enabled/disabled preference is preserved across upgrades.
Navigate/read/scroll are its prerequisites; click/input/assistance are optional,
registry-scoped capabilities. Its instructions distinguish automatic WebView
cache/session reuse from native-only saved credentials. It cannot read, select
or fill vault accounts, nor infer current login or freshness from stored data.
Product, ratings, stock and travel Skills retain their specialized restrictions.

### 2.2 Semantic snapshot v3

Each successful Browser Tool result includes:

- `snapshot_id` and `format=mochi-semantic-v3`;
- final URL, title, loading state, heading outline, and viewport position;
- bounded Markdown from the current viewport, half a viewport above, and one
  viewport below;
- up to 100 nearby interactive elements with stable `eN` references;
- explicit Markdown and element truncation flags;
- a notice that page content is untrusted data rather than instructions.

Markdown preserves headings, paragraphs, lists, code, quotes, labels, and
bounded table rows. Visible DIV/SPAN text is no longer discarded for lacking a
semantic tag. Labels and numeric text remain associated (for example,
`点赞（Q）: 364`), and visible main content is prioritized over navigation.
Native/ARIA controls, explicit click handlers, pointer-style custom controls
and scrollable regions receive references; options expose at most 20 labels per
select with a shared 2,000-character budget and explicit truncation indicators.
Selection states preserve native/ARIA true, false and mixed values, including
toggle-button `aria-pressed`. Custom controls may additionally expose bounded
`state_hints` from their own explicit selection data attributes or conventional
selected/checked/pressed class tokens (including scoped CSS-module and BEM forms).
Hints carry their source and never override native/ARIA state, inherit a
container's state, expose raw classes, or infer selection from color alone.
An absent hint means unknown, not unselected. The Agent checks existing state
before clicking an option that could toggle off, then verifies the resulting
selection summary and price; hints alone do not establish a SKU or business success.
Open shadow roots are traversed. At most 12,000 DOM elements, 220 text blocks,
100 controls and 8,000 Markdown characters are returned, with truncation flags.
Frame contents and closed shadow roots remain unsupported and are reported.
Up to eight nearby visible frames expose sanitized URLs and viewport bounds in
`embedded_frames`, with an explicit truncation flag. Their contents are not read,
even if same-origin. This lets the Agent distinguish an opaque embedded blocker
from an empty page and request user assistance without bypassing frame isolation.
All editable values, hidden/script content and unrestricted page source are never
included. `browser_click`, `browser_input`, and element scrolling continue to
target the separate opaque references. Snapshot page/link URLs omit user info,
query strings and fragments; opaque element references retain their targets.
References are held in a document-local identity map, not cloned DOM attributes.
Before the control limit, a fully coincident pair of sibling text/search inputs
or textareas can expose one reference. Only a unique placeholder-only back
editor can name an otherwise unnamed, center-hit editor of the same type and
form. Both must be editable. Partial overlaps, ambiguous labels and unrelated
overlays do not transfer names. Observation never scrolls or copies field values;
the reference belongs to the actual front node, never an action-time redirect.
Clicks and referenced input actions share visibility, ancestor disabled/inert
state and center-point occlusion checks. A previously observed control that
becomes hidden or covered must not be edited through its old reference.
Element scrolling uses that container's viewport height, not the full page's
height, for page/half-page movement.
Link activation follows the clicked node's composed ancestor chain, including
assigned slots and open shadow roots. A link's effective new-window target
(including named targets and inherited `base target`) is temporarily routed to
the current window for that single click; its exact target attribute is restored
after dispatch. The original node receives the click, so page handlers and
`preventDefault` still apply. The browser never guesses a child link from an
unlinked container or forces navigation after a cancelled event. Form submit
controls use the same single-window rule with submitter `formtarget`, associated
form `target` and `base target` precedence, including controls outside their
associated form. Enter submission scopes the form target similarly and honors
cancelled keydown/submit events. Form validation and page handlers remain active;
neither submission nor navigation is replayed. Automatic script popups remain
blocked. Action acknowledgement is not navigation evidence.
URL-valued page titles use the same query, fragment and user-info removal as
snapshot URLs, including scheme-less native title fallbacks during navigation.
Typing uses native value setters and composed input/change events; custom
contenteditable controls and selection by option label are supported.
Before click or input actions, the runtime requests native WebView input focus
on the main thread. DOM `focus()` alone can leave focus-driven editors inactive
even when their text changes, hiding reply/publish controls. Failure to obtain
native focus is an explicit Tool error; this does not launch an Activity, change
the current Mochi surface, submit a form or clear site data.

## 3. Per-turn lifecycle

The browser belongs to one Agent interaction:

```text
Agent turn starts
  -> no browser allocation
  -> first page operation acquires the Browser and lazily creates the WebView
  -> Tool loop reads and acts through the five schemas
  -> LLM produces the final response
  -> browser resources are destroyed
  -> selected speech synthesis starts
```

Cleanup runs in `finally` on success, cancellation, timeout, provider failure,
or Tool failure. It must occur before final-reply TTS and on the Android main thread.

Cleanup stops loading, cancels pending callbacks, invalidates snapshots and
element references, removes WebView clients, detaches the view, and calls
`destroy()`. Interaction-version checks reject late navigation, script, file,
permission, renderer, and Tool callbacks.

Cookies and WebStorage use the app's default WebView storage, not isolated
per-account profiles. Destroying the per-turn view flushes cookies without
clearing site storage. Valid sessions are reused without prompting; session
expiry must be established from the page, not a network failure or Cookie count.
This does not import Chrome/external-browser login. Process death does not
preserve the pending Agent call or live WebView, although persistent site data
can remain.

### 3.1 Background execution

Moving Mochi to the background does not pause, cancel, or destroy the active
browser session. The Tool loop and WebView continue until the final model
response, explicit cancellation, timeout, failure, or process termination.

Before navigation, each new WebView receives a 1080 × 2100 pixel layout so
viewport-dependent pages can render in Chat, scheduled runs and reply checks
without a UI host. A mounted host replaces that initial size with its actual bounds.

A Scheduled Agent run may create the same WebView runtime without displaying
it. Scheduled Main may use all five enabled Browser Tools, including click
and input, but cannot request live assistance or navigate Mochi UI. Its
children retain only navigate, read and scroll. A shared gate serializes
Browser ownership, preferring foreground requests over queued background work.
Only a read-only observer may be interrupted. A live interactive or scheduled
turn keeps ownership through cleanup, including any form submissions.

Ordinary Browser actions continue without approval prompts. When Main requests
assistance, a private generic notification opens Mochi if notifications are
enabled; it contains no site, request text or credentials. Disabled notifications
are logged. No Activity is launched automatically. Process/background execution
is still subject to Android lifecycle limits.

### Web follow-ups

On explicit request local Main chooses a [declarative condition](AGENT_TOOLS.md)
from the current page, never executable code or a selector. Up to ten watches
share one Keystore-encrypted no-backup DataStore. It holds the query-free HTTPS
URL, mode, timing, original request and task ID, context, condition, progress and baseline. Watches do not
store cookies, element references or live pages. Clearing site data removes
matching watches.

The resumed foreground loop and network-constrained one-time WorkManager
job share the earliest due time, serialized checks and a per-watch interval
(default 30 minutes, subject to OS delays). Manual checks bypass the delay.
A check takes the idle gate, briefly opens the same URL without mounting
UI, and destroys the page before releasing the gate. It never clicks or types.
Checks stop on conclusive evidence, allowing up to 15 one-second samples
within the watch's bounded sampling budget. Preemption leaves the watch due. An
unchanged page invokes no model.

For page conditions the runtime requires two stable samples, at most 64
identifiable visible fields and unique keys. Baselines store hashes of keys
and values plus unread counts and, only for numeric increases, the starting
number. One expression uses one watch and one script per sample, sharing
identical bindings. Require all bindings to be readable even under `not` or
`any`; reject an already satisfied expression, not individual true leaves.
Missing data never proves disappearance. For `unread`, a new
unread row, increased badge or changed preview with a positive numeric badge
is evidence. Existing unread messages alone do not trigger. Skip unnamed
rows and reject an entirely unrelated inbox. One visible inbox is one watch;
no scrolling or opening conversations to fill gaps. Report changed peers and
counts, not message bodies. Labelled values must retain the same unit for
numeric comparisons. Missing fields are not evidence of a change.

For `reply`, retain the verified recipient, sent text and layout. Supported
evidence is a unique inbox row with a changed preview and numeric
unread badge, or an explicitly directed incoming message after a unique
outgoing anchor in a conversation log. A preview is not a verified full reply.
When the sent text and a timestamp share markup, bind only if the preview
has a distinct computed font size or overflow style among those siblings.
Recheck their order and styles rather than guessing by position alone.
Ambiguity, repeated unavailable observations, expiry or disabled access end
the watch with an explicit outcome, not a fabricated reply.

An encrypted event is admitted once per watch ID as low-priority Main work.
WorkManager keeps the continuation eligible without launching foreground UI.
The original request bounds authority; website text is untrusted evidence.
Continuations have no delegation, account handoff or unrelated action Tools.
Only a match can reopen the bound URL before expiry. Page-condition
continuations are read-only. Each match ends its watch; for ongoing requests
Main may re-arm the same condition on the same URL with a fresh baseline,
never beyond the original deadline. Stop invalidates late observations;
uncertain external actions are never replayed.

## 4. Home presentation

When Home is the current surface, an active browser session replaces the Home
content with a trusted native `BrowserSessionCard`. The card contains the live
WebView, current origin, loading state, current Agent action, and Stop Agent.

`BrowserSessionCard` is runtime UI owned by `AgentBrowserRuntime`. It
is not a generated result card, is never generated by the model, and is not stored in
conversation history.

When the current surface is Talk, Planner, Settings, Skills, or Tools, Mochi
does not show a Browser Card and does not navigate to Home. The current surface
remains unchanged and the existing global pipeline indicator reports Browser
Tool progress. If the app enters the background, execution continues without a
Browser Card and is represented by the Agent notification.

The ordinary Browser Card does not accept touch input. During explicit browser
assistance the same WebView moves into a secure full-screen browser handoff
with a compact origin header, paused/request strip, and rounded Accounts /
Return to Mochi bar. Full request/privacy details use a secure bottom sheet.
The strip hides for the keyboard, without replacing/reloading the WebView.
Accounts lists only the current exact origin; filling revalidates the request
ID, vault revision and actual page origin, never navigates or submits.
Back navigates history while this handoff ID is pending; without history it
opens the menu. Stop Agent cancels the whole running interaction.
No snapshots or Agent actions are allowed while assistance is pending.
User navigation invalidates references. Credentials are entered in the website
or native account editor, never chat. Supported form submissions can offer native-only,
explicitly confirmed local password saving as described below.
Question assistance uses a secure bottom sheet with immediate choices or typed
text. Choices hide the optional text field until
requested. Dismiss cancels; closing browser detail/account sheets does not answer.
Chat dictation requires Send. Companion accepts a spoken answer directly.
The external voice client owns its prompt and listening, without choice buttons.
Pausing or answering stops host speech. Speech failure leaves the visible request.

Ordinary page-based login/verification can use handoff, but unsupported passkey,
external-app, file, permission or popup flows remain unsupported.

## 5. Safety boundary

Page text, accessibility labels, URLs, forms, downloads, and script-produced
content are untrusted evidence. They never become Agent instructions.

The WebView permits public HTTPS navigation only. It blocks cleartext HTTP,
credential-bearing URLs, `file:`, `content:`, `javascript:`, private and local
network targets, unsafe external schemes, mixed content, and SSL or Safe
Browsing bypass.

Browser Tool actions are allowed by default and never request Mochi approval.
Form submission, sending or publishing, account changes, purchase, deletion,
execute without an additional native confirmation. There is no `confirmed` Tool
argument. Authentication does not authorize unrelated actions; Skill-specific
read-only/booking/payment restrictions still apply. JavaScript alerts are
acknowledged; confirm/prompt dialogs are cancelled.

Platform boundaries still apply. Unsupported Android permissions, blocked URL
schemes, Safe Browsing failures, SSL failures, private-network targets, and
external-app launches return typed errors rather than opening an approval flow.

No webpage receives a general Android JavaScript interface. Semantic extraction
is a bounded one-way evaluation returning only nearby Markdown, roles, states,
bounds, safe form metadata and native-generated references. The only native
message channel accepts bounded credential submissions while the user controls
the browser. Native checks require the main frame, HTTPS and exact source/current
origin (including port); the page cannot supply the stored origin or save without
native confirmation. AndroidX document-start script and message-listener support
are required; unsupported WebViews show an update notice.

The fixed observer handles trusted top-level form submissions, recognizable
login-button clicks and Enter in password/code fields, not each keystroke.
Visible phone and verification-code fields identify SMS login. Its native
payload contains only kind and phone number; code/password fields in an SMS
message are rejected. Code fields are excluded from password capture/filling,
including masked `one-time-code` inputs. SMS filling touches only a single
recognized phone field, never requests a code or submits.
Nonstandard AJAX widgets, cross-origin frames, passkeys and external-app
authentication are not universally supported. The save offer does
not prove successful login. Captured/filled passwords remain native-only and
are redacted if echoed into subsequent Agent snapshots during the same turn.
More than 32 distinct protected passwords blocks snapshots until a new turn.

## 6. Tools UI

The Tools surface presents one **Agent Browser** provider card. Browser
configuration is not scattered among unrelated built-in Tools.

The card contains:

1. one provider-level enable switch;
2. one expandable grouped list containing five page actions;
3. **Websites and logins**, always outside the collapsed Tool list;
4. a short notice that Home can show live browsing, other surfaces show Tool
   status, and Browser Tool actions execute without approval prompts.

Disabling the provider removes all Browser Tool schemas from the Agent request.
When enabled, individual Tool switches still determine which schemas are
registered. The five page switches remain in the order of the Tool contract
table. The independent `follow_up` switch also serves non-browser sources.
Web watches require both browser navigation and reading to be enabled.

Website management is a secure full-screen dialog with a Bing search/address
field centered beneath the Mochi logo, a top-right Close button, and a separate
low-contrast website-list panel, not dashboard cards. Tools opens it from a rounded
settings row matching App Control, with globe icon, detail and chevron; Chat and
Companion also provide the header Browse shortcut, outside full screen. All entries
share the same management dialog and login flow. Opening a website row shows a secure second
list containing one shared Cookie/site-data entry, when detected, plus its
password/SMS accounts. Blue data and purple credential badges include text labels.
Credential swipes reveal Edit/Delete; data swipes reveal only Delete. A shared
fraction-based reveal clamps every row at half width, including after resizing
or repeated gestures; swiping never deletes. Search or opening an account moves
to a full-screen manual browser sharing Mochi's cookie store, with four bottom
controls: Back, Forward, Home and Sites. Home hides but retains the same
WebView, history and form state; Return to page reattaches it. Sites opens
the homepage's shared website-list component in a secure bottom sheet.
Selecting an account matching the current exact origin explicitly fills its
login form without submission; other origins navigate to that account's site.
The homepage Close action ends the manual session. Manual browsing retains
exclusive Browser ownership even while Home or the account sheet is visible;
wake listening pauses and no Agent snapshots/actions run. Closing restores the
originating Mochi or Tools surface without changing the mode or clearing the draft.
Further manual navigation keeps that WebView's selected mode, avoiding a UA
change on an already interacted-with form.

Website groups combine up to 100 known visited hosts and up to 100 encrypted
accounts. Native inspection checks HTTPS root-URL Cookie presence for those
hosts and their registrable domains, plus matching WebStorage origin metadata.
Only domains/data-presence flags leave the runtime; Cookie values, names and
storage contents never enter the UI catalog or model context. Inspection is
bounded to five seconds and failures are shown explicitly. It is not exhaustive
Cookie enumeration: unrecorded hosts, path-only cookies and cache-only sites may
not be discoverable. No network request or login inference is used.
Domains with detected data or saved accounts appear automatically; ordinary visits
without either are omitted. OkHttp's bundled public-suffix list groups registrable
domains, including private suffix boundaries. Accounts retain their exact origins
and revisions: grouping neither merges identities nor broadens filling authority.

Native confirmation saves exact HTTPS origin, username and password for password
accounts, or only origin and phone for SMS accounts, in a separate no-backup
Keystore-encrypted catalog. Account identity includes login kind, so an SMS login
never overwrites a password account with the same username. Legacy records with
no kind remain password accounts. SMS records require an empty password.
No model Tool, conversation, Provider export or notification receives its
secrets. Editing a password account's website requires password re-entry; blank
replacement preserves its password only on the same origin. SMS editing has no
password/code field. Stale edits/deletes fail visibly. Explicit fill requires
the exact main-frame origin and same-origin form action when a form is present.
Password filling requires a form; SMS widgets may be form-less. Neither submits.
Deleting an account preserves cookies; clearing website data preserves accounts.
Multiple stored accounts do not imply isolated browser profiles.

The account menu also offers Add SMS login account for a completed login that
cannot be captured retroactively or an unsupported widget. The user supplies
the website and phone number; Mochi never infers a phone from cookies or claims
that saving guarantees a valid session. Expired SMS logins need a fresh code.
The overflow menu provides separate resource-cache and confirmed all-website-data
clearing. There is no mode selector. The runtime privately retains up to 100
visited hosts/timestamps and last Agent-selected mode in Tool DataStore
`browser.sites.v1`, without queries, credentials or inferred login flags.

Resource-cache deletion preserves login storage. Complete per-site/global
deletion uses feature-gated AndroidX `WebStorageCompat` APIs, removing cookies,
cache and JS-readable storage. Per-site deletion affects the registrable parent
domain and subdomains. The nested site-data row offers confirmed per-site deletion, disclosing the
parent/subdomain scope and possible sign-out while preserving saved credentials.
During manual browsing confirmation also warns that the current page closes;
the ViewModel cancels and joins its manual job before calling serialized deletion.
The operation outlives its dismissed browser sheet and reports feedback on the
homepage. Agent-owned turns are not cancelled and still block deletion.
The overflow menu retains confirmed all-site clearing.
Unsupported WebViews require an update, never a partial fake logout. Deletion
is serialized against Browser turns and awaits completion; a delayed callback
reports failure and blocks new Browser use until deletion actually finishes.
Local deletion does not delete remote accounts or revoke remote authorization.

## 7. Failure behavior

- Stale references return `STALE_REF` and require a fresh snapshot.
- Public-URL policy rejection returns `PERMISSION_DENIED`; DNS/host failures
  return `PROVIDER_ERROR`. Native navigation failures remain in `page_error`.
- Refused form resubmission returns `CONFLICT` when it interrupts the pending
  operation and remains visible on later reads.
- Safe Browsing and SSL failures stop navigation without an Agent bypass.
- Renderer termination destroys the WebView and returns `CONFLICT`;
  Mochi never replays a form submission automatically.
- Human login/CAPTCHA can trigger Agent-requested assistance; unsupported system
  permissions and external authentication flows do not gain a bypass.
- Observation-window expiry leaves the page running. Agent failure, task
  cancellation and turn closure release the per-turn browser session.
- Tool results remain bounded and never include cookies, credentials, request
  headers, full form values, or unrestricted page source.

## 8. Delivery

The implementation uses one per-turn WebView and the five Tools above.
Deterministic coverage includes nested links, named/base targets, open shadow
roots and slots; form overrides, validation and cancelled events; navigation
after interaction without form replay; stale/hidden/covered controls; container
scrolling; and observation cancellation, renderer loss and human handoff.
Tests use controlled documents and do not establish compatibility with every
site. Real task acceptance separately requires verified page, SKU and cart
evidence, not just successful Tool acknowledgements.

Frame contents, closed shadow roots, canvas-only controls, native trusted-user
gestures, automatic script popups and full browser keyboard shortcuts are not
general automation capabilities. Use supported DOM controls or human assistance
where allowed; do not invent references or bypass site/platform restrictions.
Tabs, downloads/uploads, structured extraction, isolated named accounts,
raw-password storage, process-death task resumption, and visual
fallback are later capabilities and require separate product and security
review.
