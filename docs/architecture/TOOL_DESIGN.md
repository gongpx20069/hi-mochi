# Tool discovery and disclosure

This is the single authority for **which Tools the model sees, how
`tool_search` loads them, and how the model/tool loop continues**.
[Tool contracts](AGENT_TOOLS.md) owns individual executor schemas, provider
allowlists, permissions and side effects. [Technical design](TECHNICAL.md)
owns Provider transport and Skill document format.
[Prompt architecture](PROMPT_ARCHITECTURE.md) owns instruction sources and
request assembly. Do not copy their inventories
or execution policies here.

## 1. Scope and ownership

The implementation uses an ordinary function named **`tool_search`** on both
Chat Completions and Responses. Search is local; Provider protocol selection
follows the connection configuration.

The complete, enabled, actor-scoped `ToolRegistry` remains local. A separate
run-owned disclosure state starts with the base set below and adds selected
definitions after search. Being registered, enabled, model-visible, and
authorized to execute are different states.

- `ToolCatalogRepository` owns configuration and live availability.
- `ToolRegistry` owns immutable source definitions, preparation and discovery-context callbacks,
  argument dispatch and availability checks; executors retain their existing
  live revision/permission checks. Prepared model definitions belong to the
  run's disclosure state, not the original provider catalog.
- `EnglishToolSchemas` owns prepared model-facing annotation copies and their
  source-versioned derived cache, never original UI metadata or execution.
- `AgentOrchestrator` owns one disclosure state per run, continuation history,
  cancellation and existing round limits.
- Search metadata/indexes are derived from that registry, never another
  actor's registry. They contain no credentials or user documents.
- `MochiSkill.resolveTools` owns shared relation resolution for Skill readiness,
  loaded `allowed-tools` headers and Skill-scoped search.
- Skill readiness uses the full authorized registry, not the disclosed subset.
  Reading a Skill never enables a Tool or automatically loads a whole provider.

Disclosure and search state are run-local. The runtime owns the foreground
model-request deadline independently of discovery.

## 2. Initial disclosure

The shared initial allowlist has **10 entries including `tool_search`**.
Only entries actually available in the calling registry are disclosed.

| Purpose | Initial Tools |
| --- | --- |
| Discovery and instructions | `tool_search`, `load_skill` |
| User assistance | `request_user_assistance` |
| Local context | `get_current_location` |
| Browser | `browser_read`, `browser_navigate`, `browser_click`, `browser_input`, `browser_scroll` |
| Delegation | `delegate_agent` |

Local Companion requests additionally receive `present_card`, for up to **11**
initial schemas. It is internal, has no user Tool setting, and is absent from
Chat, channels, scheduled runs and Subagents, including their search results.
See [Card presentation](CARD_PRESENTATION.md) for its immediate-display contract.

The system prompt contains a **Mochi capability index**, not another schema
list: `recall_memory`, `navigate_mochi_ui`, `manage_mochi_calendar`,
`manage_mochi_schedule`, `follow_up`, `get_current_weather`, `camera_capture`, and
`run_sandboxed_javascript`. These eight schemas are deferred. Skill
associations, settings and execution permissions apply independently of disclosure.
The shared initial Tools are not repeated in that index. Search covers every
authorized Tool, not just the index.

This list does **not** enable disabled groups, grant Android permissions, install
extensions, create logins, or change actor scope. In particular, memory still
requires Daily journal and children never gain delegation, App Control, or
Media Control or phone camera merely because these names are in the Main Agent base list.
Scheduled/child runs use the intersection with their existing scoped registry.
`load_skill` exists only when that registry has usable Skills.

Every other authorized Tool is deferred: the five App Control and four Media
Control Tools, the five native Workspace Files Tools, `deliver_message_to_channel`, Amap, document-provider MCP Tools,
AgentLink, optional extensions, custom MCP and custom REST. Their individual
names and supported operations belong only in the executor/provider documents.
New Tools are deferred unless explicitly added to this base policy.

