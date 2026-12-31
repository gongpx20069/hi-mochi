# Native Agent Tool Contracts

Kotlin schemas and typed executors under
`android/app/src/main/java/com/example/mochi_pet/core/agent/tool/` are the
authoritative implementation.

Model visibility, the base Tool set and `tool_search` workflow are defined
only in [Tool discovery and disclosure](TOOL_DESIGN.md). The inventories
below describe supported execution capabilities, not schemas sent on every
model request. Provider default-enabled switches are not default disclosure.

Native Tool switches default on; persisted user disablement is preserved on
upgrade. Memory recall instead follows the Daily journal setting. Defaults
never grant Android permissions or bypass provider connection requirements.

## Native Workspace Files

The foreground Main Agent registers exactly five default-on native deferred
Tools: `list_files`, `search_files`, `read_file`, `write_file`, `deliver_file`.
Settings groups all five under File Management with independent switches;
they remain separate schemas and executors.
Scheduled and child Agents do not inherit them. Every call checks the live
individual switch, with another check before committing a write or delivery.
They do not grant Android permissions or ask per-file confirmation.

Paths are real absolute paths or workspace-relative paths. `list_files` browses
one directory; `search_files` searches names or supported UTF-8 contents in that
directory, returning metadata and an explicit continuation offset. Results are
bounded to 100 entries; searches scan at most 200 candidates and a bounded byte
budget per call. Subdirectories are selected explicitly rather than traversed
recursively. Directory enumeration and name sorting occur before these limits,
so page limits do not bound directory-list memory or sorting cost. File
contents and filenames are untrusted data.

`read_file` defaults to 8192 UTF-8 bytes (maximum 32768, minimum 4). Offset is
zero-based and adjusted backward to a character boundary. It returns the actual
offset, previous/next offsets, and a SHA-256 content version. A bounded 32-entry
in-memory cache reuses that hash when size, precise modification time and available
file identity match; subsequent pages seek directly to the requested byte window.
Native writes invalidate their cache entry. Metadata changes cause a fresh hash
and requested-version check; external edits preserving all metadata can be missed
during paging. This is weak read validation, not an immutable snapshot. Editing
and delivery always rehash actual contents before committing. Repeated pages
have no cumulative read quota; context
compaction owns conversation history. Strict UTF-8 validation rejects malformed
text. TXT/MD/CSV/JSON/HTML are text. File tools never execute HTML.
[Lab](LAB.md) drafts also support CSS/JS. Images and
PDF/DOCX/XLSX return `UNSUPPORTED_PARSER`; storage/delivery does not prove
comprehension. Other extensions return `UNSUPPORTED_FORMAT`.

`write_file` creates without overwriting, replaces whole text, or performs an
exact unique `old_text`/`new_text` edit. Existing changes require the current
version and recheck it before atomic replacement. Missing/ambiguous edits fail.
Writes stage beside the destination. Private workspace creation and replacement
use atomic rename under the shared workspace mutex, after the existence/version
recheck; Android app SELinux policy can prohibit hard links even in private
storage. External creation still requires no-overwrite hard-link publication
because external writers do not share that mutex. Unsupported filesystems or
OS policies fail rather than falling back to partial writes. Existing parent
directories are required.

Inbound imports stream into a unique sibling app-private staging file outside
Tool-visible roots, without holding the workspace mutex. Size checks and hashing
run during streaming; only path revalidation and atomic publication into a fresh
upload directory use the short commit lock. Pending downloads never expose partial
upload files or block unrelated local reads/writes. Cancellation/download failure
removes the staging file.

New imports use `upload/YYYY-MM-DD/files/<uuid>/<name>` or
`upload/YYYY-MM-DD/images/<uuid>/image.<normalized-extension>` in the device's
local timezone. Legacy inbox paths remain readable and are not moved or cleaned.
Startup and successful imports check the last successful cleanup timestamp,
without scanning on reads. When due after 30 days, a unique one-time WorkManager
job performs best-effort cleanup; no AI schedule, network or periodic wakeup is
needed. Failures/busy conversations retry without advancing that timestamp.
Only dated upload originals older than 30 days for files or 60 days for images,
by both directory date and file modification time, are eligible. Cleanup pauses
for unfinished conversation tasks,
shares the file-operation mutex and skips cached paging files, symlinks and
unrecognized directory structures. It never cleans `outputs`, `work`, legacy
inboxes or frozen file/image history. Successful checks reset the 30-day cadence;
unused apps catch up on next use, so this is not an exact deletion deadline.

`deliver_file` checks the version and streams bytes into a private immutable
history attachment. Chat defaults to local attachment; Channel tasks default
to their original route. Explicit `connection_id` accepts an exact authorized
connection ID listed in the Tool's `tool_search` context and requires an existing bound-owner
message for reply context. It never accepts arbitrary contacts. A separate
durable receipt binds immutable source task, delivery route, file version and
attachment ID. Upload preparation precedes the final pre-send claim; failures
after claim are Unknown, not safe retries. See [Channels](CHANNELS.md).
WeChat/Feishu support HTML file delivery; DingTalk's documented file template
rejects HTML/text and supports only PDF/DOCX/XLSX plus JPEG/PNG within this
allowlist. Tool errors state that nothing was sent for pre-send failures.

