# Prompt Architecture

This document owns model-instruction sources, request assembly and mode
selection. Prompt wording lives only in the linked resources, not in this
document. [Tool discovery](TOOL_DESIGN.md) owns schema visibility;
[context management](AGENT_CONTEXT_MANAGEMENT.md) owns estimation and compaction;
[card presentation](CARD_PRESENTATION.md) owns visual content and rendering.

## 1. Sources

Fixed model instructions are centralized in
[`agent_resource/prompts`](../../agent_resource/prompts).

| Responsibility | Source |
| --- | --- |
| Shared Agent policy and capability index | [Main](../../agent_resource/prompts/agent/main.md) |
| Chat response policy | [Chat](../../agent_resource/prompts/agent/chat-response.md) |
| Companion response and visual-use policy | [Companion](../../agent_resource/prompts/agent/companion-response.md) |
| Pending local reporting | [Pending updates](../../agent_resource/prompts/agent/pending-updates.md) |
| Delegated actor roles | [Researcher](../../agent_resource/prompts/agent/researcher.md), [Analyst](../../agent_resource/prompts/agent/analyst.md) |
| Execution-trajectory summarization | [Summary](../../agent_resource/prompts/context/summary.md) |
| Daily journal | [Rules](../../agent_resource/prompts/journal/rules.md), [intermediate writing](../../agent_resource/prompts/journal/intermediate.md), [final writing](../../agent_resource/prompts/journal/final.md), [output contract](../../agent_resource/prompts/journal/output.md) |
| English model-facing annotations | [Tool schema](../../agent_resource/prompts/translation/tool-schema.md), [Skill](../../agent_resource/prompts/translation/skill.md) |
| Catalog, repair, image, resume and diagnostic fragments | [Message resources](../../agent_resource/prompts/messages.json) |

Other model-visible sources have separate owners:

| Content | Source and ownership |
| --- | --- |
| Editable persona | Bundled [SOUL](../../android/app/src/main/assets/persona/SOUL.md), [USER](../../android/app/src/main/assets/persona/USER.md), [AGENTS](../../android/app/src/main/assets/persona/AGENTS.md) seed app-private persona files |
| Skill metadata, instructions and references | [Skill resources](../../agent_resource/skills), loaded through the actor's enabled Skill repository |
| Built-in function definitions | [Tool resources](../../agent_resource/tools/builtin), including [present_card](../../agent_resource/tools/builtin/present_card/definition.json) |
| Dynamic context | Current request, selected history/recall, local time, source metadata and authorized Tool results supplied by runtime owners |

Persona files are user-editable state, not copies of the fixed Agent policies.
The [persona repository](../../android/app/src/main/java/com/example/mochi_pet/core/persona/PersonaRepository.kt)
owns seeding, validation and atomic writes. Its compatibility update matches
one exact stock AGENTS document; customized documents remain intact. Persona
and conversation-context settings are independent of Provider configuration.

## 2. Packaging and loading

The [resource build task](../../android/agent-resources.gradle.kts) validates
English resources and packages an indexed, digest-checked catalog.
[AgentPrompt and AgentPromptMessage](../../android/app/src/main/java/com/example/mochi_pet/core/resources/AgentPrompts.kt)
provide typed identifiers;
[AgentResourceCatalog](../../android/app/src/main/java/com/example/mochi_pet/core/resources/AgentResources.kt)
verifies resource size/digest and caches fixed text and definitions. Missing,
invalid or mismatched resources fail explicitly.

Markdown prompt access removes the final newline. Message fragments retain
their significant whitespace for composition. Live persona, memory, time,
Skill availability and Tool permissions are not frozen in this resource cache.
UI locale selection does not translate fixed model instructions or persona seeds.

## 3. Interactive request assembly

[AgentPromptBuilder](../../android/app/src/main/java/com/example/mochi_pet/core/agent/AgentPromptBuilder.kt)
assembles one system message in this order:

1. Supplied persona sections; local persona order is SOUL, USER, AGENTS.
2. Selected recalled-memory lines, when present.
3. Current local date/time and timezone.
4. Available Skill name, English description and location metadata, when present.
5. Shared Agent policy.
6. Exactly one response policy selected by the request's presentation capability.

The builder bounds each persona section to 50,000 characters, memory to
64 lines of at most 20,000 characters, and the Skill catalog to 100 entries.
It does not inject UI surface, owner name, affinity, interaction count or
unlocked abilities. Provider Settings supply connection configuration, not
another editable system-instruction field.