## 3. What the model sees

Initially the model receives base schemas, the existing lightweight Skill
metadata, and instructions to use `tool_search` for additional capabilities.
It does not receive every deferred Tool's name/description or any unselected
parameter schema. The model writes English capability queries containing the
service, operation and object, or an exact Tool name. It translates non-English
user wording itself; users can continue conversing in their preferred language.
This is schema/prompt guidance, not an ASCII or language-rejection rule.
The search entry does not embed the entire catalog.

Searching means **finding a Tool**, not executing it. For example, the query
"Tencent Docs add spreadsheet fields" loads the matching definition; it does
not create fields or contact a document API.

```mermaid
sequenceDiagram
    actor User
    participant Host as Mochi on phone
    participant LLM as Selected model
    participant Index as Local authorized Tool index
    participant Executor as Real Tool executor
    User->>Host: Task
    Host->>LLM: Base tools including tool_search; no deferred schemas
    LLM-->>Host: Call tool_search(query, limit)
    Host->>Index: Match names/descriptions and check live availability
    Index-->>Host: Selected complete definitions within budget
    Host->>Host: Add definitions to this run's visible set
    Host->>LLM: Search result + selected definitions in next request tools
    LLM-->>Host: Call a selected real Tool with arguments
    Host->>Host: Check visibility, live authorization and cancellation
    Host->>Executor: Validate and execute once
    Executor-->>Host: Typed result or explicit error
    Host->>LLM: Matching Tool result and same-run history
    LLM-->>Host: Continue, search again, or give evidence-based final reply
    Host-->>User: Verified result or honest limitation
```

Initially disclosed Tools can be called immediately, skipping search. Browser remains an initial
group for page actions only. The index distinguishes scheduled Agent runs
from local `follow_up` checks, which monitor conditions without invoking
an Agent on each check. App and Media workflows use the existing `app-assistant` Skill directory
and `tool_search`; all nine Tools are optional Skill associations. A missing
schema means undisclosed, not necessarily disabled or absent. Only live
discovery/readiness establishes unavailability. A request to put a shopping comparison into
a document may search for document Tools later in the same run.

## 4. Search and budgets

`tool_search` accepts a nonblank `query` (up to 512 characters), optional
integer `limit` (1-8, default 5), and optional `skill_name`. Unknown fields,
invalid types and empty queries return the normal `INVALID_ARGS` envelope.

### Skill-scoped search

`skill_name` is the exact standard name from this actor's visible Skill
metadata, identical to the name used by `load_skill`: 1-64 lowercase ASCII
letters/digits with single separating hyphens. It is a hard candidate filter,
not a ranking hint, authorization grant or request to load every associated
schema. Omission searches all currently available actor-owned Tools.

The English parameter description is maintained in the
[tool_search schema](../../agent_resource/tools/builtin/tool_search/definition.json).

Exact-name lookups already rank first and do not need a Skill lookup; omitting
redundant scope avoids extra arguments and repository reads. If supplied anyway,
the scope still applies strictly.

For example:

```json
{"query":"Add fields to a smart table","skill_name":"tencent-docs-knowledge","limit":5}
```

The shared relation resolver combines original mandatory declarations,
explicit optional Tools and provider-associated names (matching any declared
provider prefix), intersected with the
actor's live available registry. Mandatory/any-provider readiness remains a
separate check; optional Tools never block readiness. Installed Skills without
Tool declarations have an empty scope, not unrestricted search. The host does
not infer associations from translated instructions or maintain a second map.

The model may read a Skill first for workflow guidance, but scoped search does
not force an additional `load_skill` round or translate its body. The last-read
Skill never implicitly changes later searches. The run gates lookup on its
visible Skill metadata and reloads the enabled original Skill before search
and before publication; relation changes or Skill edits/revocation during the
search return `STALE_REF` without loading new definitions.
Named lookup reads current overrides without rebuilding every Skill or reading
unrelated journal permissions. Name/dependency parsing stops at the closing
frontmatter delimiter instead of splitting instruction bodies. Neither
optimization caches live enablement.