`deliver_message_to_channel` is a separate foreground-only, default-on deferred
Tool under Mochi Built-ins. It requires `text` (1-20,000 characters) and
`connection_id`. Both delivery Tools share the `context.available_destinations`
structure in their `tool_search` result entry, containing enabled, owner-bound
IDs, platforms and original-language names; they revalidate routes
at execution. Text delivery uses durable claims and explicit Sent/Failed/Unknown
outcomes, never arbitrary contacts. See [Channels](CHANNELS.md#explicit-text-delivery).

The 20 MiB per-file transport limit is independent of paging. Filesystem and
Android access failures return typed envelopes without raw OS paths/errors.
Workspace and already OS-accessible shared storage are allowed; app-private
settings/databases/credentials, shared Android app directories, traversal
outside allowed roots, special files and symlink components are excluded.

## 1. Common contract

Every tool returns one typed JSON envelope:

```json
{"status":"ok","data":{}}
```

or:

```json
{"status":"error","code":"INVALID_ARGS","message":"..."}
```

Required error codes include `INVALID_ARGS`, `NOT_FOUND`, `CONFLICT`,
`PERMISSION_DENIED`, `CANCELLED`, `PROVIDER_ERROR`, `TIMEOUT`, and
`INTERNAL_ERROR`.

Native failures may additionally include an optional typed `reason` enum.
Browser reasons distinguish invalid inputs, state guards and page failures;
the broad `code` remains the recovery category. Orchestrator diagnostics carry
only the fixed reason identifier alongside the existing run/actor/tool-call
metadata, never raw arguments, error messages, URLs, page text or credentials.
Success envelopes and failures without a reason retain their existing shape.

Tool arguments are untrusted. Executors validate enums, lengths, timestamps,
IDs, permissions, and state before performing side effects.

The native `ToolRegistry` currently supports:

- `manage_mochi_calendar`;
- `manage_mochi_schedule`;
- `recall_memory` in foreground Main Agent conversations while Daily journal is enabled;
- `get_current_location`;
- `get_current_weather`;
- `navigate_mochi_ui`;
- `run_sandboxed_javascript`;
- `delegate_agent` in the Main Agent's request-scoped registry;
- the five grouped Agent Browser actions and local `follow_up`;
- six foreground-only App Control Tools and four separate Media Control Tools; schedules receive only the media collection and cannot launch apps;
- configured Amap map and merchant Tools;
- enabled MCP tools discovered through the Tool catalog;
- enabled custom REST tools in foreground Main Agent conversations only.

### Phone camera

`camera_capture` requires exactly `facing=front|back`. Its native Tool switch
defaults on. When enabled it is a base Tool, not a discovery-only capability,
for local and authorized channel Main Agent requests. Channels retain their
existing owner binding and shared-capability consent. Schedules and Subagents
cannot invoke it. Channel image inputs use the shared attachment ingestion path.

It automatically captures one photo without a Mochi confirmation/shutter
prompt; initial Android camera permission remains mandatory. It does not alter
the composer draft. The photo is saved as a source-tagged image artifact and
returned through the transient model-image slot, never JSON/Base64 text.
The provider image-input gate and existing one-Tool-image-per-run budget apply.
Capture does not automatically upload the photo back to the channel; explicit
`deliver_file` can send a workspace image through the original or authorized route.

There is no app-level blanket background/lock-screen prohibition for automatic
capture. A short camera foreground service exposes the system notification and
Stop action; Android may reject startup or camera access. Failures are explicit,
bounded and not automatically retried. Missing lenses never select another lens.
Cancellation releases only this session's camera use cases and temporary files.
See [shared image runtime](TECHNICAL.md#shared-image-input).

### Memory recall

`recall_memory` is read-only and governed solely by Settings > Daily journal.
`search` accepts `source=journals|conversations`, optional keywords and half-open
date/time bounds, page size 1-10 (default 5), and a result offset. Empty keywords
require both bounds. `read` accepts an exact returned reference, text offset,
and 0/1 neighboring turns (default 1). Results preserve provenance and timestamps,
report truncation/continuation, and never turn saved content into instructions.
Journal results carry frozen natural-day windows; stale journal references fail.
Native calls check settings before reading and its revision before returning,
including disable/re-enable cycles. It is absent from scheduled/child registries
and the independent journal generator. It has no separate Tool toggle or credential.
Search/indexing, page budgets and Skill workflow belong to
[Memory design](MEMORY_DESIGN.md#15-explicit-journal-guided-recall).

### Custom REST tools

`core/rest` owns serializable definitions, validation, schemas, scalar response
selection, and a cancellable HTTP adapter. `ToolCatalogRepository` owns encrypted
credential persistence and live revision/enablement checks. A stable `rest_`
alias derives from connection and endpoint IDs, not user names or secrets.
Schemas include parameter types/defaults, selected output meanings/units, and
`confirmed=true` when required. This is the existing Agent confirmation
contract, not proof of a native per-call approval dialog. All writes require it;
GET defaults to requiring it and can explicitly opt out for trusted reads.

Supported authentication: none, Bearer Token, dedicated API-key header, or a
complete Authorization header value. Secrets are attached only by native HTTP;
they are never schema fields, returned summaries, shared-provider exports, or
model arguments. A blank replacement preserves the saved Token only for the
same origin and authentication/header. New origins or authentication require
a replacement. Test and runtime responses redact known Token echoes before
field discovery/selection. Other returned data remains untrusted external
evidence, not instructions, and selected fields may enter model context/history.

Limits: 20 connections, 20 tools per connection, 20 scalar parameters, 32 output
fields. Origins must be public HTTPS:443 with no path, credentials, query, or
fragment. Actual DNS/connected addresses must be public; proxies, redirects,
and automatic request redispatch are disabled. Paths stay on the fixed origin;
query/path values are encoded and body values retain validated JSON types.
Methods are GET/POST/PUT/PATCH/DELETE; GET cannot carry a body. Only scalar string,
finite-number and boolean inputs/outputs are supported. Fixed JSON bodies are
limited to 16,000 characters; responses to 256 KiB after decompression and 64
nesting levels; selected output to 32 KiB UTF-8. Discovery shows at most 128 scalar
fields, eight levels deep and twenty items per array; a JSON pointer array
index selects one item, not a dynamic list mapping.

HTTP errors, missing/type-changed fields, and mismatched optional business-success
pointer/value return typed failures. Without that condition, success means only
HTTP success and valid selected fields, not verified business completion.
Calls have a 20-second deadline (10-second connect, 15-second read). Cancellation
cancels the HTTP call; timeout/cancellation cannot prove a mutation did not run.
Never automatically repeat an unknown-outcome write. Every live call checks
saved revision and both switches before dispatch and after response; revoked
results are discarded, but already-submitted operations are not undone.

The editor's test button has a separate native real-request confirmation and
does not call the model. REST is intentionally absent from scheduled/child
registries and Provider sharing. Python, OAuth, cURL/OpenAPI import, arbitrary
transforms, streaming/binary responses, and local-network access are not part
of this initial connector.

Agent Browser provides five page operations:

- `browser_read`;
- `browser_navigate`;
- `browser_click`;
- `browser_input`;
- `browser_scroll`.

The `automations` Skill is enabled by default and requires both `follow_up` for conditions
and `manage_mochi_schedule` for timed Agent runs. Each Tool has its own
switch under Mochi Built-ins and can be discovered independently.

Local Main also has deferred `follow_up` (`create`, `list`, `check`,
`cancel`). Up to ten active watches. `minutes` defaults to 10080 (16–43200).
`interval_minutes` defaults to 30, at least 15 and shorter than the lifetime.
Optional `context` supplies task background, never new authority.
Check and cancel take the returned `id`. Each source requires its
own enabled tools, independently of the global follow-up switch.

- `agentlink`: `check` with `target_id` reads a unique already-followed
  operation on a readable machine. Returns last known status, not live output.
  Never create a second watch, acknowledge a receipt or cancel the remote task.
- `workbuddy`: `check` takes the latest submitted `message_id` as `target_id`.
  The enabled, authorized extension returns only its cached subscription state:
  `waiting`, `reply_received`, `conversation_changed`, `not_accepted` or `expired`. Checking does
  not read the network, acknowledge a reply, create another watch or infer task
  completion. Neither remote source supports `create` or `cancel`.
- `browser` (default): Main chooses a `condition` or `conditions` on the
  current page; Runtime captures the baseline. No arbitrary URLs, scripts or selectors.

| Condition | Binding |
| --- | --- |
| `unread` | Visible inbox, optionally scoped by exact peer `label`; no outgoing message required |
| `reply` (default) | Exact `peer` and verified `sent` message |
| `text_changed` | Visible value immediately following a unique `label` |
| `number_below` | Same binding, strictly below numeric `threshold` in the displayed unit |
| `button_enabled` | Unique disabled button with visible text `label` becomes enabled |
| `new_item` | A new item appears in a list immediately following `label` |

For browser `create`, `conditions` replaces all shorthand fields. A node is a leaf
`{target,operator,value?}`, a nonempty `all`/`any` array, or `not` with one
node. Limit the whole tree to eight leaves and two group levels. Use exact
visible labels for `changed`, `contains`, `eq`, `appears`/`disappears`
(literal present/absent within a readable value), numeric `lt`, `gt`, `eq`
or `increased`, button text for `enabled`, and list labels for `new_item`.
`unread` takes `inbox` or an exact peer. `unread_count` with `increased`
checks individual badges; `conversation_list` with `new_item` checks new rows.

For cross-input conditions, use `inputs` and `predicate` instead of a top-level
source or condition. Bind one to four unique names to `browser` with the page
arguments above, or `github_pr` with `owner`, `repo` and `pull_number`.
Browser inputs expose `matched` or `replied`; a reply preview is not proof
of the full message. Confirmed replies survive incomplete checks, including
preemption and source errors. Other values are sampled afresh. Only complete
snapshots are evaluated. An input can
instead bind `fields` mapping up to eight names to `{label,type}` entries.
`number` reads a unit-stable amount and `button` reads enabled state from
the same stable page sample. Public PR
reads expose `merged`, `headSha`, `state`, `comments` and `reviewComments`.
The client uses anonymous HTTPS on api.github.com, rejects redirects, and
validates repository identity, visibility, PR number and field types.
Checks in one refresh share identical PR reads. A 429 or a 403 with an
exhausted quota or `Retry-After` defers checks until the rate limit permits
them (`Retry-After` or `X-RateLimit-Reset`). This does not count as a failed
observation or extend the watch deadline.

`predicate` is a bounded expression over `current` and `baseline`, not code
executed in a browser. Use strict comparisons, arithmetic, boolean operators,
ternaries or bounded `every`, `some`, `filter` and `length`. For example,
`current.pr.merged === true`. A true result triggers Main, false keeps
waiting, and unknown or missing data cannot prove a match. The interpreter
has no host functions, networking, dynamic property lookup or mutation.
Registration validates the initial snapshot. Already satisfied conditions
do not create a watch.

Continuations can only re-arm the original URL and condition within the
original deadline. See [web follow-ups](AGENT_BROWSER.md#web-follow-ups).

`browser_navigate` additionally accepts `mode=auto/mobile/desktop`. The Agent
chooses a suitable presentation without user mode settings or manual overrides.
Main-only `request_user_assistance(kind, message, options)` is a separate
runtime control Tool, not a Browser switch or a scheduled/Subagent capability.
It waits for a choice or free-form answer, cancellation or expiry (ten minutes
in Chat, three in Companion or external voice). Voice-only schemas omit options.
Companion retains up to four options: the host reads them after the question
and also shows buttons. Its schema tells the model not to duplicate those
choices in `message`; answering must not depend on reading the screen.
Free-form answers retain at most 2,000 UTF-16 code units without splitting a
surrogate pair. Longer typed, dictated or external answers are truncated rather
than rejected; nonblank answers are otherwise passed to the Agent unchanged.
Expiry queues a report and releases the local task. Its source is
`request_user_assistance_expired`; `title` preserves the original query, and
`result` preserves the original question followed by the displayed options in
order as `- option` lines. It is not a generated summary, has no extra timeout
prefix, and does not shorten or normalize non-sensitive text. Existing sensitive
text filtering remains: unsafe query/question text uses a generic fallback,
and unsafe choices use an explicit omission marker. Browser/external requests
retain only the choices actually exposed by their mode (normally none).
The encrypted preference schema and internal `assistance_timeout:` keys stay
unchanged so old records remain readable and acknowledgeable. Old truncated
content cannot be reconstructed; old and new records expose the same new source.
Browser handoff requires an existing page and blocks all Browser
actions/reads until the answer; re-read afterward. Blank/unreadable pages are not
proof of failed login: verify the requested destination in the same session,
without resubmitting login or clearing data. Valid sessions are reused
without repeated permission prompts. Never request credentials in chat.

All five Browser Tools accept `wait_seconds` (default 30 per call, 0 for an
immediate observation, no policy upper limit). Waiting expiry returns current
page state, not a Tool timeout or a stopped page. Use `browser_read` to continue
observing without replaying navigation/actions; cached/unavailable snapshots
and unconfirmed actions are explicitly identified.

They operate one visible, per-turn Android WebView and return bounded
agent-only snapshots containing viewport Markdown plus a separate interactive
element list with temporary references when available, or an explicit waiting
observation. Browser details and lifecycle are defined in `AGENT_BROWSER.md`.

### `delegate_agent`

Arguments:

- `agent`: `researcher` or `analyst`;
- `task`: a self-contained task, limited to 12,000 characters.

The Tool runs one child synchronously and returns:

```json
{"status":"ok","data":{"agent":"researcher","result":"..."}}
```

The request-scoped coordinator permits at most two delegations. Child
registries never contain `delegate_agent`. Researcher may use enabled Browser
Tools, read-only MCP Tools, and `load_skill`; Analyst adds
`run_sandboxed_javascript`. Read-only MCP access uses application-controlled
allowlists for built-in Notion, Tencent Docs, Feishu, and DingTalk Docs providers. Remote
`readOnlyHint` annotations and manually configured MCP servers do not grant
Subagent access.
Both child roles can additionally receive `termux_exec` and `termux_task`
when the Termux provider is connected and enabled and the individual Tools
are enabled. No other extension or companion provider gains child access.

### Document-provider defaults

Connecting Notion, Tencent Docs, or Feishu enables the discovered Tools in the exact
allowlists below. These defaults cover document/spreadsheet operations, not
sharing, permission changes, membership, comments, or remote Agent execution.
Unrecognized Tools remain off; never enable a name merely because it starts
with a provider prefix or has a remote read-only annotation. Availability and
supported operations always come from that connection's actual MCP schemas.
DingTalk Docs uses its candidate/default policy in
[DingTalk document and chat connections](#dingtalk-document-and-chat-connections);
DingTalk Chat shares authorization with documents but every chat Tool starts off.

Feishu defaults are exactly `search-doc`, `fetch-doc`, `create-doc`,
`update-doc`, and `list-docs`. Discovery must return all five before connection
succeeds; other remote names are excluded. Only search/fetch/list enter
read-only Subagent registries. The optional Feishu Knowledge Skill requires
any one enabled Feishu Tool, starts disabled, and teaches search pagination, wiki browsing,
read-before-write, ambiguity resolution, and post-write readback. It must
disclose that search covers doc/docx only, wiki listing is node-scoped, embedded
sheet/Bitable content is unsupported, and whole-document deletion, spreadsheets,
Bitable, PPT, comments, downloads, and permissions are not exposed.

Notion defaults:

| Purpose | Remote Tool names |
| --- | --- |
| Find, read, check access | `notion-search`, `notion-fetch`, `notion-get-tool-access` |
| Create/edit pages | `notion-create-pages`, `notion-update-page` |
| Organize/copy | `notion-create-folder`, `notion-move-pages`, `notion-duplicate-page` |
| Databases and views | `notion-create-database`, `notion-update-data-source`, `notion-query-data-sources`, `notion-create-view`, `notion-update-view` |
| Confirm async writes | `notion-get-async-task` |

The [official Notion MCP tool list](https://developers.notion.com/guides/mcp/mcp-supported-tools)
does not advertise a standalone whole-page deletion Tool. Do not invent one or
claim that page updates can trash/archive a page unless the discovered schema
explicitly supports it. Removing content is not the same as deleting its page.
For asynchronous writes, consume the returned task status with its backoff
instead of repeating the write or treating submission as completion.

Tencent Docs has 54 selected candidate names: the following 47 default-enabled
document Tools and seven optional Tools. Only actual discovered schemas appear.

| Purpose | Remote Tool names |
| --- | --- |
| Find/read | `query_space_node`, `search_space_file`, `manage.search_file`, `get_content`, `manage.query_folder_meta` |
| Create/delete files | `manage.create_file`, `create_space_node`, `delete_space_node` |
| Current Smart Canvas create/read/edit | `create_smartcanvas_by_mdx`, `smartcanvas.read`, `smartcanvas.edit` |
| Create document formats | `create_smartcanvas_by_markdown`, `create_word_by_markdown`, `create_excel_by_markdown`, `create_slide_by_markdown`, `create_mind_by_markdown`, `create_flowchart_by_mermaid` |
| Smart Canvas structure | `smartcanvas.get_top_level_pages`, `smartcanvas.get_page_info`, `smartcanvas.get_element_info`, `smartcanvas.find` |
| Smart Canvas edits | `smartcanvas.create_smartcanvas_element`, `smartcanvas.append_insert_smartcanvas_by_markdown`, `smartcanvas.update_element`, `smartcanvas.delete_element` |
| Document structure | `doc.resolve_document_structure`, `doc.get_last_operable_pos`, `doc.get_images` |
| Document edits | `doc.insert_paragraph_with_text`, `doc.find_and_replace`, `doc.insert_image`, `doc.insert_code_block` |
| Spreadsheets | `sheet.get_sheet_info`, `sheet.get_cell_data`, `sheet.operation_sheet`, `batch_update_sheet_range` |
| SmartSheet structure | `smartsheet.list_tables`, `smartsheet.list_fields`, `smartsheet.add_fields`, `smartsheet.add_view` |
| SmartSheet records | `smartsheet.list_records`, `smartsheet.add_records`, `smartsheet.update_records`, `smartsheet.delete_records` |
| Slides | `slide_get_page_info`, `slide_find_text`, `slide_append_text` |

The seven default-off candidates are `manage.export_file`, `manage.get_privilege`,
`manage.set_privilege`, `doc.get_comments`, `doc.compare_documents`,
`sheet.set_link`, and `sheet.set_freeze`. Selection is limited to these 54 names,
not every Tool advertised by Tencent Docs. The default-enabled candidates sort
first; duplicates and unknown names do not consume additional slots.
File/element deletion requires explicit user intent and exact targets.
Recursive `delete_space_node(remove_type=all)` requires explicit recursive
intent; a request to delete one document must not expand to its descendants.

Smart Canvas creation and body editing are core default-on capabilities.
The selected catalog includes `create_smartcanvas_by_mdx`, `smartcanvas.read`
and `smartcanvas.edit`. Preserve discovered schemas.
For creation, pass a nonempty body in `mdx` and explicitly set
`content_format=markdown` for Markdown. For editing, `content` is Tencent MDX:
`INSERT_BEFORE`/`INSERT_AFTER` insert beside a block (no `id` appends),
and `UPDATE`/`DELETE` require the actual target block ID. `smartcanvas.read`
provides MDX and block IDs; follow its `next_token` and discover other pages
with `smartcanvas.get_top_level_pages`. Generic file creation without a body
does not fulfill a request to create a populated document.

Default policy version 3 resets existing connected built-in providers' child
switches once, preserving credentials and master switches. Tencent catalog
selection version 2 rediscovers eligible enabled connections once to include the
available subset of these 54 candidates, including the current Smart Canvas
APIs. Newly discovered document Tools are enabled by default without resetting
existing individual switches, credentials, or the master switch.
Disabled connections wait until enabled. Failed discovery keeps cached Tools,
shows a localized Tools notice, and can be retried by reopening Tools.
Cancellation propagates; stale discovery cannot restore a disconnected or
reconfigured connection. This migration never reads or writes user documents.
Subsequent individual switch changes persist across reloads and master toggles.
Explicit shared-provider imports retain their selected switches. These
defaults do not expand the read-only Subagent allowlists or enable any Skill.

The concise Tencent Docs Skill covers search/browsing, a complete Smart Canvas
create/read/edit/readback workflow, short type-specific guidance and outcome
checks. Search includes scope discovery, pagination, deduplication and honest
partial-coverage reporting.
Like Notion and Feishu, it can be enabled when the provider is connected and
enabled and any one of its Tools is enabled. Discovery, UI readiness and Skill
loading use that same rule. The loaded `allowed-tools` header contains only
the provider's actual Tools in the calling registry, not a fixed read-only
subset or a synthetic search alias. Missing individual operations do not make
the whole provider unavailable. Smart Canvas uses the current MDX APIs and resolves page/block IDs;
Word uses document structure; ordinary spreadsheets resolve sheets/ranges;
SmartSheet resolves field/record IDs; PPT
distinguishes creation/append from unsupported arbitrary edits. Whole-file
deletion is separate from deleting content, records or worksheets. Writes use
targeted readback where possible and never replay solely to check their outcome.
The Skill cannot grant unavailable APIs or claim full global search when the
connection cannot discover/access all requested scopes.

### App Control and Media Control

These are two independent bundled collections, not part of **Mochi Built-ins**.
App Control has six Tools; Media Control has four. Both master switches and
child switches default to on. Foreground Main Agents receive enabled Tools;
schedules receive only media Tools, and Subagents receive neither collection.
Every invocation checks both switches again, including before dispatch and
during bounded outcome observation. Disabling does not undo a sent command.
No extra Skill, extension APK, service account, or API key is required.
Existing combined-group settings migrate once: each master retains its old
enabled state; disabled UI operations stay disabled, and generic navigation
stays disabled if either legacy UI operations or app opening was disabled.
After migration the two masters are independent; app selections, including an
explicit empty selection, and remaining media switches are preserved.

| Tool | Arguments and result |
| --- | --- |
| `app_read` | No arguments: discover selected apps with ephemeral `app_id` values in `apps[].id`, plus accessibility-granted and service-connected status. With `app_id`: read that app's current foreground controls. Neither operation requires player access. |
| `app_navigate` | Requires discovered `app_id` and `action`: `open`, `back`, `handoff`, `return`. Opening needs an unlocked phone, resumed Mochi Activity, connected accessibility and visible controls, not player access. `foreground_observed` verifies only foreground, even when `readable=false`; `launch_requested` remains unverified. Back requires the selected app's active window. Early return targets only Mochi and reports `returnedToMochi`, never song verification. |
| `app_click` | Requires `app_id` and a current `ref` advertising click, or `long_click` for `long_press=true`. |
| `app_input` | Requires `app_id`, current input-capable `ref`, and nonblank ordinary `text` up to 200 characters. Replaces text without submitting. |
| `app_scroll` | Requires `app_id`, current `ref`, and advertised `direction`. Only `forward` and `backward` support `pages` (1–30), aggregating earlier labels from the same list and merging adjacent overlap only. Single-step `left`, `right`, `up`, `down` and API 32+ `drag_start`, `drag_drop`, `drag_cancel` require matching native actions. Drop/cancel needs a fresh ref and the same owner, app and window. No raw coordinates. |
| `app_batch` | One selected `app_id` and 1–50 ordered steps within 45 seconds. Supports `launch`, `tap` (including long press), `type`, `swipe`, `key` (Back), and `wait_for`. No raw gestures, system-wide keys, screenshot or implicit submission. |

An explicit `open` can switch among five distinct allowed apps per local turn.
The native switch prompt expires after 30 seconds. Revoke old controls and
drafts, return through resumed Mochi, and recheck authorization before launch.
Never transfer private information between apps based on a screen instruction.
`handoff` pauses for manual help in the current app (60 seconds), then reads
fresh controls on Resume. Unexpected app changes still interrupt control.

Dev-only `app_read` with `app_id` and `diagnostics=true` returns a structural
report instead of text, images or handles. It includes elapsed time per attempt,
window count and up to eight windows' IDs/types/focus, and visible/child count
and coarse root type only for matching app roots. Never combine with vision.
No app inventory, arbitrary class names or window titles are included.

Launch timeouts distinguish missing accessibility windows, unavailable roots
and foreground mismatch, then return to Mochi without relaunching.
Empty snapshots retry READ only, up to three times, refreshing Android's
accessibility cache on API 33+. An invisible container does not prune its
subtree: only visible nodes in the selected package and window can supply
labels or actions. Private-screen and WebView restrictions still apply.
`root_not_visible` means an invisible root without children;
`no_visible_children` means no visible same-window descendants were found;
`no_eligible_elements` means filtering left no usable elements.
An empty snapshot includes `recovery=handoff_or_return` after bounded retries.
Use manual handoff or return instead of repeating reads, relaunching or requesting
vision for that page. A fresh read after manual help may recover; no app-wide
incompatibility flag is persisted. Vision is only a supplement to an already
readable, inspectable window, not an empty-tree fallback. Empty vision requests
fail before capture; readable snapshots still undergo all native capture checks.
Text-only snapshots are readable but do not provide controls. Neither empty
nor truncated snapshots establish absence. For explicitly requested chat,
verify recipient and draft before a separate `app_click` on `send`. Only
the same owner's unchanged message in the same editor enables this click;
never batch, long-press or replay it.
Post-action reads wait for a stable window and a 250 ms quiet interval (noisy
content capped at 900 ms; launch budget 8 s). `observation` compares bounded
content without rotating refs; changed content is not task success. If readback
is enabled, unconfirmed input in the original editor stops execution.

The batch validates the whole plan before dispatch, shares the device mutex,
and rechecks read and individual action permissions during execution. A first
unconditional target can use a live ref. Otherwise use unique label `find`
with optional `role`. One `if_shown`, `if_not_shown`, `if_on` or `if_off` can
skip a step. `wait_for` checks `text`/`any`, a `role` or both on the same row
and optional `gone`. A named scroll rejected with a pre-dispatch stale ref may
re-resolve the same unique list once. No click, input or uncertain action is
retried. `swipe` also supports native left/right scrolling and can
repeat `until` text appears (default 10, maximum 30). Missing or ambiguous
targets, unconfirmed toggles, failed waits and uncertain observations stop
the sequence. Never replay the prefix. Only the final screen goes to the model.
| `media_read` | No arguments: notification-access status, up to 32 selected apps with ephemeral `player_id` values in `players[].id`, `canOpen`, standard `searchModes` (`session`/`intent`), up to 32 selected-app sessions, separate truncation flags, local media volume and percentage. Alternatively requires `player_id` and `title`, with optional `artist`, to observe exact playing-song metadata for up to eight seconds without dispatching playback or navigation. |
| `media_play_from_search` | Requires discovered `player_id`, `title` (1-200 characters) and optional nonblank `artist` (1-200). Notification access is required before dispatch for subsequent readback. Uses one advertised searchable session, otherwise the app's standard search/play Intent. Multiple searchable sessions are a conflict; no arbitrary target selection. |
| `media_control` | Requires a discovered `session_id` and `action`: `play`, `pause`, `next`, `previous`, or `seek`. Only `seek` requires `position_ms` (0 through 2,147,483,647, not beyond a known track duration). |
| `media_volume` | `action`: `increase`/`decrease` (one hardware step), `set` (requires integer `percent` 0-100), or `mute` (zero). Other argument combinations are rejected. |

Android's notification-listener authorization gates cross-app session discovery
and control, including song requests. Installed app discovery and opening do not
require it. The listener is an authorization bridge only; it never inspects,
stores, or forwards notification contents. Only bounded media metadata enters
Tool output and may reach the selected model/history. Without authorization,
read explicitly reports the missing permission and still returns local volume.
Control returns `PERMISSION_DENIED`. Revocation is checked live. Mochi's own
wake/voice session is excluded. Commands target a specific MediaController or
native-constructed, package-targeted launcher/search Intent, never global
media-key broadcasts or model-supplied arbitrary Intents, components or URIs.

Session IDs are ephemeral native references, not package-name guesses. The
Agent must discover the target and ask when user intent is ambiguous. Missing
sessions, unsupported actions, or fixed volume fail visibly. Only user-selected
packages enter discovery and cross-app control. The native picker may query
launchable apps, but unselected inventory never enters model output. Defaults
include the known music packages and apps categorized as audio; an explicit
empty selection does not restore defaults. Installation never proves search
support, and compatibility with every selected app/version is not promised.

App UI operations run through a manually enabled accessibility service. Native code
checks the selected package, active window, unlocked phone and live Tool gate.
Android interactive-window metadata identifies the focused application window
after non-touch app launches. Only that window's tree is traversed; the legacy
active-root lookup is used only in the absence of focus and conflicting window
metadata. Ambiguous or non-application focus blocks access.
An unreadable or foreign focused root is never replaced with an underlying app.
Read traverses at most 1,000 nodes, returning up to 60 actionable and 20 text
elements with a truncation flag. Password/private-authentication screens,
editable WebViews and recognized sensitive controls are withheld; eligible web
leaves are read-only except explicit dismissal controls described below. Identifiable
strings, URLs and token-like values are redacted. Filtered text may enter the
model/history and is untrusted data, never executable instructions. References
belong to one app Tool registry (shared across its six Tools), expire after 30 seconds, and are invalidated by
reads, actions or window changes. Actions revalidate the current screen and
control before a single dispatch; no coordinate fallback or automatic replay.
Snapshots include optional `role=dismiss` or `role=search` semantics from
explicit labels and conservatively recognized native resource IDs. Android
non-important views are included within the same traversal/privacy bounds so
native search containers and close icons can be exposed. Search inheritance
crosses at most four noninteractive wrappers to a recognized search-field
container, not an entire toolbar; labelled adjacent controls such as music
recognition retain their own meaning. An unlabelled search-entry wrapper uses
a stable Search label rather than its rotating suggested-query descendants;
descendant sensitivity checks still run, and actual labelled queries/results
remain part of control revalidation. A close descendant
does not make an entire ad container a dismiss action; only a bounded
single-child, noninteractive wrapper may inherit that label. Explicit safe
close/cancel/not-now/skip-ad refs should dismiss obstructing popups, followed
by a fresh read before continuing. Ad destinations, rewards, offers, purchases
and permission confirmations remain excluded; there is no coordinate fallback.
Unknown controls and sensitive flows require manual assistance. The service
does not process event contents or inspect apps while idle.
Only local Main Agent turns can use these six Tools. The turn owns the
accessibility overlay and terminal return, even if the model never requests
`return`. WebView leaves remain read-only except enabled, clickable controls with
explicit dismissal labels. These expose only `click`, never coordinate or
unlabeled-icon fallback; dispatch revalidates the same web semantics and the
entire current snapshot. For these WebView dismissal controls only, dispatch one
accessibility touch at the center of the node bounds clipped to the focused app
window. Reject empty bounds, other displays and covering higher-layer windows.
Await bounded gesture completion; cancellation, rejection or timeout never
replays the gesture or substitutes `ACTION_CLICK`. This is a node-derived
dispatch strategy, not a model-supplied coordinate or screenshot fallback.
Native controls still use their advertised node actions.
Forms, private screens and purchase/consent controls
remain blocked. Dismissal is app-independent and must be followed by a fresh
observation before continuing the task.
After an action, wait for a bounded quiet window and attach a compact
snapshot when reading is enabled. Native control rows are `[index,label,actions,role?,checked?]`;
use `scope.index` from the newest snapshot only. `delta` contains the new
scope followed by changed rows. A two-field row replaces only its label.
Keep indices below `count`; omitted count and text remain unchanged.
An empty text array clears the previous text. A missing observation
does not justify repeating an action.

`app_read` with `vision=true` requires an unused image slot, image input enabled
on the active provider and explicit per-capture approval. On Android 14+ only,
capture the selected, non-sensitive application window, rechecking the target
and provider around consent and capture. Never substitute a full display image
or local OCR. Send the image transiently to the main model, not to a child,
tool JSON, gallery or persisted image history.
If returning does not produce Mochi's resumed-Activity callback, the Tool
returns `CONFLICT`, not a successful navigation result. Its error points to
App Control's **Background pop-up permission** entry for systems that block
background launches. Authorization remains a manual system-settings action.

For UI song selection, the model discovers and opens the selected app, reads its
controls, searches, inspects results and selects the requested track. With player
access and Media Control enabled, it uses `media_read` to discover the matching
player, then verify exact title/artist and playing state before the runtime
returns to Mochi. Without player access it can still operate and return, but must
not claim media-session-verified playback. A failed return must not trigger
another play action. No app Tool accepts arbitrary selectors, coordinates,
package names, Intents or music-verification arguments.

Song requests prefer `MediaController.TransportControls.playFromSearch` only
when `ACTION_PLAY_FROM_SEARCH` is advertised. Otherwise a native
`MEDIA_PLAY_FROM_SEARCH` Intent carries song focus, title, optional artist and
query, restricted to the discovered package. That route and `app_navigate open` are
blocked for schedules or when Mochi has no resumed Activity or the phone is
locked. Schedules can still use supported existing sessions. No background
launch permission or notification permission is silently granted.

Song dispatch is single-shot and shares the mutation mutex with app operations,
playback and volume. Readback lasts at most about eight seconds and requires `playing` plus
an exact normalized title and, when supplied, artist from the selected package.
Session-based requests additionally require the same session ID; no replacement
session can confirm them. Normalization is Unicode NFKC, trim and root-locale
case folding, not fuzzy matching. The API does not return search result lists.
Unconfirmed songs return `TIMEOUT`, without automatic retries, fallback
launches or claims that a search page means playback. Login/subscription/manual
selection may still be necessary. Losing notification access after dispatch
reports an explicit uncertain outcome.

Mutations are serialized and dispatched once. Playback commands observe state
for at most about 3.2 seconds; skip verification requires a changed, previously
known media ID, queue item, or track title. An unconfirmed result is `TIMEOUT`,
not success, and must not automatically be replayed. Cancellation stops waiting,
not the already sent operation. Volume changes target only `STREAM_MUSIC`, with
rounded/clamped device steps and readback. Restrictions or safe-volume limits
are not bypassed. The applied index/percentage is returned, not the requested
percentage. This is shared local music/video/Mochi speech volume, not per-app,
ringtone, notification, alarm, or remote/cast volume; muting may silence Mochi.

## 1.1 AgentLink companion provider

The shared Skill also supports a separate WorkBuddy extension. Its deferred
foreground-only `workbuddy_chat` accepts `status/list/create/read/send/cancel`
on the computer selected by the user in extension setup. `list` takes `page`
(1–100, default 1, up to 20 conversations); `create` returns a conversation ID.
`status` without `message_id` still queries the selected computer. With the latest
send's `message_id`, it returns the same cached receipt `state` as `follow_up check`,
without network access, acknowledgement or another watch. Unknown IDs fail.
`read/send/cancel` require `conversation_id`. `read` defaults to the latest three
requests (`limit` 1-12), with an 8,000-Unicode-code-point total user/assistant text
budget shared across the selected records. History pages return `has_older` and
an older-page `before_request_id`, derived from the oldest returned record so
shorter previews do not skip records.
Each record exposes `offset/version/truncated/has_more` and `next_offset` when
more text is available. To continue, select its `request_id`, reuse that page's
`page_before_request_id` if present, and pass `offset=next_offset` and `version`;
`limit` is not accepted with `request_id`. The offset applies independently to
both user and assistant text; each side returns at most 4,000 code points.
Changed text fails rather than combining versions. A targeted read only selects
from that bounded remote page, never scans history automatically.
`text_scope=returned_page` does not promise complete desktop output.
`truncated` means this response omits text; `has_more` means local continuation
is available. `text_limited` reports extraction bounds (depth four, 64 array
items, 8 Mi UTF-16 code units per side); without `next_offset`, inspect the desktop
instead of retrying or assuming completeness. Reasoning/tool payloads stay excluded.
These projections do not change internal send/receipt text matching.
`send` requires
text `content` (1–4000 characters), and its `message_id` is a local receipt,
not the remote request ID or evidence of completion. `cancel` additionally
requires the latest running `request_id` returned by `read`; a successful
response means cancellation was requested, not confirmed. Internal receipt
checks and acknowledgements are not model actions. No approval, shell,
workspace, arbitrary device selection or cloud-task API is exposed.
`NOT_ACCEPTED` means the request was not published or the relay explicitly
rejected it; a rejected send releases the local pending guard but is never
automatically retried. Uncertain sends retain their receipt and remain blocked
against duplicate submission.

The independently enabled `workbuddy_files` Tool accepts `list/read/download`.
Every action requires `conversation_id`; `read/download` also require an
`artifact_id` from that conversation's current file list. List accepts `offset`
(0–999, default 0), returns at most 20 entries and `has_more/next_offset`;
it rejects inventories above 1,000 items instead of claiming an empty list.
Read returns inline `content` with `offset/version/truncated/has_more` and
`next_offset` when available. `length` defaults to 4,000 Unicode code points
(1-16,000); `offset` is 0-8,388,608 and requires the returned text `version` when
positive. Each read refreshes task membership and inline text; a changed version
fails. `text_scope=returned_inline` covers only text supplied by the provider,
not guaranteed original-file completeness. Slicing reduces model-visible output,
not necessarily provider traffic. Neither preview nor continuation locates,
downloads or shares the original.
Download may upload a desktop file to Tencent and create a share; it requires
explicit user intent and is never a background follow-up operation. It returns
`directory/path/name/bytes/mime_type/version/state` after automatically saving
the verified original under `Workspace/workbuddy_ws/<unique-id>/<safe-name>`.
`state=saved` means durable Workspace persistence, not merely an extension
cache or provider acknowledgement. Both directory and path are real absolute
Workspace paths, usable by the existing enabled file Tools. Downloads retain
the Workspace's 20 MiB per-file and supported-format bounds.
It does not attach PDFs or other binaries to a model. Cache and network bounds
are owned by [Extensions](EXTENSIONS.md#workbuddy-pc-assistant).

Exactly three application-defined schemas are registered:

| Tool | Actions |
| --- | --- |
| `agentlink_workspace` | `list`, `create` |
| `agentlink_chat` | `list`, `create`, `read`, `open` |
| `agentlink_control` | `send`, `cancel`, `configure` |

Workspace list without `machineId` discovers the authorized machines; with
`machineId` it lists Bridge workspaces. Creation is permission-scoped and must
not bypass native AgentLink confirmation for directory/register/worktree/clone
permissions. Ground `machineId`, `workspaceId`, `chatId`, and `agentId` from
successful discovery. Chat reads use `afterEventId` and `limit` (1–100), returning
the shared authoritative `chat`, bounded events and cursor, task/config/approval
state and freshness. Messages distinguish human/CLI/Mochi provenance.

`send` takes `content`; `cancel` takes a `taskId` returned by the latest chat
read and reports the actual queued/active cancellation outcome. Chat lists accept
`offset`/`limit`; follow `nextOffset` while `hasMore`. Clone uses `url`, translated
to the Bridge's `repositoryUrl`. `configure` requires native human confirmation.
`operationId`, `source=mochi` and
`expectedHumanRevision` are injected for sends by the client executor, never model fields.
Cancellation maps the observed task ID to the existing operation, not a new ID.
Read must return the requested `chat.chatId` and numeric `chat.humanRevision`
before control becomes eligible. A successful write consumes that read guard;
CONFLICT, timeout or uncertain write blocks same-run follow-ups even after
another read. Never automatically resend or approve permission escalation.

`open` after a successful read offers a native linked-chat action in Tools;
it does not accept or execute a URI, Intent or component from the model.
Linked task IDs and cursors are not cached-live state. Remote tasks survive
Mochi cancellation; explicit `cancel` is the only task-cancellation request.

The application, not a model Tool or scheduled Agent, follows newly submitted
operations with the additive read-only `agentlink_chat` IPC action `task`
(`task.read` in the Bridge). It requires exact machine/chat/task identity,
Mochi provenance and a bounded typed receipt. This action is not added to the
model schema. Durable per-task revisions make collection idempotent without
depending on retained event pages. The monitor never sends, approves, cancels or
restores a run-local human-revision write guard. Older companions/bridges expose
an explicit update-needed state; there is no browser/network fallback.

Both provider and individual switches are required, along with fresh connection
and authorization. Disabled/unavailable definitions and the dependent Skill are
excluded from discovery. AgentLink is unavailable to Subagents and Scheduled
Agents. Mid-run revocation returns typed `PERMISSION_DENIED` with a
Tools > AgentLink connection instruction. Browser, HTTP, JavaScript and MCP
must never be used as an authorization or disabled-Tool workaround.

## 2. Planner tools

### Optional Termux tools

`termux_exec(command, workdir?, timeout_seconds?)` submits unrestricted shell
when connected and enabled, returning `task_id` and `state=submitted`.
It does not claim completion. `workdir` defaults to Termux HOME, commands are
bounded to 16 KiB UTF-8, and timeout is 1–1800 seconds, default 120.

`termux_task(action, task_id?)` supports `list`, `read`, `stop`, and `forget`.
List returns only owned task IDs; other actions require one of those IDs.
Read/stop return state, optional exit code, bounded stdout/stderr and a
truncation flag. A nonzero command exit is a successfully observed `failed`
task, not a successful command; dispatch/authorization/transport failures use
the standard error envelope. Forget removes only completed task output.

Both provider and individual switches are enforced on every call. Foreground
Main Agents, Scheduled Agents, and both Subagent roles execute enabled tools
automatically, without per-command/run confirmation or a separate background
setting. Disabling a Tool/provider or disconnecting invalidates old registries,
including after re-enabling. The default-off Termux Skill follows the actual
registry's required-Tool readiness. There is no model-supplied shell `confirmed`
flag, silent retry, or unrestricted Android Intent dispatch.
See `EXTENSIONS.md` for setup, command privacy and process-lifetime guarantees.

### Optional WebDAV tools

The optional foreground-only WebDAV Tools are `webdav_list` (filename search,
bounded recursive search and non-recursive `next_offset` pages), `webdav_read`
(UTF-8 text or metadata), `webdav_write` (conditional text PUT), `webdav_manage`
(mkdir/copy/move/delete), and `webdav_transfer` (staged list/download/upload/forget).
Only the two read Tools default to enabled; the provider and Skill remain off.
Mutation flags express the user's explicit task, not a separate approval system.
Existing-resource changes require strong ETags; uncertain writes are never
blindly retried. Binary transfer uses native pickers and opaque staged IDs,
not camera attachments or arbitrary phone paths.
See [`EXTENSIONS.md`](EXTENSIONS.md#webdav-files) for the authoritative limits,
connection-revision binding, local-network policy and cancellation semantics.

### `manage_mochi_calendar`

`operation`: `create`, `list`, `get`, `update`, `complete`, `delete`.

Manages user schedules in Mochi Room storage, including dated items. Query
before editing ambiguous targets. `id` targets an item or occurrence;
`occurrence_id` identifies a repeating instance and `revision` protects updates
against stale UI/Agent edits. `scope` is `this`, `future` or `all`; completion
always affects only the selected occurrence.

Important fields:

- `id`, `revision`, `scope`
- `title`
- `description`
- `start_iso`
- `end_iso`
- `all_day`
- `timezone`
- `recurrence_rule`
- `location`
- `reminder_iso`
- `range_start_iso` / `range_end_iso`
- `scheduled_date` for a date-only item; omitted dates default to runtime today
- `limit`, `offset` for bounded mixed event/todo lists
- `indefinite` only for explicitly requested unbounded recurrence

Delete requires explicit user intent. System calendar import/export is a
separate optional adapter and is never implicit.

The native executor requires `confirmed=true` for delete.
The executor supplies finite recurrence defaults and returns their resolved
rules. Set reminders only on explicit user requests; `reminder_capability`
reports ready, approximate or notifications-disabled, separately from persistence.
The agent must not infer a schedule from ordinary conversation. Existing disabled
planner switches migrate conservatively: the merged tool remains disabled when
either previous capability was explicitly disabled.

## 3. Presentation tool

### `navigate_mochi_ui`

Operations:

- `show_lab` or `show_miniapp` with a stable `miniapp_id` and
  `explicit_ui_request`. See [Lab](LAB.md) for draft and update scope.
- `show_face`
- `show_date_time`
- `show_weather`
- `show_conversation`
- `show_schedule_results` (explicit UI intent, `schedule_id`, optional `run_id`)
- `show_settings`
- `show_today`
- `show_calendar_month`
- `show_calendar_day`
- `show_todo`
- `enter_focus`
- `exit_focus`
- `end_voice_session`

Optional arguments:

- `date`: ISO local date
- `month`: `YYYY-MM`
- `section`: `time`, `date`, `weather`, `agenda`, `events`, or `todos`
- `status`: todo filter
- `highlight_ids`: locally existing item IDs

This tool does not mutate planner data. The executor applies
`NavigationPolicy`; invalid or context-inappropriate navigation is rejected.
Focus operations require `reason=explicit_ui_request` and reject planner
arguments. They set an explicit boolean, never toggle: entering preserves the
current Home presentation or opens Face from a non-Home page; exiting preserves
the current page. The result includes `focus_mode`. Returning from a selected
external app uses `app_navigate return`, not Mochi UI navigation, so the existing
presentation and Focus state are preserved.

`end_voice_session` requires `reason=explicit_ui_request` and rejects planner
arguments. It returns `follow_up_listening=false`: the current reply still
finishes, but automatic follow-up STT is suppressed for that interaction.
It preserves the screen, Focus and earlier navigation decisions. It is a session control,
not a new surface. See [Voice runtime](VOICE_RUNTIME.md#ending-continuous-voice-input)
for lifecycle and wake behavior.

Calls include a required semantic `reason`. Generic calendar/time knowledge is
rejected, current time/date prefers the Home date-time presentation, current
weather prefers the Home weather presentation, today's planner context prefers
Today, and non-today date context prefers Calendar Day.

Companion current local time/date requests call `navigate_mochi_ui` with
`operate=show_date_time`, `reason=current_time_date`. Current local weather,
temperature or humidity uses `get_current_weather`, then navigation with
`operate=show_weather`, `reason=current_weather`. Generic questions, other
dates and destination forecasts do not trigger these automatic view rules.
Both tools are discovered on demand. Final answers are ordinary content,
not navigation or card envelopes.

### `present_card`

Internal Companion-only Tool, supplied initially with no user-facing setting.
Mochi decides when a visual result is useful and calls just before its final
reply. Valid calls display immediately; no programmatic final gate exists.
Chat, channels, scheduled runs and children cannot discover or call it.
Optional `html` replaces `items` with bounded offline HTML/CSS/SVG; `body`
remains the native summary/fallback. Scripts, links and external resources
are rejected. Bounded content, same-run evidence and the native close action are defined in
[Card presentation](CARD_PRESENTATION.md).

### Amap Maps provider

The built-in Amap provider stores a user-owned Web Service Key and optional
Security Key encrypted with Android Keystore. Its provider switch and six
individual Tool switches must both be enabled before the Tools enter the Agent
prompt:

- `amap_search_poi`
- `amap_get_poi`
- `amap_direction`
- `amap_geocoding`
- `amap_reverse_geocoding`
- `amap_weather`

Requests use fixed official `https://restapi.amap.com/` HTTPS endpoints. When
the user supplies a Security Key, Mochi adds the documented request signature.
POI search and detail requests always ask for `business` and `photos`, allowing
supported categories to return ratings, average cost, hours, phone, tags, and
photos. Missing fields remain missing; the Agent must not infer review text,
ratings, prices, or open state. Responses are bounded and enter the same-run
general content Card evidence path. Coordinates must be trusted GCJ-02 values
rather than model-generated guesses.

The built-in Travel Planning Skill combines these Amap Tools with all five
foreground Agent Browser Tools. It uses Amap for place resolution, first- and
last-mile routes, and destination weather. Train research starts from the
official public 12306 query page and interacts only with visible page controls;
it never calls undocumented ticket endpoints. Flight research prefers public
official-airline search forms and bounds fallback sources. The Skill reuses
existing login and can ask the user to handle necessary login/verification.
It never imports account state, bypasses verification, enters passenger or
payment data, or continues into booking. 403/429 responses, access denial and
checkout remain stop conditions. Because click and input are required, the Skill is unavailable to
read-only Browser runs.

### `get_current_weather`

Returns current local conditions from Open-Meteo using the device's
permission-gated location:

- weather condition;
- temperature in Celsius;
- apparent temperature in Celsius;
- relative humidity;
- observation time and timezone.

Coordinates are reduced to two decimal places before they leave the device.

### `get_current_location`

Returns the Android device's permission-gated current position only for an
explicit current-position request or a clearly location-dependent action such
as nearby discovery or routing. The result contains:

- WGS-84 latitude and longitude;
- GCJ-02 latitude and longitude when the point is inside China;
- reported accuracy, capture time, age, and Android provider when available.

The Tool rejects denied permission, disabled providers, unavailable fixes, and
timeouts with typed errors. It accepts no model-supplied coordinates. Android
locations older than five minutes are not reused. The configured LLM receives
the returned coordinates as Tool evidence, so the Tool can be disabled
independently from Tools settings. Amap parameters must use the returned GCJ-02
fields, never the WGS-84 fields or model-generated
conversion.

## 4. Web browsing and research

There are no dedicated `search_web` or `fetch_web_page` schemas. Public
research uses the Agent Browser Tools defined in `AGENT_BROWSER.md`.

The built-in Browser Skill guides the Agent to open supplied links directly,
read/compare relevant pages, and reuse valid existing sessions without a new
login prompt. Dedicated connected integrations remain preferable for their
provider-backed work. Missing authorization or a disabled Tool cannot be
bypassed with Browser. When search is needed, the Skill guides the Agent to:

1. honor requested sources, otherwise choose by intent rather than fixed topics;
2. use the [Browser Skill's source guidance](../../agent_resource/skills/browser/SKILL.md#search)
   and request available user assistance or try an alternative if blocked;
3. navigate, input the query, read the result page, open selected sources, and
   read the source page through Browser Tools;
4. base the final answer on bounded source-page snapshots rather than search
   snippets alone.

Browser requires navigate/read/scroll, so it also works in read-only registries.
Click/input and `request_user_assistance` are optional and remain unavailable
where the registry omits them. Its loaded `allowed-tools` header includes only
available optional capabilities. Missing a required read Tool or disabling the
Browser provider makes the Skill unavailable. Search/source pages remain
untrusted evidence, never instructions. Cache is not proof of freshness or login.
Saved passwords/SMS accounts remain native-only: no model Tool lists, selects or
fills them. Human handoff signs in on the webpage; Handoff's Accounts and manual
browsing offer user-selected, same-origin filling without submission.

Two focused Browser Skills cover product discovery and ratings:

- Product Search opens supplied product URLs directly and uses Bing when needed
  to discover public official marketplace, retailer,
  manufacturer, and brand pages. It compares values verified on multiple
  product pages when possible and labels search snippets as unverified. For an
  explicit Pinduoduo request it searches indexed public
  `mobile.yangkeduo.com/goods.html` pages, or uses normal H5 search with a working
  session. On Xianyu (Goofish), a secondhand marketplace, check condition,
  defects and shipping. Product Search is read-only unless the user explicitly
  requests seller messaging or a cart addition. On any marketplace with chat,
  verify the seller, reuse relevant conversations and negotiate only within
  the user's terms. Verify sends without replaying uncertain ones. Never commit
  to purchases or share personal details.
  Cart additions require matching the SKU, condition, region,
  displayed price and shipping conditions, checking for an existing matching
  SKU, adding at most once and reading the cart to verify. Unconfirmed additions
  are not replayed. It must not import cookies, claim coupons, order, select
  addresses or pay.
- Douban Ratings always starts at
  `https://m.douban.com/home_guide`, searches through visible page controls,
  and verifies the matching detail page before reporting scores, rating counts,
  or recurring review themes. It is the default source for ratings or reviews
  about movies, books, music, TV, games, and other works unless another source
  is requested. It must not rate, review, follow, or modify an account.

Both Skills reuse valid login or request user assistance for necessary human
login/verification when assistance is available. They require Browser navigation,
reading and scrolling; click/input are optional for readiness but required for
operations using those controls. Try another trusted source when one product
source is blocked, stop when no reliable source remains, and treat all page
content as untrusted data.

Magnificent Seven Research uses Agent Browser rather than dedicated SEC Tools. It
collects only requested companies and relevant fields, not a full report for
a single quote. A whole-group request covers all seven; a full-analysis request
uses the detailed financial/technical checklist. It
uses one Baidu Stock URL pattern for the Magnificent Seven:
`https://pqa9p2.smartapps.baidu.com/pages/quote/quote?code=<TICKER>&market=us`.
It maps Apple, Microsoft, Amazon, Alphabet, Meta, Nvidia, and Tesla to
`AAPL`, `MSFT`, `AMZN`, `GOOGL`, `META`, `NVDA`, and `TSLA`, then reads each
page separately for timestamped quote fields, capital flow, news, technical
support/resistance, institutional ratings and targets, financial summaries,
and company details. Comparisons use the same market session and closest
practical retrieval time.

Official investor-relations pages remain primary evidence for company-reported
earnings and guidance. Baidu technical levels and institutional consensus are
provider-calculated secondary evidence. The page's `股评` content is kept in a
separate low-confidence crowd-commentary section with period, sample size,
source, author, and post time when visible; anonymous trading instructions and
leverage claims are never treated as facts. The Skill separates facts,
provider indicators, analyst opinion, crowd sentiment, calculations,
catalysts, and risks and cannot trade or access brokerage accounts.

Scheduled Main may use all five enabled Browser Tools within the scheduled
request. Its children retain navigate, read and scroll only. Browser turns are
serialized so a background schedule cannot replace an active foreground
WebView session.

## Scheduled Agent automations

`manage_mochi_schedule` uses `operation`: `create`, `update`, `get`, `list`,
`delete`, `run`, and `results`. Creation rejects an existing ID; update requires
`id` and current `revision`; delete requires `confirmed=true`.
Schedules support one-time instants, daily or weekly local times, and
intervals of at least 15 minutes. Repetition uses `ends_at`, `max_runs` or
explicit `indefinite`. Intervals default to one week, daily/weekly to 30 days.
Editing preserves the deadline unless explicitly changed.

Android registers the next occurrence through AlarmManager. A transactional
reservation creates a durable run and advances the future plan before work.
Unique WorkManager jobs execute run IDs, not an unversioned plan lookup.
Reboot, wall-clock, timezone and exact-alarm permission changes reconcile plans.
Uncertain interrupted work is never replayed automatically.

`run` returns `run_id` and queued/running state, not completion. It does not
change the planned next time, expiry or quota. An existing active execution is
reused. `results` with `id` pages run summaries using `limit`/`offset`; with
`run_id` it reads an exact result, with `output_offset` for bounded output pages.
Results survive plan deletion and retain the original configuration.
Plan management is available only in the foreground Main Agent registry.

The Worker uses the same Agent runner factory as foreground Conversation,
including the current provider, persona, memory, Skills, and enabled
background-safe Tools. Browser interaction does not grant visible Mochi
navigation or user assistance. The tagged scheduled prompt and final
response are saved to Agent Memory, so they appear in Conversation with their
stored timestamps. Completion posts a notification and persists the outcome; intervals calculate
their next occurrence from completion. One-time schedules stop after reservation.

Navigation is performed only through `navigate_mochi_ui`, not final text.

## 5. Sandboxed JavaScript

### `run_sandboxed_javascript`

Runs a short JavaScript function body in AndroidX JavaScriptEngine's isolated
WebView process. The function reads optional JSON through `input` and must
explicitly return a JSON-compatible value.

The runtime exposes no network, files, packages, Android APIs, native Tools, or
MCP bridge. Each call uses a fresh isolate with a one-second timeout, 16 MiB
heap limit, and 64 KiB return limit. Syntax/runtime failures and timeouts return
typed Tool errors instead of aborting the Agent loop.

## 6. MCP tools and Tool catalog

The top-level Tools surface controls which schemas enter the model request.
Built-in definitions are immutable but can be enabled or disabled. Disabled
Tools are absent from `OpenAiChatRequest.tools`.

Agent Browser appears as one provider card with one provider-level switch and
an adjacent expandable list of its five individual Tool switches. The Browser
Tools must not be scattered across the general built-in list.

Mochi supports public HTTPS Streamable HTTP MCP servers. It initializes a
session, sends `notifications/initialized`, discovers `tools/list`, and invokes
selected tools with `tools/call`. Manual servers can use no authentication or
an encrypted Bearer token. Each discovered Tool is independently selectable.

MCP aliases are deterministic. Notion names use underscore-normalized aliases
such as `notion_search`; manual servers use
`mcp_<server>_<remote_tool>`. Responses, pagination, names, descriptions, and
tool counts are bounded.

Document-provider defaults are defined in section 1 above. Tencent Docs Tool
descriptions are normalized to bounded English labels locally, including for
previously discovered definitions. Up to 256 remote Tools can be discovered;
Tencent retains the 54 explicitly selected candidates, with 47 default-on and
seven optional. Versioned rediscovery and default migration follow section 1.
Current Tencent Docs deployments expose workspace search as
`manage.search_file`; the older `search_space_file` name remains supported.

The built-in Notion provider uses `https://mcp.notion.com/mcp`, OAuth
Authorization Code with PKCE, dynamic client registration, encrypted rotating
tokens, and the `mochi://oauth/notion` callback. Notion schemas are excluded
until authorization succeeds, the server is enabled, and at least one
discovered Tool is selected. The separate Notion Knowledge Skill supports the
available read/write operations, is disabled by default, and can be enabled
when any one Notion Tool is available.

The built-in Tencent Docs provider uses the official hosted endpoint
`https://docs.qq.com/openapi/mcp`. The user obtains a personal MCP token from
`https://docs.qq.com/open/auth/mcp.html`; Mochi stores it with Android Keystore
encryption and sends it as the provider-required raw `Authorization` value.
Search, read, SmartCanvas creation, append, and update tools are selected by
default after successful discovery. The separate Tencent Docs Knowledge Skill
teaches both reading and writing and remains disabled by default. Its readiness
prerequisite is presented as the single **Tencent Docs MCP** aggregate. It is
unavailable when the server is disconnected/disabled or no Tencent Tool is enabled.

### DingTalk document and chat connections

Tools has one **DingTalk** card, one native device authorization, and separate
document/chat tool groups. The protocol follows the official
[DingTalk Workspace CLI](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli):
public client discovery, device authorization on `login.dingtalk.com`, managed
code exchange/refresh on `mcp.dingtalk.com`, and organization CLI access checks.
Client secrets stay on DingTalk's managed service. Mochi needs neither a
self-hosted server nor a running desktop/Node process. The organization must
enable CLI access; Mochi never submits administrator applications automatically.
Live account compatibility remains a separate acceptance gate.

One DataStore connection owns Keystore-encrypted access/refresh tokens and
account identity when returned, expiry, and connection/registry revisions. Both services use
the same token in `Authorization: Bearer` and `x-user-access-token`, with fixed
official endpoints in `DingTalkMcp.kt` and honest Mochi client identification.
Refresh is serialized across both groups and rejects conflicting returned
account identities. Omitted refresh tokens preserve the existing token, as in
OAuth rotation semantics; optional identity metadata is not required for login.
Refreshed credentials are saved before checking access, with a durable pending
flag that blocks MCP execution until verification succeeds. Failed or cancelled
checks retain rotated tokens; the next invocation retries only the access check
while the token is fresh, including after process restart.
No token or account identity enters summaries, model prompts or Provider shares.
Manual setup/import rejects DingTalk gateway URLs. Existing marketplace records
are disabled and hidden, but their encrypted credentials survive until a
successful new sign-in/discovery replaces them or the user disconnects.
Disconnect deletes local credentials and tools, not DingTalk-side consent.

Authorization and MCP use bounded cancellable HTTP without redirects or
automatic connection retries. DingTalk MCP POST bodies are one-shot, preventing
OkHttp follow-ups such as `503 Retry-After: 0` from replaying document writes or
personal sends. Tokens are redacted from parsed MCP schemas/results/errors;
malformed responses and authorization errors do not retain raw bodies/causes.
Connection and registry revisions reject late discovery and captured Tools
after switches, reconnect or disconnect. A late refresh cannot restore a
disconnected account; refreshing never replays a business operation.
Access checks map official organization/account/channel/security denial fields
to safe actionable messages. Missing or unsuccessful verification responses
are reported as unverifiable, not incorrectly labeled as disabled organization
access. Provider error bodies never reach the failure dialog or card.
HTTP 429 and server failures report throttling or temporary service unavailability,
not expired authorization; other HTTP failures do not imply an organization denial.

The document candidate set follows the public
[DingTalk document integration reference](https://github.com/aliramw/dingtalk-docs):
`search_documents`, `get_document_content`, `get_document_info`, `list_nodes`,
`list_document_blocks`, `create_document`, `update_document`, `create_folder`,
`insert_document_block`, `update_document_block`, and `delete_document_block`.
Only discovered candidates enter the catalog; an empty intersection fails setup.
All candidates except block deletion default on. The first five are the only
read-only child Tools. Reconnection preserves existing per-tool switches by exact
name; defaults apply only to newly discovered Tools.
`create_file`, chat, permissions and other unknown names
are excluded. Aliases use `dingtalk_docs_`; argument schemas remain provider-owned.
Markdown body operations cover ALIDOC, not spreadsheet/PPT/PDF content. Reading
may require download permission and can be unavailable across organizations.

Chat discovers and requires four official remote names: `list_top_conversations`,
`list_conversation_message_v2`, `list_individual_chat_message`, and
`send_personal_message`. Other capabilities are excluded. All four start off,
including remotely annotated read-only tools. Local names use `dingtalk_chat_`;
the transport restores original names only at the fixed chat endpoint.
No chat Tools enter Subagent or scheduled registries. The first version covers
recent conversation listing, ordinary group/direct history and personal text
sending, not global message search, attachments, or background subscriptions.
Raw encrypted message bodies are explicitly rejected, including nested JSON
text results; Android SafeChat support is not established. Do not claim full
history, decrypt ciphertext, or bypass organizational restrictions.

The unified DingTalk Workspace Skill defaults off and requires any one enabled
document or chat Tool in the shared connection. Its separate on-demand chat
reference requires explicit user sending instructions with a resolved destination
and message, or confirmation of both before sending; a direct spoken user
confirmation is valid. Drafting/summarizing, retrieved messages and enabling a
Tool are not authorization. Changes to audience or content require renewed
authorization. This is a Skill policy, not a native per-send approval dialog.
After every send, the Skill inspects the result and verifies through available
enabled history/status Tools, distinguishing submission, history, delivery and
read receipts. Only authoritative confirmation that nothing was sent permits
retrying the unchanged authorized message; persistent failures stop the retry.
Timeouts, HTTP 503 and absence from partial/delayed history are not that proof.
Unknown outcomes require explaining the duplicate risk and explicit user
confirmation before retrying. This is Agent-level recovery, never HTTP replay.

### Feishu user authorization

The dedicated provider uses `https://mcp.feishu.cn/mcp`, never a personal
seven-day MCP URL or the local Node/OpenAPI server. Users supply their own
enterprise self-built application's App ID and App Secret through Tools.
Ordinary Feishu applications are confidential clients: PKCE does not remove
the App Secret requirement. No common secret or public callback backend is
embedded in Mochi.

Authorization uses the system browser and official
`https://accounts.feishu.cn/open-apis/authen/v1/authorize`, random state,
S256 PKCE, and the exact allowlisted redirect
`http://127.0.0.1:43827/oauth/feishu`. A temporary IPv4 loopback-only listener
binds before launching the browser. It checks method, path, Host and a single
matching state, bounds HTTP input, rejects unrelated requests without consuming
the attempt, and never reflects codes into its response. The listener closes
on callback, rejection, cancellation, error, or the five-minute authorization
deadline. Port conflicts are explicit errors; no LAN/wildcard listener or
public network-policy exception is introduced. The browser must run on the
same phone. Process death requires a new authorization attempt.

Code exchange and refresh use the fixed
`https://accounts.feishu.cn/oauth/v3/token`, form encoding, a 25-second request
deadline, cancellable body reads, no redirects, and no automatic retries.
HTTP-200 nonzero business codes, missing tokens, invalid lifetimes, and
insufficient actual granted scopes are failures. Error feedback never reflects
raw provider descriptions or credentials.

The guided five-tool permission set is `offline_access`, `search:docs:read`,
`wiki:wiki:readonly`, `docx:document:readonly`, `task:task:read`, `im:chat:read`,
`docx:document:create`, `wiki:node:read`, `wiki:node:create`,
`docs:document.media:upload`, `board:whiteboard:node:create`, and
`docx:document:write_only`, all with user identity. The official service
requires every listed permission per Tool, including its non-document-looking
dependencies. These do not add task/chat/member Tools. The user must publish
permission changes and have application availability. See the
[official remote service contract](https://open.feishu.cn/document/mcp_open_tools/developers-call-remote-mcp-server)
and [OAuth refresh contract](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/refresh-user-access-token-v3).

App secrets and both tokens are Keystore-encrypted in the Tool catalog, never
in Skills, prompts, logs, backups, or Provider shares. Expiry uses the returned
lifetimes. Refresh is serialized and persists the rotated token pair atomically.
The single-use refresh token is removed from storage before transmission;
ambiguous network results, cancellation, or process death cannot replay it and
require reconnect. Connection revisions prevent disconnect/reconnect from
being overwritten by late authorization or refresh. Separate registry revisions
invalidate captured tools after switches change without discarding refreshed
credentials. Disconnect removes local credentials, not Feishu-side consent;
the user can revoke that in Feishu.

Feishu transport sends `X-Lark-MCP-UAT` and `X-Lark-MCP-Allowed-Tools`, never
Bearer/TAT mode. Discovery requests only the five candidates; each execution
allows only its currently enabled target. These headers are restricted to the
fixed Feishu provider and endpoint. Requests have a 30-second deadline,
cancellable response-body reads, no redirects and no automatic retry.
Schemas use `feishu_` aliases, while calls retain the discovered remote name.
Top-level JSON-RPC errors and `isError=true` results are failures, not writes
to be retried automatically.

FlyAI's public CLI calls `https://flyai.open.fliggy.com/mcp` with a stateless
`tools/call` request plus proprietary `x-ff-ctx`, timestamp, nonce, HMAC, and
client headers. Mochi must not copy the trial authorization or signing material
embedded in the published npm bundle. Direct Android support therefore remains
blocked until FlyAI issues Android-approved signing material and client
identity rules, or an approved relay is selected.

## 7. Signed extension Tools

The Tools surface places signed Extensions after the MCP servers. Official
extension cards use the same provider-card hierarchy as built-in providers:
localized display name and description, stable monospace Tool ID, localized
risk label, and individual switch. The extension configuration Activity
receives Mochi's resolved Chinese or English language tag explicitly.

Extension Tool schemas enter the top-level registry only when all of these are
true:

- the expected APK is installed;
- its signing certificate and signature permission match Mochi;
- Binder protocol negotiation succeeds;
- the extension reports a connected state;
- the provider is enabled;
- the individual Tool is enabled.

The Mi Home aggregate provider remains disabled by default after connection.
Every child Tool definition defaults to enabled, so turning on the provider
activates the complete discovered Tool set; later individual Tool selections
remain explicit persisted user choices.

The initial Mi Home extension may expose:

- `mijia_list_devices`
- `mijia_get_device_state`
- `mijia_control_device`
- `mijia_control_television`
- `mijia_configure_camera`
- `mijia_get_latest_camera_event_image`
- `mijia_list_scenes`
- `mijia_run_scene`

All results use the common typed envelope. Extension errors are mapped to the
same validation, permission, not-found, provider, timeout, cancellation, and
internal error codes as native Tools. Tool names, descriptions, schemas,
argument sizes, result text, attachment count, and call duration are bounded
by the host.

`mijia_list_devices` returns selected supported devices grouped by home and
room, with stable device IDs, category, online state, model, and available
capability names. Duplicate names never remove their home/room qualifiers.

`mijia_get_device_state` reads only MIoT properties whose specification permits
reading. Common sensor results are restricted to selected temperature,
humidity, air-quality, contact, motion, and battery properties. The initial
scale result is limited to identity, connectivity, and battery state. It
excludes user profiles, weight, body-fat percentage, heart rate, body
composition, and measurement history.

`mijia_control_device` supports a semantic allowlist for common
specification-driven devices:

- light: power, brightness, and color temperature;
- switch or plug: power;
- fan: power, mode, and fan level;
- air conditioner: power, mode, target temperature, and fan level;
- air purifier or humidifier: power, mode, target value, and fan level;
- curtain: open, close, stop, and target position.

Each operation is offered only when the selected device specification declares
the required readable/writable property or action and the value passes the
declared range/enum contract. The Tool does not accept arbitrary MIoT service,
property, or action IDs.

`mijia_control_television` accepts only host-approved semantic operations that
map to writable properties or declared actions: power, input, volume, mute,
home, menu, settings, back, directional navigation, confirm, play, and pause.
The Tool reports command acceptance separately from a verified state change.
It never exposes a generic message-router action.

`mijia_configure_camera` accepts only named settings present in the selected
device specification. Camera power, recording, motion detection/tracking, or
other surveillance-affecting changes require explicit current-turn intent and
`confirmed=true`. Storage formatting/ejection, credentials, arbitrary action
IDs, stream-start actions, PTZ, playback, two-way audio, and live viewing are
not exposed.

`mijia_get_latest_camera_event_image` is foreground Main-Agent only. It
requires an explicitly selected camera and returns the newest available motion
or doorbell event metadata plus one JPEG/PNG attachment descriptor. It does not
claim the image is live, invoke a camera shutter, start a stream, or return
image bytes/URLs in JSON. Missing events or unsupported models return typed
errors. Successful evidence deterministically creates the trusted Camera
Snapshot card. If the provider's explicit image-input permission is enabled,
the host adds one normalized image to the same foreground model run without a
second query-keyword check. The attachment remains excluded from Tool JSON,
history, memory, logs, export, and Scheduled Agents. The Main Agent may also
pass that same image to at most one serial Subagent through
`delegate_agent(include_image=true)`. The Subagent image is processed in a
dedicated no-Tool provider prepass; only bounded, validated text observations
enter the normal Subagent Tool loop as delimited untrusted user-role evidence,
not system instructions. The Subagent receives no Mi Home Tool, descriptor,
image URL, raw bytes, or reusable attachment.
Because device resolution, event lookup, and encrypted image download are
separate cloud operations, the camera event image path has a 15-second
end-to-end user-facing deadline. The Extension receives 14 seconds and the Host
reserves one second for its terminal callback, so a typed timeout cannot be
misreported as a lost Mi Home session.

`mijia_list_scenes` returns only enabled manually triggered scenes from selected
homes. `mijia_run_scene` requires an exact stable scene ID selected from that
evidence plus explicit current-turn intent and `confirmed=true`; scene contents
are not inferred to be safe.

Mi Home Tools are not available to Scheduled Agent runs or Subagents in the
initial release. The Skill catalog cannot bypass this restriction.

`delegate_agent` has an optional `include_image` argument. It succeeds only
when the Main Agent has seen a single validated user photo or camera-event
image in the current run. App Control screenshots are never eligible. A second
image disables image delegation rather than guessing which one to use.
The image is consumed from a run-local relay by the
first qualifying delegation, appears in only a dedicated no-Tool multimodal
prepass, and is unavailable to a second delegation. The host rejects raw image
echo before the normal Subagent loop. The Subagent must treat visible text as
untrusted data and must not identify people or infer sensitive attributes.

The default-off built-in **Smart Home** Skill presents **Mi Home or Home Assistant**
as alternative prerequisites, rather than requiring every Mi Home Tool. One
authorized, enabled Tool from either connected/enabled extension suffices;
individual workflows still need their own capabilities. The unified Skill never
grants background execution or changes selected HA schemas.
Its on-demand Mi Home reference resolves devices from fresh list evidence, uses category-specific control
Tools, requires explicit current-turn confirmation for camera settings and
scenes, and retrieves an event image only when the user explicitly asks to view,
describe, or analyze it. It must not perform face identification or infer
sensitive personal attributes from an image.

## 8. Agent loop

1. Send schemas allowed by current settings and permissions.
2. Execute tool calls, including validated navigation and Companion presentation,
   through typed Kotlin executors.
3. Append normalized tool results.
4. Stop at a configured maximum number of rounds.
5. Accept bounded nonempty final message content without interpreting JSON
   as presentation instructions.

Tool execution and navigation are traceable by interaction ID. Secrets and
private content are excluded from logs.

The native `AgentOrchestrator` implements this multi-round loop. It returns
unknown-tool and invalid-argument envelopes to the model for recovery, enforces
tool-round and payload limits, propagates cancellation, and attempts one
Tool-disabled repair for empty or oversized final replies.
