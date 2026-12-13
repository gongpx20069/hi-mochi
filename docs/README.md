# Documentation

The default English [`README.md`](../README.md) and localized
[`README.zh-CN.md`](../README.zh-CN.md) are for Mochi users. This directory
contains the product and engineering source of truth.

## Product

| Document | Purpose |
| --- | --- |
| [`PRD.md`](PRD.md) | Product scope, principles, and acceptance criteria |
| [`INTERACTION_DESIGN.md`](INTERACTION_DESIGN.md) | Screens, gestures, voice navigation, and accessibility |
| [`BRAINSTORM.md`](BRAINSTORM.md) | Deferred product ideas; not shipped behavior or delivery commitments |

The [Channels contract](architecture/CHANNELS.md) covers user-named
Feishu/DingTalk/WeChat connections, shared Main Agent history, source-tagged Chat,
local-first cooperative scheduling and explicit Android availability limits.

## Architecture

| Document | Purpose |
| --- | --- |
| [`architecture/TECHNICAL.md`](architecture/TECHNICAL.md) | Runtime, providers, Skills, and platform design |
| [`architecture/PROMPT_ARCHITECTURE.md`](architecture/PROMPT_ARCHITECTURE.md) | Prompt source links, packaging, request assembly and mode-specific response policy |
| [`architecture/CHANNELS.md`](architecture/CHANNELS.md) | Messaging connections, shared queue/history, owner binding and reply delivery |
| [`architecture/AGENT_CONTEXT_MANAGEMENT.md`](architecture/AGENT_CONTEXT_MANAGEMENT.md) | Automatic capacity discovery, token estimation, trajectory compaction and bounded overflow recovery |
| [`architecture/APP_ARCHITECTURE.md`](architecture/APP_ARCHITECTURE.md) | Modules, state ownership, persistence, and dependencies |
| [`architecture/TOOL_DESIGN.md`](architecture/TOOL_DESIGN.md) | Base Tools, progressive disclosure, local tool search, and API workflow |
| [`architecture/AGENT_TOOLS.md`](architecture/AGENT_TOOLS.md) | Individual Tool execution contracts, MCP allowlists, safety, and UI directives |
| [`architecture/EXTENSIONS.md`](architecture/EXTENSIONS.md) | Signed optional APK extensions, Binder contracts, and attachment safety |
| [`architecture/AGENT_BROWSER.md`](architecture/AGENT_BROWSER.md) | Visible per-turn browser Tools, lifecycle, and safety |
| [`architecture/CARD_PRESENTATION.md`](architecture/CARD_PRESENTATION.md) | Trusted Agent card evidence and rendering |
| [`architecture/VOICE_RUNTIME.md`](architecture/VOICE_RUNTIME.md) | Wake word, recognition, audio focus, and speech runtime |
| [`architecture/MEMORY_DESIGN.md`](architecture/MEMORY_DESIGN.md) | Current conversation context, independent journals, explicit recall, permissions, storage and diagnostics |

## Delivery

| Document | Purpose |
| --- | --- |
| [`IMPLEMENTATION_STATUS.md`](IMPLEMENTATION_STATUS.md) | Current implementation map and validation boundaries |
| [`DEVELOPMENT.md`](DEVELOPMENT.md) | Repository layout, local build, tests, and device installation |
| [`../CONTRIBUTING.md`](../CONTRIBUTING.md) | Issue, Provider request, and pull-request guidance |

## Authority

Product requirements override interaction details. Product documents override
architecture documents, and architecture documents override implementation-status summaries.
Code and generated schemas must implement the contracts; they do not silently
redefine them.

User-facing capability and third-party API setup links are maintained in the
root [`README.md`](../README.md), including complete built-in Skills coverage
across the core and optional-extension tables. Keep both README languages
aligned: installation and essential configuration first, core features next,
and optional Mi Home, AgentLink, Termux, and WebDAV integrations in a later section.
READMEs are concise end-user introductions to current capabilities, not
changelogs or detailed operating manuals. Group related Skills by user goal;
keep paragraphs short and leave release history in GitHub Releases.
The Chinese quick start recommends ModelScope and the English quick start
recommends Groq for their free API allowances, without promising unlimited usage.
Separate LLM and speech setup in quick start and provider tables; recommend
iFlytek for speech while retaining the built-in Android option. Put Tool
connection links directly in the relevant capability rows.

Extension setup flows live in `INTERACTION_DESIGN.md`.
[`android/extensions/README.md`](../android/extensions/README.md) contains their
shared visual tokens and measurable UI acceptance targets, including AgentLink
handoffs. External companion pages and real-device acceptance are separate
from the implemented Mochi-owned UI.

When two documents conflict, fix the lower-authority document instead of
adding an exception.

## Maintenance rules

- Keep one authoritative definition and link to it elsewhere.
- Keep prompt wording in its source resources. Prompt architecture documents
  describe ownership and assembly and link to those files, without copying prompt bodies.
- Describe only the current implementation in implementation documents; keep
  proposals in the designated planning documents.
- Delete superseded designs and historical implementation narratives. Do not
  append changelogs or before/after comparisons.
- Retain upgrade compatibility requirements that the current implementation
  still enforces.
- Update the relevant contract in the same change as behavior.
- Keep general setup and verification commands in `DEVELOPMENT.md`, linking
  to domain-owned diagnostic details instead of copying them.
- Delete obsolete documents and code; do not retain in-tree archives.
- Every path, command, and status claim must be verifiable from the repository.