| Condition | Result |
| --- | --- |
| Malformed/ambiguous name or invalid argument | `INVALID_ARGS` |
| Unknown, disabled or actor-unlisted Skill | `NOT_FOUND` |
| Skill's mandatory/provider requirements unavailable | `PERMISSION_DENIED` |
| Empty association set or no lexical match in scope | `NOT_FOUND`; explicit suggestion to refine or omit scope |
| Skill or resolved relationship changes while searching | `STALE_REF` |

No error silently falls back to global search. Exact names also obey the
scope; the model must make a separate broader search if appropriate. Scope
does not hide previously loaded Tools or replace execution-time authorization.
Results include `candidate_count` and, when specified, `skill_name`; each
`loaded_tools` entry contains its `name` and optional structured `context`,
without repeating descriptions supplied in the next request's full schema.
Context is fetched only for selected, budget-fitting Tools, refreshed on each
search and revalidated against live Tool/Skill availability before publication.
It is result data, not a schema annotation or English-translation input.
The result data has the same 128 KiB ceiling as the schema budget; an oversized
result fails explicitly without truncation or adding newly visible definitions.
Channel destination data follows [Channels](CHANNELS.md#explicit-text-delivery).

### Skill Tool directories

`load_skill` returns its normal `name`, `location` and `content`. On the first
page, `content` contains the full English Skill document followed by a related
Tool directory. The directory includes only `resolveTools` associations that
are available to this actor and whose full definitions were **not supplied in
the invoking model request**. A Skill using only available base Tools has no
appendix or empty heading. The existing `allowed-tools` header is unchanged.

Each directory line is `name: description`. Names are complete; descriptions
come from the English discovery metadata, not preparation of nested parameter
annotations or a separate summarization request. Whitespace is collapsed. Descriptions of at
most 100 Unicode code points are preserved; longer descriptions use at most
97 code points, ending at a word boundary when possible, followed by `...`.
The inclusive cap is 100 code points, not bytes or tokens. Full schemas and
their safety/argument constraints are never truncated by this directory.

The appendix explicitly says that entries are not callable schemas. The model
selects a name, calls `tool_search` with that exact name and `limit=1`, then
waits for the next request's full definition before executing. Capability
queries can still use BM25 with optional Skill scope. Initial Skill metadata
does not contain the directory, and loading a Skill never executes its Tools.

Entries are name-sorted. Each appendix page, including its heading and notice,
is bounded to 12 KiB UTF-8. A partial page includes `next_tool_cursor` alongside
`content`; passing it as `load_skill.tool_cursor` with the same `skill_name`
returns only the next directory page, not the Skill body again. The cursor
binds to the original Skill and current rendered directory contents. Skill
changes or changes to directory membership, excerpts or relevant disclosure
invalidate it with `STALE_REF`;
the caller must load again without the cursor. Malformed cursors return
`INVALID_ARGS`; pages never silently omit remaining entries.

The run-owned discovery layer supplies immutable actor definitions and the
actual request's supplied names. No global directory/permission cache or new
relationship map is maintained. `load_skill` retains its live Skill and
relationship revalidation before publication; search and execution keep their
own independent checks. Directory inclusion is not permission to execute.

The result remains in same-run Tool history. Later rounds do not append the
directory again automatically, but still carry the earlier result. Loading a
schema later does not rewrite old results to remove its directory line.
Reuse a previously loaded Skill unless its instructions or availability need
refreshing. This feature does not implement conversation-history compaction.
[Run context management](AGENT_CONTEXT_MANAGEMENT.md) can replace older complete
assistant-call/result blocks with an untrusted execution summary. Disclosure,
round/delegation counters, trusted card evidence and image-relay ownership remain
program-owned state, not reconstructed from summaries.

### Model-facing language and preparation

Tool descriptions and schema text annotations presented to the Agent are
English. Quoted channel display names appended to delivery parameter descriptions
are application data: they retain their original language after English instruction
validation, without a translation/model request. This context is prepared once per
disclosed Tool per run, included in schema byte budgets, and never added to the
search index or initial base-only request. UI/catalog source metadata remains
separate and unchanged. Protocol
identifiers, property names, required lists, enum/const/default/example values,
references and validation constraints are preserved, including Chinese literals
required by an upstream API. This policy concerns instructions in schemas,
not user messages, business data or ordinary Tool results. Skill metadata and
the instruction-bearing `load_skill` result follow the
[English Skill contract](TECHNICAL.md#2-runtime).
Recognized annotations are `description`, `title`, `$comment`,
`markdownDescription`, `enumDescriptions`, `x-enumDescriptions` and
`x-enum-descriptions` at function/schema nodes. Arbitrary vendor fields are not
guessed to be prose; integrations must use these annotation fields.

`EnglishToolSchemas` prepares model-facing copies. English/Latin-script text
and punctuation are reused without a model call; this fast path is not a
semantic language classifier. Non-Latin text annotations use the active
connection with a standalone translation prompt, like the journal's isolated
generation path: only annotation IDs/texts are sent, with no persona, history,
memory, unrelated Skills, callable Tools, or complete schema. Skill preparation
reuses this mechanism with its own paragraph-translation prompt and cache-key
namespace. Source text is untrusted
translation data. The typed result must contain exactly the requested IDs and
English text. The host replaces only those annotations in the original
schema; it never accepts a model-generated replacement schema.
If an otherwise correctly identified response retains non-Latin text, one
additional isolated request rewrites only the affected annotations. Both
responses must satisfy the same final constraints; there is no unbounded retry
or language-validation bypass.

Static native Tool definitions are authored in
`agent_resource/tools/builtin/<name>/definition.json`; Kotlin retains typed
execution and live authorization. Tencent's curated discovery descriptions and
fingerprint-bound English annotation maps live under
`agent_resource/tools/tencent-docs/`. The build packages these read-only
resources with an integrity index. A bundled annotation map applies only to
the exact Tool name, source-schema fingerprint and translation-policy version.
Only recognized prose annotations change; the original schema remains the
authority for identifiers, validation and literal values. A source change
misses the bundled map and uses the existing source-keyed cache/translation
path. Bundled resources are not app-cache entries and survive cache clearing.

English preparation is source-independent: native Tools, first-party extension
Tools, Notion/Feishu/DingTalk/custom MCP, REST and AgentLink use the same annotation
policy. First-party static definitions are authored and checked in English.
Only reviewed, fingerprint-matched external schemas have bundled annotation
maps; a provider name never implies that its live catalog is already English.
Feishu and DingTalk document/chat tools have curated English discovery summaries under their
`agent_resource/tools/<provider>/descriptions.en.json` directories. They replace
non-English top-level descriptions only; already-English provider descriptions
and all parameter schemas remain unchanged. These summaries are not complete
schema translations. Tencent's existing fingerprint-bound annotation maps are
retained; authenticated current Feishu/DingTalk Chat catalogs and unseen
parameter annotations require actual source capture before new maps can be
reviewed and bundled. Public English documentation is not proof of English
`tools/list` responses, and no undocumented language parameter is sent.
Unseen or changed remote schemas retain the shared cache/translation path.
Provider-folder README files record public reference review and limitations.
Public catalog additions do not expand executor allowlists automatically;
discovery summaries are maintained in English without rewriting already-English
upstream metadata or fabricating authenticated schema fingerprints.
Non-English enum, const, default and example literals are preserved rather
than translated as instructions.

Discovery prepares only names/top-level descriptions for its local index.
Runner construction does not translate unselected complete schemas. The first
model request prepares the available base set; search prepares only selected
complete definitions and caches successful preparations in the run. Byte
budgets use the prepared schemas, not an estimate from original text.
Cancellation, current Tool availability and Skill revisions are rechecked
after preparation before publication. No incomplete or stale definition is
disclosed. Unselected nested annotations do not delay ordinary conversation.

MCP connection/discovery/import and REST metadata updates warm the cache after
the configuration transaction, never inside it. Extensions, old configurations
and evicted cache entries are prepared when selected for disclosure.
Content-addressed app-private cache entries include the source schema and
translation-policy version in their key; source changes require preparation
again. Cache size and translation batches are bounded. Cancellation cannot
publish an unfinished result, and active Provider changes cancel translation.
The foreground model-request deadline applies to each translation request,
not the entire preparation pass.

Preparation errors surface explicitly; there is no fallback to untranslated
instructions. Initial base-schema or discovery-metadata failures block that
initial disclosure. Selected deferred-schema failures stop that discovery
result without publishing a partial definition set. An unselected Tool's
nested annotations do not require preparation. Saved connection metadata is
retained if preparation fails and may be retried before use. Invalid derived cache entries
are removed with an explicit error; the next preparation attempt regenerates
them. Cache misses can consume model quota; English schemas and valid cache
hits do not. A final Agent-loop guard
rejects unprepared non-English annotations before any model request.

### Ranking and visibility budgets

Search is deterministic and local:

1. Filter to the current registry, live enabled/connected candidates and the
   optional resolved Skill scope.
2. Prefer exact names; split identifier separators/camel case and normalize
   case/Unicode. Index names and descriptions, not nested parameter prose.
3. Rank lexical matches with BM25 and a name boost. Include Chinese character
   bigrams and a small shared Chinese/English capability vocabulary. It is not
   an embedding model and must not pretend to understand arbitrary synonyms.
4. Select ranked complete definitions subject to count and serialized-byte
   budgets. Ties use stable names. Return loaded names and
   explicit no-match/omitted-budget information.

One immutable index is built per run. Scoped search skips excluded entries
before scoring and Top-K selection, while retaining full-registry document
frequencies and length statistics. It does not rebuild per-Skill indexes or
filter an already truncated global Top-K; eligible Tools keep their original
relative BM25 ordering. There are no embeddings, extra inference requests or
cross-run permission caches.

Budgets count compact UTF-8 JSON, including array separators, not characters
or a fixed number of bytes per token. The next request's visible Tool array
is bounded to 128 KiB; the foreground base set has a 32 KiB regression budget.
These are repository engineering thresholds, not Provider API/context limits
or experimentally established latency optima. The base threshold fails a
regression test rather than truncating definitions at runtime.
Admission reserves two extra bytes per ordinary function for the Responses
adapter's flattening/default `strict:false`, so the cap holds for both APIs.
Search never truncates a schema, deletes required fields, or loads the whole
catalog on a miss. An oversized candidate is explicitly reported; the model
can narrow the query or explain the limitation. Existing definitions are
deduplicated, and search results contain metadata rather than another copy of
the entire schema.

Within a run, loaded definitions remain available without searching again.
Each availability pass reads one catalog snapshot for the requested names,
and at most one live snapshot for each requested extension/AgentLink provider.
Main, scheduled and child registries intersect the answer with their own names;
Skill readiness uses the same batched path. Snapshots are local to a single
pass, never a cross-round permission cache. Search checks again before publishing
its selection, and execution still checks current permission for the individual
Tool before dispatch. Provider executors retain their own revision guards.
New top-level runs start with their own base set. A cancelled search cannot
publish new definitions. Disable/revocation removes visibility and blocks
execution; changing visibility is never an authorization grant. Unsupported
or undisclosed calls return explicit errors rather than guessing or silently
executing a Tool that the model has not loaded.

## 5. API continuation

Both current paths expose the same ordinary **function** named `tool_search`.
Both must return a result for the search call **and** put loaded definitions
in the next request's `tools`.

| Step | Chat Completions | Responses, ordinary-function path |
| --- | --- | --- |
| Search declaration | `type: function`, `function.name: tool_search` | Flattened `type: function`, `name: tool_search` |
| Model requests search | `assistant.tool_calls` | `function_call` |
| Host returns search result | `role: tool`, matching `tool_call_id` | `function_call_output`, matching `call_id` |
| Definitions become callable | Next request's `tools` | Next request's `tools` |
| Real Tool execution | Later `tool_calls` | Later `function_call` |

The search result alone is not a callable definition. Conversely, updating
`tools` without completing the search call breaks the conversation protocol.
Preserve all call/result associations, multiple calls in the same response,
and Responses reasoning/opaque continuation. Final-response repair remains
Tool-disabled. Calls may only use definitions supplied in the request that
produced them; a search cannot authorize a speculative sibling call in the
same model response.

```mermaid
flowchart TD
    A[Next model step] --> B{Needs another Tool?}
    B -->|Yes| C[Call ordinary function tool_search]
    C --> D[Phone searches authorized local registry]
    D --> E[Return search result; add selected schemas to next tools]
    E --> A
    B -->|Already loaded| F[Model calls real Tool]
    F --> G{Live authorization and arguments valid?}
    G -->|No| H[Return explicit Tool error]
    G -->|Yes| I[Execute once and observe result]
    H --> A
    I --> A
    B -->|Task complete| J[Reply with verified result]
    A -. Cancellation or round limit .-> K[Stop; do not replay uncertain writes]
```

Search shares existing Tool-round limits and cancellation. It is not business
evidence for cards. A timeout does not imply a write failed; existing executor
readback/idempotency rules remain authoritative.

## 6. Measurement and acceptance

The base-schema measurement must construct the real Kotlin Tool definitions,
not approximate source-code lengths. Record the ordinary Chat array and the
actual Responses-adapter array separately, including `tool_search`. Prompts,
Skill bodies, conversation history, results and HTTP headers are additional.
Do not convert byte counts into claimed model token usage without tokenization.

`BaseToolSchemasTest` constructs all real foreground base definitions with
fail-fast dependencies, asserts exact membership of the base policy, and
serializes both protocol arrays without executing any Tool or calling a model.
It reports the measured sizes and enforces the 32 KiB budget for both APIs.
Actual actor runs may send less when a base capability is unavailable.

The base array avoids a discovery round for common Browser, App and Media
tasks. Large or uncommon provider schemas stay deferred.
This is a payload-size decision, not a measured token, accuracy or end-to-end
latency guarantee. The regression test fails if either protocol's actual base
array crosses 32 KiB; rerun it when a base schema changes.

Acceptance covers:

- Available base Tools work without search. App and Media Tools require discovery.
- Unrelated document schemas are absent initially, but discoverable by
  English capability queries and exact names. Non-English queries are not
  rejected by a character-set validator.
- Search returns its own result, the next request gains complete schemas,
  and real calls then execute on both supported APIs.
- Invalid/no-match/budget-limited searches, undisclosed calls, same-response
  speculative calls, cancellation, revocation and separate runs fail safely.
- Skill readiness remains based on full scoped availability.
- Optional Skill scope uses the shared relationship resolver, filters before
  Top-K, never widens silently, and rechecks edits/revocation before publication.
- Search results omit descriptions duplicated in next-request schemas.
- Skill directories include only related, available, undisclosed Tools;
  base-only Skills have no appendix. Excerpts respect the 100-code-point cap,
  complete definitions remain unchanged, and bounded pages reject stale cursors.
- Payload-size regression checks protect the base budget; end-to-end
  task latency/selection quality still need real deployment/device evaluation.

Small schemas reduce transfer overhead; they do not fix TCP/TLS delays or
guarantee every model request finishes before the foreground deadline.
