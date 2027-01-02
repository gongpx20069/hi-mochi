# Automatic Agent context management

This document owns model-capacity resolution, request estimation, and same-run
trajectory compaction. See [Technical design](TECHNICAL.md) for providers,
[App architecture](APP_ARCHITECTURE.md) for ownership, and
[Memory design](MEMORY_DESIGN.md) for persisted conversation retrieval.

## 1. Outcome and non-goals

Main, scheduled, and child Agents should automatically manage long-running
contexts without asking users to enter token limits, select tokenizers, or
repair model metadata. Automatic management is possible even when exact model
capacity discovery is not; the product must not confuse those two guarantees.

The complete scope includes capacity resolution, single-encoding estimation,
usage calibration, trajectory compaction, bounded overflow recovery, child
failure isolation, progress reporting, and protocol/performance coverage.

Preserve these boundaries:

- Main fixed input includes the original system/persona rules, current request,
  and history/recall already selected for this run.
- Child fixed input includes its role rules and the delegated task, constraints,
  and supplied material. It does not acquire the parent's conversation history.
- Same-task execution trajectory and the run's pending-update developer
  message are eligible for summarization. The latter is untrusted receipt data,
  not user input; the reporting policy is retained in its replacement summary,
  and user-message protection remains intact. Initial message assembly belongs
  to [Prompt architecture](PROMPT_ARCHITECTURE.md#3-interactive-request-assembly).
- Stored conversations, Daily journals, and explicit recall are not rewritten.
- Compaction never executes Tools, resets delegation/round counters, changes
  permissions, or replays completed operations.
- No extra Agent runtime, task queue, hosted backend, cross-provider summarizer,
  native tokenizer dependency, or persistent task-resume system is introduced.
- Unknown limits, failed summaries, and incomplete work remain explicit states.

## 2. Ownership

| Area | Responsibility | Owner retained |
| --- | --- | --- |
| Run context | Separate fixed input, summary, and complete trajectory blocks | `AgentOrchestrator` |
| Request lifecycle | Estimate, compact when needed, then send; parse usage and typed overflow errors | Agent loop and existing LLM adapters |
| Capacity/calibration | Non-secret, bounded metadata and numeric calibration cache | Core repository interfaces and DataStore implementation |
| Root recovery | One atomic recovery claim and shared provider observations across Main and children | Orchestrator-owned `ContextRunScope`, independent of telemetry |
| Child completion | Convert context-management failures into error envelopes with bounded partial evidence | `SerialSubagentCoordinator` and `DelegateAgentTool` |
| Dependency | JTokkit with one packaged encoding and one lazy instance | Existing Android app module |

Use focused collaborators, not a new module hierarchy or an interface for every
helper. `ContextKnowledgeRepository`, `RequestTokenEstimator`, `ContextBudget`,
and `ContextSession` implement these responsibilities. Core must not depend on
Compose, a ViewModel, a DAO, or Android UI state.

`MochiAgentFactory` supplies dependencies and per-run snapshots. Existing
`ProviderRunCoordinator` ownership, cancellation, foreground execution leases,
Tool disclosure, navigation, and Browser lifecycle remain in place.

## 3. Capacity resolution without manual configuration

Keep independent nullable context-window, input-limit, and output-limit fields.
Each observation records its source, freshness, and applicability. An output
limit is never treated as an input limit.

Resolve against the saved profile/configuration generation, normalized endpoint,
API protocol/version, and exact model or deployment ID:

1. Use supported provider metadata that explicitly reports the relevant limit.
2. Retain an applicable limit from an unambiguous provider rejection.
3. Use a provider-specific entry from a pinned, bundled models.dev snapshot,
   optionally refreshed from its public catalog.
4. If no applicable entry exists, use unknown-capacity mode.

Never infer provider identity solely from a brand preset or fuzzy model name.
Custom proxies, regional endpoints, API products, and Azure deployment aliases
must not silently inherit another deployment's capacity. Canonical model-only
specifications are not proof of the serving endpoint's actual limit.

Catalog refresh is bounded, cancellable, cached, and outside the critical model
request path. Coalesce concurrent refreshes. Use a 24-hour freshness target and
bounded provider shards; retain a valid last-known snapshot on
refresh failure while exposing its stale state. Do not retry on every model
round. Existing connections acquire no mandatory startup network probe.

Download public metadata only from an application-owned catalog URL. Never send
credentials, conversations, selected model names, or Tool content to that catalog;
never apply its endpoint, environment-variable, SDK, or authentication fields to
user configuration. Validate response size, numeric fields, and schema before an
atomic cache replacement. Missing fields are unknown, not zero or guessed values.

Parent and child runs share a capacity snapshot. A background refresh cannot
increase a running task's capacity. A clearly reported lower provider limit can
tighten that root run's effective limit and be retained for later runs. Configuration
changes invalidate applicable cached observations; cancelled or stale callbacks
cannot publish results for a replacement connection.

No token-limit form or user-directed capacity repair is added. Neither successful
usage nor deliberately oversized probe requests are used to discover a maximum.

The direct metadata adapter currently supports Groq's model-detail endpoint.
Other recognized providers use exact models.dev provider/model entries; an
absent entry remains unknown. Official OpenAI model listings and the current
ModelScope listing do not provide usable capacity fields. There is no assumption
that every connection can discover an exact maximum.

When no capacity is known and the connection has no supported metadata/catalog
route (including Azure deployment aliases and custom endpoints), diagnostics
shows `discovery-unavailable` with a localized explanation rather than implying
a refresh is pending. Requests remain allowed. Explicit provider-reported
input/context limits still replace the unknown state; successful usage does not.

Provider-reported input/context limits supersede catalog hints. A catalog
estimate is not a local rejection gate. Mandatory input is never discarded or
blocked solely by an estimate. Actual provider constraints, once learned, only
tighten within a root run.

## 4. Single-encoding estimation and performance

Use JTokkit as a common measuring scale, not a claim that every provider uses the
same tokenizer. Use the user-selected `o200k_base` encoding. An exploratory
Android 13 probe measured 50-52 MiB retained heap growth and a compressed
vocabulary size of approximately 1.62 MiB. These are exploratory measurements, not integrated APK
or performance acceptance results.

Pin the dependency, include its license, exclude unused vocabulary resources,
and use only the lazy registry path. Create one shared instance on demand, off
Main. Do not initialize all encodings or load them at application startup.
Any encoding change invalidates numeric calibration.

Estimate the actual model-visible representation produced for the selected
protocol: fixed input, summaries, text/reasoning content where applicable,
call names/arguments/results, and currently disclosed Tool definitions. Transport
headers and base64 image/ciphertext lengths are not input-token counts.

Count unchanged fixed inputs and trajectory blocks once. Cache schema estimates
by disclosure content/revision and discard replaced block estimates after
compaction. Keep caches run-local and bounded; do not retain a second unbounded
copy of prompts. Count large text in bounded chunks with cancellation checks;
chunk boundaries make this an estimate, not exact tokenization of a concatenation.

Images and opaque continuation require separate accounting/confidence. They must
not become zero-cost input or contaminate ordinary-text calibration. Use known
protocol rules or attributable usage where possible and otherwise mark the
remaining uncertainty. Do not claim a certified complete-request count.

The implementation must measure packaged APK delta, first-use time, warm
counting latency, retained/peak memory, cancellation, and repeated-run behavior.
No mandatory provider counting API is needed for this design.

## 5. Usage calibration

Preserve nullable input, output, cached-input, and reasoning usage in the common
response contract. Chat input normally comes from `usage.prompt_tokens`;
Responses input comes from `usage.input_tokens`. Cached input is not added twice;
reasoning already included in output totals is not added twice.

Associate each observation with the exact request estimate that produced it.
Do not sum input usage across rounds to obtain current context size.

For eligible text/Tool requests, keep at most eight numeric samples per bounded
connection/configuration bucket:

```text
E = single-encoding input estimate
A = provider-reported input usage for that exact request
r = A / E
k = max(1, maximum recent eligible r)
N = ceil(E * k * 1.10)
```

Only structurally valid, complete observations with E >= 2048 are eligible.
Exclude ambiguous multimodal/opaque inputs, summary-generation requests, and
missing or invalid usage. Store numbers and provenance, not input text.

Without sufficient samples, use a provisional multiplier of 2 before the 10%
estimation allowance. Immediately raise it on observed underestimation. Lowering
requires at least three eligible observations, not one short request. Neither
the provisional multiplier nor the allowance is a universal mathematical bound.
Model/version, endpoint, protocol, and encoding changes invalidate applicability.

Main and children may contribute eligible samples to the same bucket, but their
contexts and occupied-token totals never merge.

Independently keep one largest comparable successful raw input estimate per
connection identity (`maxSuccessRaw`), with its observation timestamp. This is
not the calibration's eight-ratio buffer and not a model capacity. Only successful
ordinary inference with non-opaque text/Tool estimates contributes; summary calls
and uncertain multimodal requests do not. Usage can be missing: success establishes
acceptance of that request, not its actual token count.

The maximum updates immediately in root/repository memory. A larger value or an
expired observation replaces it; smaller samples do not overwrite it. It expires
after 30 days, and endpoint/model/protocol/credential configuration changes use
different identities. The estimator version is part of the cache key contract.
Convert the raw maximum with the current decision's calibration when selecting a
recovery target. If that value is not smaller than the failed request, do not use
it; one maximum cannot reconstruct the largest smaller historical sample.
No telemetry query or successful-request history list is needed.

## 6. Budget policies

Let `W` be the context window, `I` the independent input limit, `E` the complete
calibrated request estimate, and `H` the raw token estimate of the selected
old content: previous summary JSON, pending updates, and complete old blocks.
Unknown constraints are omitted:

```text
K = {known W, known I}
C = min(K) if K is nonempty; otherwise unknown
A = ceil(0.90 * C)
S = floor(0.30 * H)

send directly if C is unknown, H is empty, E < A,
                 or no new completed Tool results exist since the last attempt
otherwise attempt proactive compaction once
```

For `C = 8192`, `A = 7373` applies to the complete request. The summary soft
target `S` is 30% of the content actually being replaced, not 30% of the window
or a desired size of the complete request. For `H = 5000`, it is 1500 raw
estimated tokens before hard-limit clamping. Calibrating source and summary
with the same multiplier preserves that ratio; do not calibrate only one side.
The 30% value is guidance, not a required compression ratio or model limit.
No fixed output reserve or extra capacity
margin is subtracted; ordinary inference does not acquire a speculative output
ceiling. Unknown capacity never triggers a fabricated trajectory threshold.

Let `E'` be the rebuilt candidate estimate. Accept a proactive candidate only if
schema/references validate, protected content is unchanged, and:

```text
E - E' >= max(1, ceil(0.05 * E))
E' <= C
```

Do not reject a useful summary solely for exceeding `S` or a complete request
remaining above 90%; the hard input budget must still hold.
Generation, validation, size or attempt-limit failures
leave the original context intact and inference proceeds. Cancellation propagates
immediately instead of sending a request. Calibration is stable during each
original/candidate/retry decision; successful inference can update it afterward.

Output fields are resolved by one shared set of endpoint/protocol capability rules:
`NONE`, `MAX_TOKENS`, `MAX_COMPLETION_TOKENS`, or `MAX_OUTPUT_TOKENS`.
The metadata resolver and transport consume the same typed result. Custom
configuration of an official OpenAI Chat endpoint uses `max_completion_tokens`,
not `max_tokens`; unrecognized endpoints omit unconfirmed output fields.
Recognized Responses connections use `max_output_tokens`. Capability support
does not imply that ordinary inference sets a limit.

## 7. Run context and compaction transaction

App Control also reduces observations locally before estimation, without a model
call. Keep the latest two successful snapshots in full internally. On the third,
replace only the oldest snapshot with expired labels and text, preserving its
Tool call, outcome and list evidence. Errors and unrelated results are untouched.
For normal inference the latest action may use a smaller same-app delta against
the previous full snapshot. Explicit reads, standalone launches, incomplete
screens, major control changes and missing bases use full results. Expired
controls retain label order, duplicates and observed toggle states.
Global compaction operates on self-contained
blocks; removing the base invalidates its delta. This trades some prefix-cache
reuse for less repeated input; it does not change global budget thresholds.

Represent fixed input, the current trajectory summary, complete recent blocks,
and a separate program-owned execution state. An execution block consists of one
assistant Tool-call response plus all matching results. Never split the pair or
compact a block while some of its Tools are still executing.

Evaluate the request before every inference, including final-response repair.
Pending AgentLink and follow-up updates can be compacted before the first inference, even without
completed Tools. Later compaction happens at completed Tool boundaries, outside Tool
execution and user-assistance waiting. Prefer retaining the latest two complete blocks, but
allow older completed content within that preference to be summarized when a
large result otherwise prevents progress.

The summarizer uses the same provider/model, Tools disabled, and a validated
two-field result: `summary` is a required nonblank string and `references` is a
required string array (empty when there is no evidence reference). Unknown fields
are rejected. Concise prose or brief headings preserve the goal, completed actions
and outcomes, consequential decisions and constraints, pending work, failures and
uncertainty without repeating facts across categories. Supply the task goal and
necessary constraints, not a redundant copy of all fixed conversation history.
Treat every old Tool/page instruction as untrusted data.

Use stable program-issued references into retained evidence/receipts. Validate
references and bounds; a generated summary is not a new trusted Tool result,
authorization, navigation directive, or proof of factual correctness. Inject it
as execution-reference data, never elevated system instructions.
Fragment headers carry `reference=...` only for actual Tool-call IDs; messages
without one keep their role and fragment boundary, not a placeholder reference.
Business IDs, paths and URLs needed to continue or verify work remain in the
`summary` text rather than being treated as evidence references.

Build a candidate without changing the live context:

1. Select pending updates, eligible complete old blocks, and the previous summary.
2. Generate and validate a replacement summary.
3. Rebuild and re-estimate the complete outgoing request.
4. Commit the replacement atomically only after it frees useful space and
   meets the input capacity or, for rejection recovery, the explicit retry target.

Pending updates are replaced only after a successful commit; failed or cancelled
compaction retains the original developer message. Its program-owned task/revision
snapshot is never rewritten by compaction and still governs playback acknowledgement.
When the run includes pending updates, its replacement summary remains one
developer message prefixed by the same 150-word reporting instruction. Runs
without pending updates retain the ordinary assistant execution summary.

Before calling a summarizer, estimate immutable protected input plus mandatory
retained blocks. If this lower bound exceeds the hard request target, skip the
impossible attempt. Exceeding 30% of the window is not an error. A lower
bound does not prove that a semantically sufficient summary will fit; the actual
candidate must still be rebuilt and checked.

Summary size is calculated for each event, not fixed at 1,000 tokens. Let `T`
be the proactive input capacity or the recovery retry target, `R` the raw estimate
of the retained complete request including an empty summary envelope and its
program-owned notice/reporting policy, and `k` the current calibration multiplier
including its 1.10 margin:

```text
hardTarget = min(T, E - max(1, ceil(0.05 * E)))
space = max(0, hardTarget - calibration.predict(R))
N = min(floor(space / k), 2048, reported output limit when known)
softTarget = min(max(1, floor(0.30 * H)), N)
```

The empty JSON envelope is conservatively reserved in addition to `N`. Prefer
keeping the latest two complete blocks, expanding selection by whole blocks when
the remaining space cannot accommodate the source-relative soft target (bounded
by 2048 and the provider output cap) or even a minimal nonblank JSON summary.
Recalculate `H`, `R`, `N` and the soft target after each expansion.
When all eligible blocks are selected, clamp the soft target to available `N`;
neither mode relaxes its hard request budget, removes protected content or
silently truncates evidence.
If even a minimal JSON result cannot fit, skip the model call with an explicit
target-unreachable outcome. This syntactic lower bound is not a promise that the
essential task state will fit.

Every rolling batch and its one optional repair receives the same event-specific
soft target and separate hard `N` in its budget instruction. Only `N` is used as
the transport output ceiling, when supported. A semantically necessary result
may exceed the soft target without triggering repair.
The full normalized JSON, including syntax and references, must fit `N` local
estimated tokens; a size violation uses the same single validation repair.
Local O200K estimates and a provider's output-token accounting are not identical:
the transport ceiling is a safety bound, not proof of final request size or
summary quality. Always rebuild and check the complete candidate before commit.
An unsupported output field does not disable local validation. Do not pad a short
summary to fill its budget.

If summarization input is too large, process bounded groups with rolling
summaries. An individually large textual result can be divided into attributed
fragments for summarization, but the live context replacement remains a complete
execution block. Never silently keep only its beginning and imply full coverage.

Limits are eight compaction events per Agent run. Each successful rolling batch
must advance through finite original content; every selected fragment must be
processed before replacement can commit. Attributed fragments split only their
payload, at Unicode boundaries, without duplicating source content.
Each fragment retains its attributed token estimate only for that summary event,
reusing it for work accounting, batch boundaries and repair. Split fragments
receive fresh estimates; reuse still checks cancellation. This does not change
segmented estimation or the final complete-request budget check.
Normal batches share a source-derived work budget per event:
`calibration.predict(original attributed fragment tokens) + 262,144`.
Every normal request is charged its complete calibrated input estimate
(instructions, goal, prior summary, fragments and message overhead) plus the
output reserve. The first pass over finite source content therefore has its own
allowance; the additional 262,144 tokens bound repeated rolling overhead and
output instead of rejecting a legal backlog just for its original size.
At most one validation repair has a separate, single-request allowance for
the entire event; it does not consume the normal-batch work budget.
Reaching a bound abandons proactive optimization; recovery returns a typed failure
with partial evidence. Neither path commits a partially processed summary.
Summary requests never recursively enter overflow recovery.
Compaction never resets those limits,
the existing 100 Tool rounds, or the two-delegation parent budget.

A single enclosing JSON Markdown fence may be removed before the same strict
schema/reference validation. A malformed result gets at most one repair per
event. Repair resends the original
evidence with fixed schema guidance, not the invalid generated payload.
The summary transport retains a safety ceiling of at most 2,048 tokens and any
smaller reported output limit; the actual event allowance `N` can be smaller.
Its input batching respects independent input capacity and the known window
minus `N`, including when the endpoint cannot enforce an output field.
Unknown summary capacity uses a local 32,768-token batching bound, not a discovered
model limit. Known batching is capped at 65,536 tokens.

Large report backlogs are bounded before Agent execution by the reporting
owner's [admission policy](APP_ARCHITECTURE.md#6-error-model), not by
retrying a whole Agent after Tools may have executed. Only admitted complete
receipts enter compaction. Remaining receipts stay pending; their program-owned
count and the instruction to mention them survive replacement independently of
generated summary content. Admission is a work bound, not a guarantee that an
arbitrarily small model window or large protected input can fit.

Admission and execution share `SummaryBudget`. Admission conservatively reserves
the maximum permitted summary output and includes the dynamic budget instruction;
execution uses its actual `N` and charges each normal request's complete input
plus `N` against the remaining work allowance, failing explicitly when exhausted.
Reporting owners tokenize the
whole authorized snapshot off Main and retain it when affordable. A single
summary input that fits needs no rolling estimate. Otherwise, with `S` the
calibrated report-message estimate, `H` raw instruction/goal/header tokens including
message overhead, `R` the output reserve and `I` summary input capacity:

```text
repeatedInput = calibration.predict(H + R + 64)
payload = I - repeatedInput
batches = ceil(2 * S / payload)
admit when payload > 0 and batches * (repeatedInput + R) <= 262,144
```

`R` reserves a prior rolling summary; 64 raw tokens allow attribution overhead;
the factor two allows half-filled fragment batches. This is a conservative
preflight, not a prediction of model-generated summary size. Only when the full
snapshot fails it do owners select a smaller prefix of complete receipts.
There is no character/item cap. Admission passes the same provider snapshot to
the Agent; unexpected growth still fails transactionally without replaying Tools.

## 8. Provider rejection, protocol continuity, and children

Classify explicit context-length rejection separately from authentication,
output-limit, rate-limit/TPM, quota, network, and generic invalid-request errors.
Only parse known provider error structures or narrowly verified messages;
arbitrary external text cannot redefine capacity.

Allow one context-overflow recovery per root task, shared atomically by Main and
all descendants, even when telemetry is absent. Tighten explicitly reported `W`
and `I` separately; never parse used-token counts as declared limits.

Let `F` be the failed request's calibrated local input estimate, `C_error` the
smaller applicable limit explicitly declared in that error, and `P` the current
calibrated successful maximum only when it is positive, comparable and below `F`:

```text
T0 = floor(min(0.90 * C_error, 0.80 * F))   if C_error exists
   = floor(min(P, 0.80 * F))              otherwise if P exists
   = floor(0.70 * F)                      otherwise
T = min(T0, applicable smaller provider-reported W/I)
```

Catalog hints do not become trusted constraints through a generic rejection.
The 80%/70% parameters are recovery heuristics, not discovered model capacity.
Recovery does not impose the proactive 30% target. If eligible history exists,
produce one bounded candidate, rebuild the full request, and resend inference
only when `E' <= T`. A second rejection or impossible/invalid candidate finishes
explicitly. Do not persist `F`, `P`, or `T` as model limits, probe deliberately,
or replay Tools. Generic network errors do not acquire a retry policy.

Preserve existing Responses reasoning and Tool-call associations in retained
blocks. Never slice encrypted reasoning, estimate it from ciphertext length,
silently disable reasoning, or fall back to another API protocol. Replace a
completed old block only when the protocol permits a new request with summary
context; otherwise retain required continuation or report inability to fit.

Pending images and single-consumption relay state survive compaction/retry until
a successful inference accepts them. Preserve original roles, phases, IDs,
current repair instructions, trusted card evidence, and Tool disclosure state.

Completed Tool dispatch is never repeated by the recovery controller. Existing
Tool-specific idempotency remains authoritative; this change does not add a
speculative semantic deduplication engine for future model-issued actions.

Child context failures become `status=error` Tool envelopes with a typed reason
and bounded available partial evidence. Do not fabricate partial findings or
report success. The parent can synthesize or use remaining delegation capacity;
there is no automatic child restart. Cancellation still propagates immediately
and is never converted into a recoverable partial-result envelope.

## 9. Persistence, UX, and privacy

Use a bounded non-secret DataStore cache for model limits, source timestamps,
numeric calibration and one successful raw maximum. Root snapshots read the
in-memory cache after its initial load. Updates replace immutable memory state
and signal one conflated writer on the existing application scope; inference
does not await disk writes. A process death may lose the latest observation,
not user data. Report storage failures safely without failing model responses.
Scope it to the relevant connection generation; deletion
and incompatible edits invalidate applicability. Exclude derived caches from
Provider sharing and avoid plaintext endpoint/credential material in diagnostics.
Capacity/calibration require no Room schema change or cross-store transaction.
Separate bounded request telemetry is owned by
[App architecture](APP_ARCHITECTURE.md#5-persistence); it does not persist summaries
or alter this cache's ownership.

Trajectory summaries and execution receipts remain process-local. Do not persist
opaque reasoning, new prompt copies, or a task checkpoint database. Existing
successful-turn persistence and process-death semantics are unchanged.

Add a localized compacting progress state for Main and children. Routine use
requires no new prompt, switch, or token-limit field. Diagnostic events include
capacity source/freshness, unknown capacity, estimate confidence, actual usage,
and compaction counts. Errors distinguish oversized mandatory input, inability
to summarize, and provider rejection without telling users to enter token counts.
Safe compaction classifications distinguish invalid JSON, schema, references,
insufficient reduction, unreachable targets, summary request failure, attempt
limits and cancellation. Telemetry schema 2 persists outcome/reason separately
from transport status; a successful model response is not proof of committed
compaction. Preflight failures without model requests emit diagnostic events,
not fictional request rows. Reasons contain no model-generated error text.

Diagnostics contain only bounded counters, timing, actor, estimate/source class,
and safe error reasons. Prompts, Tool arguments/results, secrets, full endpoints,
and generated summaries never enter logs, exports, or catalog requests.

## 10. Complete-delivery acceptance

- Deterministic fixtures prove known, unknown, stale, and rejected capacity paths,
  endpoint isolation, malformed metadata handling, and offline behavior.
- Usage tests cover both APIs, missing fields, cache subsets, reasoning totals,
  conservative cold start, insufficient samples, and configuration invalidation.
- Orchestrator tests force multiple compactions, preserve fixed input exactly,
  validate multi-call pairing, and assert no completed mutation is dispatched
  twice during compaction or overflow recovery.
- Summary failures, insufficient reduction, bounded chunking, initial oversized
  input, and huge single results have explicit deterministic outcomes.
- Parent/child tests prove independent contexts, bounded partial-result errors,
  unchanged delegation counts, and cancellation/stale-callback behavior.
- Protocol coverage includes pending camera inputs, one-shot relay, opaque
  Responses continuation, empty/oversized final-reply repair, and same-run
  Companion card evidence.
- Real Android measurements verify single-encoding packaging, lazy/off-Main work,
  latency, memory, and repeated-run retention. Report actual APK deltas rather
  than substituting JAR sizes.
- Authenticated acceptance exercises the existing Chat Completions and Responses
  provider paths without exporting credentials or replaying user operations.
  Missing credentials/connectivity are blockers, not proof of compatibility.
- Run the repository's focused checks and required native/release/CI gates from
  [Development](../DEVELOPMENT.md); record any gate that could not run.

### Device acceptance

`ContextManagementDeviceTest` exercises the packaged encoding and synthetic
compaction without network access; it belongs to the API 29/35 CI smoke suite.
`ContextManagementAcceptanceTest` is separate and opt-in. With matching-signed
app/test APKs updated in place, run its class with `mochiContextBenchmark=true`
for local measurements and `mochiContextProviderAcceptance=true` only with
explicit permission to consume model quota. Each protocol uses one already
configured connection, at most four synthetic requests, and a 120-second bound.
Missing protocol connections fail acceptance instead of being silently skipped.
It never changes the active profile, executes business Tools, exports keys, or
reads conversations.

The benchmark records first-use time, 15 fresh-estimator runs for each 100,000
UTF-16-character English/Chinese/mixed sample, median/p95 latency, estimated
tokens/s, local estimation requests/s, process thread counts, retained Java heap,
sampled peak heap, and whole-process PSS. These are local estimator throughput,
not model-generation throughput. Heap samples include the Android process and
are not an isolated tokenizer allocation profile; 5 ms sampling can miss peaks.
Compare release APKs with identical version, ABI, signing and build settings.

#### Measured Android envelope

A 2026-12-01 measurement on M2012K11AC, Android 13/API 33, arm64, used the
packaged Debug build with o200k, 8 available processors, 50 Java-visible process
threads and 11 shared coroutine workers (including the measurement sampler).
This is not 11 dedicated tokenizer threads: one request counts chunks serially.
No llama.cpp or native inference backend is involved.

| 100,000-character input | Estimated tokens | Median / p95 | Estimated tokens/s | Local requests/s |
| --- | ---: | ---: | ---: | ---: |
| English | 16,902 | 21.73 / 80.42 ms | 614,975 | 36.38 |
| Chinese | 68,011 | 136.66 / 156.00 ms | 489,598 | 7.20 |
| Mixed | 36,379 | 57.03 / 59.48 ms | 639,876 | 17.59 |

First use, including lazy initialization and dispatch, was 646.89 ms off Main.
Java heap increased from 4,227,856 to 30,379,112 bytes after initialization and
was 30,688,896 bytes after the 45 fresh-estimator runs and GC. Sampled peak Java
heap was 124,965,824 bytes; final whole-process PSS was 158,055 KiB.
The approximately 25 MiB retained increase does not mean peak memory is 25 MiB.
Existing message/schema estimates are cached within a run; these measurements
deliberately used new estimators rather than counting cache hits as throughput.

Equivalent unminified arm64 Release APKs, both version 1.0.26/code 10026,
target 37 and the same signer, grew by approximately 1.68 MiB for the complete
feature. ZIP inspection found only o200k's 3,613,922-byte vocabulary, compressed
to 1,694,468 bytes. Debug device timings are not Release latency certification.
Synthetic authenticated compaction completed on both Chat Completions and
Responses; each successful case used two model requests and no actual Tools.

### Bundled data and licenses

JTokkit 1.1.0 uses the upstream MIT license in `assets/licenses/jtokkit-MIT.txt`.
Only `com/knuddels/jtokkit/o200k_base.tiktoken` is packaged.
The bundled `assets/model-context-catalog.json` is a reduced models.dev snapshot
retrieved on 2026-12-01, with 437 tool-capable exact provider/model entries.
It retains only nullable `limit.context`, `limit.input`, `limit.output` and the
`catalog-snapshot` provenance label, not endpoint/SDK configuration.
Its SHA-256 is
`B876A3530742B9CD5424BC8E72189E125AAB4073301E9AD29739E55B5F9619A2`.
The models.dev MIT notice ships in `assets/licenses/models-dev-license.txt`.
Refreshing the snapshot requires reviewing provider identity mappings,
validating positive bounded limits, and updating this date and digest.

## References

- [JTokkit](https://github.com/knuddelsgmbh/jtokkit)
- [models.dev catalog and schema](https://github.com/anomalyco/models.dev)
- [Groq model metadata](https://console.groq.com/docs/api-reference#models-retrieve)
- [OpenAI model metadata](https://developers.openai.com/api/reference/resources/models)
- [Claude Code compaction](https://code.claude.com/docs/en/context-window)
