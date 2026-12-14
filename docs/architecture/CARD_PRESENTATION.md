# Card Presentation Architecture

## 1. Scope

Generated result cards are an optional Companion-only visual supplement.
Chat, channels, scheduled runs, and Subagents return ordinary message content
without a card Tool. Companion also returns ordinary content, written as a
concise spoken answer. Response policy and source links belong to
[Prompt architecture](PROMPT_ARCHITECTURE.md).

Android owns the outer frame, title, text summary, sources and closing actions.
Optional validated HTML/CSS/SVG provides flexible layouts and static charts
inside that frame; ordinary cards still use Compose without a WebView.
Scripts, external resources and model-defined actions are not supported.
Speech and persisted final replies use the final answer, not card markup.
Generated cards are transient Home state, not Chat attachments. Card state is
separate from the runtime's Tool-call history.

## 2. `present_card`

This internal Tool is supplied in the first Companion request. It has no
user-facing Tool row or enable/disable switch. Its model-facing definition is
the [Tool schema](../../agent_resource/tools/builtin/present_card/definition.json);
visual-use guidance lives in the
[Companion response policy](../../agent_resource/prompts/agent/companion-response.md).

Mochi decides when to call. Successful execution displays the card immediately;
there is no pending-card buffer, final-response gate or automatic update loop.
An early call displays early. The final answer neither replays nor reopens the
card, including when the user closed it before that answer arrived.

Parameters:

| Field | Contract |
| --- | --- |
| `type` | `content` (default) or `insight` |
| `title` | Nonblank, at most 80 characters |
| `body` | Nonblank text summary/fallback, at most 2,000 characters; remains visible outside HTML |
| `items` | Optional, at most 8 title/detail pairs; title nonblank and at most 160 characters, detail at most 320; mutually exclusive with `html` |
| `html` | Optional nonblank fragment, at most 32 KiB UTF-8, 500 nodes and depth 20 |
| `evidence_tools` | Optional, at most 16 distinct names of successful same-run Tools |

Unknown fields, other types, custom actions/placements, malformed values and
oversized content return `INVALID_ARGS` without changing the UI. A successful
receipt contains `data.presentation="displayed"`, not a promise of later display.
For HTML this acknowledges publishing the card surface, not completed WebView
painting. Local loading, render errors and the ten-second visual-readiness
timeout are shown in that surface without removing the text summary.

### HTML subset

`CardHtml` parses with jsoup and reconstructs only approved elements/attributes.
It rejects unsupported markup rather than removing executable parts silently.
Supported content includes sections, text, lists, tables, figures, details/summary,
and inline SVG groups, rect/circle/ellipse/line/polyline/polygon/path/text.
SVG supports `viewBox`, coordinate/paint attributes, titles and accessible labels.
Links, images, forms, frames, stylesheets, scripts, event attributes, foreignObject,
SVG references, filters and animations are excluded.

Inline CSS accepts a bounded property/value grammar for flex/grid, spacing,
dimensions, typography, borders, solid colors and SVG paint. There are no
positioning, animation, URL, escape, comment or custom-property definitions.
Only rgb/rgba/hsl/hsla/var/repeat/minmax functions and the host's four variables
are supported. Styles are at most 2,048 characters, values 256, function nesting
three, repeat counts 1-12, relative dimensions at most 64, and numeric geometry
at most 10,000 in magnitude / 1,024 numbers per attribute or value.
Host classes `grid`, `row`, `panel`, `metric`, `muted`, `badge` and variables
`--accent`, `--text`, `--muted`, `--surface` avoid repeated CSS. The host supplies
responsive defaults and follows Android font scaling.

`CardWebView` is created only for expanded HTML content. It serves reconstructed
markup from memory for the exact main-frame GET at `https://mochi-card.invalid/`;
all other resource requests and navigations are denied. Main-frame HTTP or
load failures show the native fallback and cannot report visual readiness.
JavaScript, DOM storage, file/content access, network loads,
mixed content, third-party cookies and multiple windows are disabled. A fixed
CSP precedes the fragment; there is no native bridge, asset/file handler,
Browser runtime reuse, chart library or model-controlled URL.
The WebView is not claimed to have a separate process/profile: Android's default
WebView storage may be shared, but the card cannot navigate to Browser origins
or access their storage. Cleanup never changes global Cookie/storage settings,
clears Browser data or pauses global WebView timers.

Native title, summary, sources and close controls stay outside the bounded,
internally scrolling HTML viewport. Replacement/disposal destroys the owned
view; stale callbacks are ignored. Renderer termination destroys it and shows
an explicit fallback message. Compact previews remain native summaries.
HTML generation costs additional output tokens and WebView startup/memory;
no device performance improvement is assumed. Numeric SVG correctness remains
the model's responsibility, not a consequence of provenance validation.

## 3. Ownership and evidence

The local Companion request carries a presentation callback. The Orchestrator
adds the Tool to a run-owned registry and initial disclosure only for that
request. Other requests do not receive or discover it, and delegation does not
inherit the callback. User Tool switches, live availability and schema
preparation retain their separate owners in [Tool discovery](TOOL_DESIGN.md).

For runs with a card presenter, the Orchestrator immediately reduces each
successful JSON Tool result to its Tool name and at most six distinct source
links. Evidence retains no original JSON payload and preserves successful-call
order, including results without public links. Each card call receives earlier
evidence from that run, never prior conversation history or another run.
`tool_search` and `present_card` receipts are not collected as evidence.
Discovery, Skill loading, navigation, and assistance receipts cannot substantiate
a content card.

`content` requires successful evidence. `evidence_tools`, when provided,
restricts the selected evidence; every named Tool must exist in that run's
successful results. Public source links come only from those results, never
from model-supplied action URLs. One-time extraction accepts HTTPS and bounds
nesting to eight levels. Card presentation merges the selected snapshots in
call order, keeps the first occurrence of each URL and stops after six distinct
sources without revisiting Tool payloads.

`insight` supports advice without external evidence and must not claim external
facts. Schema and provenance validation do not prove the semantic accuracy of
model-authored summaries. The model remains responsible for faithful content.

## 4. UI lifecycle and navigation

The Home ViewModel applies cards on the main dispatcher only while Companion
is still the current presentation and the owning request is active. A revoked
or unavailable presenter returns an explicit Tool error. Ordinary coroutine
cancellation and stale-interaction guards still apply; they are not final
timing gates. Successful presentation is not rolled back if later model work
fails.

Full-screen cards automatically include the native Dismiss action. Closing
returns to Mochi without changing final reply history. The native renderer's
compact variant supplies Expand; the model does not configure those controls.

`navigate_mochi_ui` alone handles model-requested navigation and voice-session
control. Companion current-time/date answers use the native DateTime view;
current local weather uses `get_current_weather` and the native Weather view.
These are not generic result cards, and the rules do not apply to destination
forecasts, other dates or generic knowledge.

## 5. Separate runtime presentations

`BrowserSessionCard` is owned by the native Browser runtime, contains a live
WebView, and is neither model-authored nor a persisted message card.

Camera-event snapshots from `mijia_get_latest_camera_event_image` remain
deterministic extension presentations. The host validates the official
extension attachment and shows a locally decoded image with camera/home/room,
event metadata, a **latest event / not live** label, model-input status and
Dismiss. There is no Save, Share or Open source action.

Images remain ephemeral and are never persisted as generated cards. Expired,
cancelled, stale, oversized, malformed or undecodable attachments are rejected.
Provider-permitted image input and single-use Subagent handoff retain their
separate attachment contracts; `present_card` does not grant image access.