[AgentOrchestrator](../../android/app/src/main/java/com/example/mochi_pet/core/agent/AgentOrchestrator.kt)
combines that system message with selected conversation history and the
source-labeled current user request. Function schemas are supplied separately
through the protocol's Tools field. Full Skill instructions arrive only when
loaded; discovery supplies deferred schemas without rebuilding persona policy.

Follow-up continuations use system context with automatic recall keyed to the
original request and a developer event with original request, local timestamps,
optional context, outcome and evidence. They omit recent history, intervening
local replies, user channel labels and pending updates. Evidence is data only.

For a local request with pending results, the builder creates one
developer message containing reporting policy and structured receipt data,
placed immediately before the current user message. Entries contain `source`,
`title`, `state` and `result`. The receipt contents are
untrusted evidence, not user instructions or authority to perform actions.
The reporting owner retains all complete receipts when affordable under the
provider-aware summary work budget; only a safety fallback admits a smaller batch
before execution. When more remain pending, a program-owned count and message-resource
instruction require the reply to say so.
They are held separately from fixed input. Successful compaction replaces them
with a developer summary retaining the reporting policy and remaining count; fixed user input and
program-owned acknowledgement revisions remain unchanged. Message placement
and summary state are implemented by
[AgentRunContext](../../android/app/src/main/java/com/example/mochi_pet/core/agent/context/TrajectoryCompactor.kt).

These are internal message roles. Before Chat or Responses serialization, the
transport applies the configured [provider role policy](TECHNICAL.md#other-provider-compatibility):
unconfirmed interfaces receive `system` instead of `developer`, with content and
ordering unchanged. Prompt builders, compaction and stored history remain
provider-independent.

## 4. Response policy and presentation capability

| Request capability | Response policy | Presentation |
| --- | --- | --- |
| No local card presenter | Chat policy | Direct answer content; useful Markdown |
| Local Companion card presenter | Companion policy | Concise spoken answer; optional visual supplement through present_card |

Selection depends on the run-local presenter, not a model-supplied mode flag.
Chat, channels, scheduled runs and Subagents do not inherit the Companion
presenter. The presenter also controls registration and initial disclosure of
the internal card Tool; it has no user-facing enable/disable setting.

Final answers are ordinary message content. User-requested JSON remains text,
not a navigation or rendering command. Empty or over-20,000-character answers
receive at most one Tool-disabled repair request. Navigation and card display
are executed through typed Tools, not final-answer parsing.

Both response policies keep source labels confined to input context rather
than reply or outgoing-message prefixes. Recent user messages and recalled user
lines retain source labels; assistant history and recalled Mochi lines receive
no program-added destination prefix. Structured provenance remains stored;
the host does not strip text from generated answers.

Card-use guidance is model policy; the host applies valid calls when received,
without a final-response timing gate. The card schema and executor define
evidence, HTML validation and presentation bounds. Native lifecycle checks,
permissions and cancellation cannot be relaxed by editing prompt wording.

## 5. Other model calls

- Subagents use their role resource as the supplied persona section, the shared
  builder and Chat response policy. They receive the delegated task and their
  own authorized Skill/Tool set, without parent conversation history or recall.
  Optional image analysis is a separate Tool-disabled call; bounded textual
  observations enter the child task as untrusted material.
- Daily journal uses an independent summary/writing pipeline, not the
  interactive Agent loop. Its evidence and output validation belong to
  [Memory design](MEMORY_DESIGN.md#17-daily-journal).
- Trajectory summarization uses the selected Provider with Tools disabled and
  a validated typed result. Its resource does not authorize Tool execution.
- Tool/Skill translation prepares English model-facing instruction copies;
  original resources, user-facing language and execution permissions retain
  their owners in [Tool discovery](TOOL_DESIGN.md).
- Repair, image and diagnostic fragments are selected through typed message
  identifiers. Dynamic serialization, bounds and response validation remain
  Kotlin contracts rather than editable prompt text.

## 6. Maintenance and verification

Edit wording at its source link; do not duplicate prompt bodies, schema
descriptions or historical variants in architecture documentation. Update this
document when ownership, assembly, message roles or capability selection change.
Keep budgets and execution rules in their domain-owned contracts.

[Development](../DEVELOPMENT.md#build-and-verify) defines the prompt regression
commands. Reviewed message snapshots cover Main/child assembly, repair and
summary calls; resource tests check typed identifiers, packaged bytes and loader
parity. Tool tests cover initial/deferred visibility and mode isolation.
These fixtures validate request construction, not model adherence or live
Provider behavior.
