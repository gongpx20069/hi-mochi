# Card Presentation Architecture

## 1. Scope

Generated result cards are an optional Companion-only visual supplement.
Chat, channels, scheduled runs, and Subagents return ordinary message content
without a card Tool. Companion also returns ordinary content, written as a
concise spoken answer. Neither mode uses final `card_directive` or
`ui_directive` envelopes.

Android owns native components, styles, layout and actions. The model cannot
generate Compose, HTML, scripts, colors, dimensions, remote images or arbitrary
buttons. Speech and persisted conversation history use the final answer, not
card contents. Generated cards are transient Home state, not Chat attachments.

## 2. `present_card`

This internal Tool is supplied in the first Companion request. It has no
user-facing Tool row or enable/disable switch. Its description is:

> Show a completed-result card just before your final reply.

Companion prompt guidance is:

> Use present_card only when a brief reply is unclear or visuals help.

Mochi decides when to call. Successful execution displays the card immediately;
there is no pending-card buffer, final-response gate or automatic update loop.
An early call displays early. The final answer neither replays nor reopens the
card, including when the user closed it before that answer arrived.

Parameters:

| Field | Contract |
| --- | --- |
| `type` | `content` (default) or `insight` |
| `title` | Nonblank, at most 80 characters |
| `body` | Nonblank, at most 2,000 characters |
| `items` | Optional, at most 8 title/detail pairs; title nonblank and at most 160 characters, detail at most 320 |
| `evidence_tools` | Optional, at most 16 distinct names of successful same-run Tools |

Unknown fields, other types, custom actions/placements, malformed values and
oversized content return `INVALID_ARGS` without changing the UI. A successful
receipt contains `data.presentation="displayed"`, not a promise of later display.

## 3. Ownership and evidence

The local Companion request carries a presentation callback. The Orchestrator
adds the Tool to a run-owned registry and initial disclosure only for that
request. Other requests do not receive or discover it, and delegation does not
inherit the callback. User Tool switches, live availability and schema
preparation for other Tools remain unchanged.

The Orchestrator collects successful JSON Tool results only for runs with a
card presenter. Each card call receives earlier evidence from that run, never
prior conversation history or another run. `tool_search` and `present_card`
receipts are not collected as evidence. Discovery, Skill loading, navigation,
and assistance receipts cannot substantiate a content card.

`content` requires successful evidence. `evidence_tools`, when provided,
restricts the selected evidence; every named Tool must exist in that run's
successful results. Public source links come only from those results, never
from model-supplied action URLs. Extraction accepts HTTPS, bounds nesting to
eight levels and stops after six distinct sources.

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
