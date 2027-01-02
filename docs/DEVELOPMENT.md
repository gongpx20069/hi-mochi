# Development

Mochi is a native Android project. Product behavior and architecture are
defined by the documents linked from [`docs/README.md`](README.md).

## Repository layout

```text
android/   Kotlin applications, shared extension API, and Gradle wrapper
agent_resource/  Reviewable prompts, Skill packages and Tool definition/translation resources
docs/      Product, architecture, delivery, and development documentation
AGENTS.md  Harness entry point and documentation routing
README.md  User-facing project introduction
```

Android modules:

```text
android/
├── app/                 Mochi base application and ABI APKs
├── extension-api/       AIDL and immutable extension contracts
├── extension-ui/        shared Mochi theme, cards, and setup shell
├── extensions/mijia/    optional universal Mi Home extension APK
├── extensions/termux/   optional universal Termux extension APK
├── extensions/webdav/   optional universal WebDAV Files extension APK
├── extensions/homeassistant/ optional universal Home Assistant MCP client APK
├── extensions/workbuddy/ optional universal WorkBuddy PC assistant APK
└── extensions/headset/   optional universal headset assistant APK
```

## Prerequisites

- JDK 21 or newer (required by Android 17 Robolectric tests)
- Android SDK with API 37
- An Android 8.0 or newer device or emulator

Use the checked-in Gradle wrapper. A global Gradle installation is not needed.
The wrapper pins Gradle 9.9.4 with its official distribution SHA-256.
The build uses AGP 9.1.1 with built-in Kotlin, Kotlin 2.4.10 compiler plugins,
and serialization 1.13.0 across the host and extensions. The root buildscript
pins KGP because AGP's default compiler is older; do not reapply
`org.jetbrains.kotlin.android` in modules. The serialization runtime requires
a compatible Kotlin compiler.
The host and all six extensions compile against and target Android 17 (API 37);
the shared libraries also compile against API 37. Android 8.0 (API 26) remains
the minimum supported version. Keep Lint warnings fatal, including target-SDK
checks; do not suppress `OldTargetApi` to pass CI.
CI and release builds use JDK 21; Kotlin and Java application bytecode still
target Java 17. The build rejects older Gradle JVMs before running tasks.
The app's unit-test JVM exports `java.base/jdk.internal.access` for Robolectric's
API 37 shared-memory emulation; this does not change the APK runtime.
The host test worker has a 2 GiB heap and restarts after 40 test classes so
multi-SDK Robolectric resources do not accumulate across the entire suite.
Host UI tests pin Espresso 3.8.0-alpha01 and Test Core 1.8.0-alpha01: Espresso
3.7.0 reflects on the removed `InputManager.getInstance()` API on Android 17.
These are test-only dependencies, not production application libraries.
Host and extension JVM tests use Robolectric 4.19; keep their pins aligned.
Keep machine-specific SDK paths in `android/local.properties`; do not commit
that file. The first build downloads the pinned sherpa-onnx Android AAR from
its upstream GitHub release and verifies its SHA-256 before use.

CI and the manual release workflow share `.github/actions/prepare-sherpa`.
It caches that exact AAR by its pinned SHA-256, uses the job token only in the
GitHub CLI download step to avoid anonymous API rate-limit failures, retries
download failures at most three times, and checks the digest on cache hits too.
A failed download or checksum fails the build; no alternate unpinned artifact
or skipped speech dependency is allowed.

CI Gradle builds retry dependency HTTP 429/500/502/503/504 downloads at most
twice, after 30 and 60 seconds, preserving successfully cached dependencies.
Do not refresh the whole dependency graph for a single failed download.
Compilation, lint and test failures are not retried. A persistent download
failure remains a failed gate; no dependency or verification task is skipped.
The standard-library fixtures in `.github/scripts/test_run_gradle.py` verify
these retry boundaries and exit-status propagation.

## Build and verify

The standby clock bundles the unmodified Fredoka variable font from
`google/fonts` revision `23e54b51ddffbc7713c583748e3bd86f62b1fa4a`
(`ofl/fredoka/Fredoka[wdth,wght].ttf`) as `app/src/main/res/font/fredoka.ttf`.
Its SIL Open Font License and copyright notice ship in
`app/src/main/assets/licenses/fredoka-OFL.txt`. Font rendering is offline;
unsupported glyphs (including Chinese) use Android's font fallback.

Date/weekday text separately uses the unmodified Aoyagi Reisho SIMO 2.01 font
from `https://opentype.jp/bin/aoyagireisyosimo_ttf_2_01.zip`,
bundled as `app/src/main/res/font/aoyagi_reisho.ttf`. Aoyagi Kouzan supplied
the calligraphy and SIMO created the font. Its included terms permit free
commercial use and free redistribution, but prohibit charging for the font
itself and require both the usage terms and font description to accompany it.
Both ship under `app/src/main/assets/licenses/aoyagi-reisho-*` (usage text
and original description PDF). The font covers all digits, Chinese date and
weekday characters, and English month/weekday names used by standby.

From PowerShell:

```powershell
Set-Location android
.\gradlew.bat verifyNative verifyRelease --no-daemon
```

`verifyNative` checks architecture rules, formatting, Android Lint, JVM tests,
the debug APK, and extension contract/provider tests. `verifyRelease` runs the
release checks and assembles the five base APKs plus the universal signed Mi
Home, Termux, WebDAV, WorkBuddy, Headset and Home Assistant extension APKs. `verifyNative` also runs `verifyTermuxRunner`
on Linux: Python standard-library acceptance tests exercise the exact bundled
Bash supervisor, deadlines, output caps, exit status and process-group stop.
That Linux-only task is skipped on Windows; CI must pass it before delivery.

CI also runs `:app:connectedDebugAndroidTest` on fresh x86_64 Google APIs
emulators for API 29 (Android 10) and API 35 (Android 15).
Root-screen smoke fixtures explicitly skip the optional permission guide before
navigating. Permission-guide JVM fixtures cover enabled-tool filtering, runtime
grant/denial, basic-only startup eligibility, old/new notification flows and special-access settings return.
For device acceptance, update with `adb install -r` without clearing data, open
the first-launch guide when basic grants are missing, and leave actual grants to
the user. Existing users with all basic grants should see no automatic guide;
do not revoke their grants or clear their setup state to force a preview.
The installer cannot host
Mochi's own permission guide.
AVDs use 2 GiB RAM and a 256 MiB application heap. RAM size and AVD
`vm.heapSize` alone do not override the system image's separate ART growth
limit. Before installing Mochi, `configure-smoke-heap.sh` verifies an emulator
and root access, sets both `dalvik.vm.heapsize` and `dalvik.vm.heapgrowthlimit`,
and restarts the Android framework so Zygote reads the new limits. Readiness
and property verification are bounded and fail explicitly. Shell fixtures
cover the real-device/root guards and failed or ineffective property writes.
The smoke suite also logs and verifies its actual maximum heap before loading
the packaged tokenizer. This changes only the disposable emulator, not the
application's heap policy; it prevents a 16 MiB image default from surfacing
as unrelated out-of-memory test failures.
The explicit
[`CiSmokeTestSuite`](../android/app/src/androidTest/java/com/example/mochi_pet/CiSmokeTestSuite.kt)
allowlist covers connection/settings screens, REST/MCP editors, task-center
navigation, local WebView semantic snapshots, and bundled synthetic wake-word
audio. App Control recovery smoke tests use synthetic page snapshots, bounded
read retries and the real handoff gate; they never open third-party apps or send
messages. JVM window fixtures separately cover native handle revocation,
stop/focus interruption and blocked-return notification recovery. These checks
do not establish OEM overlay or WeChat interoperability.
Failed native verification retains JVM test XML and HTML reports for seven
days, including underlying coroutine exceptions that the console summary omits.
Native CI also prints Gradle exception stacks so packaging failures retain their
underlying cause rather than only the worker exception summary.
Native CI and signed-release builds cap Gradle at two workers and use a 6 GiB
Gradle heap to bound simultaneous ABI/universal APK compression. These workflow
limits do not change the Android application's heap or local build defaults.
Foreground-service JVM fixtures shadow only `MochiApplication.onCreate` so they
retain real host/wake dependencies without starting unrelated process-wide
WorkManager jobs. Each fixture still destroys its service and cancels owned runs.
The emulator grants the app's requested runtime permissions at install,
disables animations, and disconnects Wi-Fi/mobile data before execution.
Because radio toggles do not cover every emulator network transport, CI also
uses root-capable Google APIs images to reject non-loopback IPv4/IPv6 traffic
from the installed Mochi UID. The isolation script checks the emulator, UID,
and both firewall rules before tests run; a failed setup fails the job.
This keeps live release-update dialogs out of navigation tests without changing
production update checks or dismissing unexpected dialogs in assertions.
Loopback fixtures and adb remain available. This setup is for disposable
CI emulators only, not a connected personal phone.

The handset smoke tests that assert portrait composer geometry and agenda
swipes temporarily request portrait orientation on their test Activity and restore
its previous request afterward. They do not change the device's rotation settings.

The onboarding help smoke test waits for the dialog window to own focus, sends
a system Back action through `UiAutomation`, and waits for dismissal. It repeats
the open/close cycle without changing connections. Do not use Espresso's default
root selection here: it can pin the unfocused Activity root underneath the dialog.

The API 29 job installs a pinned official Chromium x86_64 WebView snapshot
because the image's factory WebView does not support the browser's JavaScript.
It verifies the APK's SHA-256 and requires successful provider selection;
API 35 uses its bundled WebView. Semantic snapshot fixtures poll zero-second
observation windows until a fresh snapshot is available, without replaying
actions, within a separate sixty-second test deadline.

The instrumentation job fails for missing, skipped, or failing test results
and retains reports for seven days, including on failure. Credential-dependent
diagnostics, real account/device operations, and opt-in memory benchmarks are
not part of this suite. Emulator success does not establish real microphone/AEC
quality, OEM background behavior, or process-death recovery; those remain
separate acceptance work. The workflow and its emulator setup are in
[`.github/workflows/ci.yml`](../.github/workflows/ci.yml).

For a narrow iteration, run the smallest affected Gradle test or compile task
before returning to the full gates.
Chat overlay/update regressions use `:app:testDebugUnitTest --tests
"*ChatTaskOverlay*Test" --tests "*AppMaintenanceSettingsTest" --tests "*AppUpdate*Test"
--tests "*AgentSettingsRepositoryTest" --tests "*ProviderProfilesUiTest" --tests
"*MochiHomeViewModelTest" --tests "*AppControl*Test" --tests "*AppUiPrivacyTest"`.
The overlay host fixtures exercise permission, preference, lock, visibility,
attachment-failure and App Control exclusivity gates on API 29/35 with a recording
WindowManager. Real Room fixtures cover local success/cancellation disappearing
from attention queries while per-ID overlay observations retain the terminal
badge, release subscriptions and clear it on foreground return. Compose fixtures
cover settings placement, localized actions, terminal animation shutdown and
delayed permission eligibility without lost or replayed voice entry. Update
fixtures distinguish mirror failures and fence late automatic results after
manual interaction. These do not establish real overlay grants, touch routing,
drag bounds, or improved survival on Huawei/HarmonyOS; those require device checks.
Companion HTML card regressions use `:app:testDebugUnitTest --tests
"*CardHtmlTest" --tests "*CardPresentationTest" --tests "*CardWebViewTest"`.
`HtmlCardSmokeTest` runs in the isolated API 29/35 suite and verifies real
offline SVG painting and view disposal; JVM tests cover markup/CSS rejection,
size limits, evidence, blocked resources/navigation and Browser-cookie preservation.
Prompt resource regressions use `:app:testDebugUnitTest --tests
"*AgentOrchestratorTest" --tests "*SubagentsTest" --tests "*JournalGeneratorTest"
--tests "*ContextManagementTest" --tests "*EnglishToolSchemasTest" --tests
"*SkillResourcesTest"`. Synthetic model-message fixtures under
`app/src/test/resources/prompts` pin message order, roles, text and boundaries,
including repair and intermediate-summary calls. Review any fixture changes as
model behavior changes rather than automatically regenerating expected output.
`AgentResourceSmokeTest` checks packaged prompt bytes against runtime loading
alongside the existing Skill/Tool asset checks.
Native workspace/file changes use `:app:testDebugUnitTest --tests
"*WorkspaceFilesTest" --tests "*UploadMaintenanceTest" --tests "*ChatFileStoreTest" --tests "*ChatImageStoreTest"
--tests "*ToolDiscoveryTest" --tests "*BaseToolSchemasTest" --tests
"*SkillResourcesTest" --tests "*ToolCatalogTest" --tests "*MochiDatabaseTest"
--tests "*MochiDatabaseMigrationTest" --tests "*ConversationTasksTest" --tests
"*CompactSurfacesUiTest" --tests "*ChannelAttachmentsTest" --tests
"*FileOutboxTest" --tests "*ChannelHistory*Test"`. Protocol fixtures prove
bounded transport and receipt behavior, not real-account delivery or Android/OEM
file access. Windows without symlink privileges skips the symlink fixture; the
same fixture must execute in Linux CI.
`WorkspaceFilesDeviceTest` also runs in the API 29/35 smoke suite and can run
alone on a handset. It creates, imports, edits and copies only a unique temporary private
workspace, then deletes that fixture; it does not change settings or call a model.
It also rejects writable/non-regular extension streams and imports unchanged
WorkBuddy originals from an unlinked read-only descriptor into `workbuddy_ws`.
This covers Android filesystem/SELinux behavior that host JVM tests cannot prove.
Appearance regressions use `*AgentSettingsRepositoryTest`, `*MochiHomeViewModelTest`,
`*AppearanceSettingsUiTest`, `*ProviderProfilesUiTest`, `*CompactSurfacesUiTest`,
`*CompanionFaceTest`, `*FocusStandbyUiTest` and `*TaskCenterUiTest`.
They cover default-dark persistence, storage failure, live system resolution,
palette contrast, large fonts, draft/task/voice continuity and pure-black standby.
Language regressions use `*AppLanguage*Test` and
`ProviderProfilesSmokeTest#languageChangesKeepActivityAndDraft`.
They cover single-row scrolling, no-op selection, translation and Activity/state continuity.
Image/camera regressions include `*core.images.*`, `*platform.images.*`,
`*AgentOrchestratorTest`, `*AgentMemoryRepositoryTest`,
`*MochiDatabaseMigrationTest`, `*MochiExtensionClientTest` and
`*CompactSurfacesUiTest`. `CameraCaptureAcceptanceTest` is separate opt-in
hardware acceptance: run only with explicit device-owner consent, camera
permission and instrumentation argument `allowCameraCapture=true`. It captures
front/back and attempts background capture, never calls a model or publishes
history, deletes its returned photos, and logs only dimensions/size or typed
failure. Instrumentation may receive OS background exemptions, so its result
does not promise unattended channel capture on every Android/OEM version.
Channel regressions use `:app:testDebugUnitTest --tests "*core.channels.*"
--tests "*LocalFirstQueueTest" --tests "*MochiDatabaseMigrationTest"
--tests "*AgentOrchestratorTest" --tests "*AgentTaskRuntimeTest"
--tests "*CompactSurfacesUiTest" --tests "*ChannelHistory*Test"`. Also run memory/journal and Home ViewModel
regressions when changing shared-history projection. Official-account and
Android background acceptance remain separate from these deterministic fixtures;
see [Channels](architecture/CHANNELS.md).
Verify that new cases appear in the runner's JUnit XML reports: Kotlin local
functions annotated `@Test` are not discovered as class-level tests.

Automatic context regressions use `:app:testDebugUnitTest --tests
"*ContextManagementTest" --tests "*ContextKnowledgeRepositoryTest" --tests
"*OkHttpOpenAiChatClientTest" --tests "*ResponsesAdapterTest" --tests
"*SubagentsTest"`. `ContextManagementDeviceTest` also runs in the isolated
API 29/35 smoke suite. Packaged-tokenizer benchmarks and explicitly authorized
synthetic Chat/Responses acceptance use the separate
[`ContextManagementAcceptanceTest`](architecture/AGENT_CONTEXT_MANAGEMENT.md#device-acceptance),
not the network-isolated CI suite.
Context regressions include the exact 8K trigger, source-relative 30% soft targets,
separate hard request/output budgets, complete-block expansion and atomic rollback,
unknown-capacity direct sends, root-shared recovery without telemetry, maximum
success sample isolation/expiry, nonblocking cache persistence, and final HTTP
output-field serialization. Device smoke also measures synthetic warm request
median/p95 and verifies that unchanged compacted history causes no extra summaries;
this is local overhead, not provider latency or model throughput.

Provider onboarding and Settings regressions run with
`:app:testDebugUnitTest --tests "*ProviderProfilesUiTest" --tests
"*ProviderConnectionCheckTest" --tests "*MochiHomeViewModelTest"`.
They cover collapsed groups, explicit destinations, alternate providers,
load failures, unavailable-AI guards and cancelled checks without persistence.
Provider diagnostics regressions use `:app:testDebugUnitTest --tests
"*ModelTelemetry*Test" --tests "*Configuration*Test" --tests "*TaskCenterUiTest"
--tests "*OkHttpOpenAiChatClientTest"`. These cover root/child accounting, missing
usage, diagnostic exclusion, retention, clear-generation isolation, schema reopen,
schema-1-to-2 migration with preserved usage, compaction outcome classification,
safe error advice and large-text UI. `TelemetryDeviceTest` is in the isolated
API 29/35 suite: it uses a separate temporary database and synthetic transport,
never a saved provider or user records. Its measurements isolate metadata capture
with reused estimates from actual network/tokenizer latency; record device/build
configuration before interpreting those numbers.
Connected-layout instrumentation creates a synthetic loopback-only connection
only when the catalog is empty, sends no AI requests and deletes only its own
profile afterward. Existing complete accounts are reused unchanged; incomplete
or unselected real accounts fail the fixture rather than being replaced.

Conversation execution ownership and unified foreground-host regressions run with
`:app:testDebugUnitTest --tests "*ExecutionSessionsTest" --tests
"*MochiForegroundServiceTest" --tests "*AndroidWakeRuntimeTest" --tests
"*MochiHomeViewModelTest"`. These cover stale notification actions, terminal
identity, data-sync without microphone, private dismissible results and service
timeout cancellation. Handset acceptance also checks Companion notification and
headset/wake entry, exact Stop, and equal read-only requests with continuous
screen-on versus natural screen-off. Record real run IDs, OEM freeze events,
foreground-service types and resource release; a successful model run is not
proof that a requested price or other business result was verified.

`ForegroundExecutionSmokeTest` is an opt-in handset fixture, excluded from the
CI suite. Run it on an unlocked, authorized device with
`-e mochiExecutionSleepDiagnostic true` and a matching test APK. It exercises the
real execution host through sixty seconds of screen-off progress, then checks
the dismissible result and unchanged provider/Agent settings. It makes no model
calls, changes no saved preferences and wakes the screen in cleanup. It does not
replace a natural-sleep live Agent run or physical headset/microphone acceptance.

### Markdown presentation and speech

The host pins CommonMark and its GFM tables extension to 0.33.0. Native Compose
rendering, speech plaintext and notification previews share this parser; no
WebView or image-fetch dependency is involved. Focused JVM/Robolectric checks:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*MarkdownTextTest" `
  --tests "*MarkdownContentTest" --tests "*SpeechTextTest" --no-daemon
```

These cover syntax, safe links, native code/table scrolling, text replacement,
localized code cues, URL/code suppression and grapheme-safe previews.

### Bundled Agent resources

Edit `agent_resource/skills/<name>/SKILL.md` or
`agent_resource/tools/<provider>/...` directly; do not edit generated assets.
Skill frontmatter contains standard `name`, `description` and string-valued
`metadata.mochi-*` fields. Bundled metadata uses JSON-quoted scalar strings,
which are valid YAML, with two-space indentation beneath `metadata`.
Follow the [Skill disclosure contract](architecture/TECHNICAL.md): short
descriptions, concise complete instructions, and references loaded only as needed.
Only the root `SKILL.md` needs discovery frontmatter; references and maintenance
READMEs do not. English is the runtime source; Chinese localization is for UI
display, not a second instruction set. Keep this rule here rather than repeating
it in each provider's maintenance notes.
Dependency lists are space-separated Tool names; empty optional lists use `""`.
The original stable IDs and legacy IDs preserve existing Room preferences.
For alternative providers, use `mochi-provider-label` and a space-separated
`mochi-provider-prefixes` string; single-prefix declarations remain supported.
At least one available matching Tool satisfies that aggregate. Required exact
Tools are still cumulative and optional Tools never satisfy a missing provider.
Merged legacy preferences use any-enabled semantics unless a canonical override
exists. Cover mixed old preferences and canonical opt-out in repository tests.

`:app:generateAgentResources` validates identities, metadata, English Skill
text, complete-sentence descriptions, English discovery summaries, relative
references, path safety and resource sizes, then packages the
files and generated content-hash index into APK assets. Native Tool executors
load their definitions by exact name; updating JSON does not implement a new
executor or grant permission. Static source files use UTF-8/LF without trailing
whitespace. Resource loading is covered by `SkillResourcesTest`; native Tool
schemas, persisted Skill settings and discovery retain their existing suites.

DingTalk connection and credential handling regressions run with
`:app:testDebugUnitTest --tests "*DingTalk*Test" --tests "*McpClientTest"
--tests "*ToolCatalogTest" --tests "*MediaToolsUiTest" --tests "*SkillResourcesTest"`.
They use synthetic catalogs and loopback HTTP, not saved credentials, real
documents or sent messages. Live acceptance requires separately authorized
Workspace login in the unified native dialog and organization CLI access.
Fixtures cover managed device exchange, atomic poll envelopes, organization
denial, safe errors, cancellation, routing, shared refresh and stale connections.
Confirm actual discovered
Tools, permissions, a requested document operation and a specifically authorized
message; mock success does not establish those provider capabilities.

Existing Tencent full-schema translations remain in its per-tool directories.
Feishu and DingTalk document/chat English discovery summaries use the
[Feishu hosted contract](https://open.feishu.cn/document/mcp_open_tools/developers-call-remote-mcp-server)
and [DingTalk document reference](https://github.com/aliramw/dingtalk-docs/blob/main/references/api-reference.md),
plus the official [Workspace source](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli).
These are not captured full parameter schemas. Official Notion documentation
is available in English; all actual schemas still pass the common language gate.
Keep public-source review notes alongside the provider's resources.
Update supported-operation summaries when reviewed documentation changes;
never expand Tool allowlists merely to mirror a larger upstream catalog.
Feishu and DingTalk summaries are applied during connection discovery; existing
stored summaries refresh on reconnect, without silently replacing official
English text. Public reference review is not an authenticated catalog probe.
No documented language-selection header is assumed for Tencent, Feishu or
DingTalk. Do not mark an authenticated catalog as current without fetching it
with authorization. Bundle full translations only with the exact source schema
and fingerprint; never replace parameter names, enums or validation from prose.

First-party extension definitions share
`agent_resource/tools/extensions/<id>/definitions.json`. The shared API's
`generateExtensionToolAssets` task and variant-specific counterparts package
only those descriptors under `assets/extension_tools/`, separate from the
host's indexed resources. `BundledExtensionToolsTest` checks their typed
contracts and English annotations. `AgentResourceSmokeTest` in the API 29/35
CI suite checks actual APK resources and runtime loading, not just JVM fixtures.
Generated-asset tasks must write to the output directory supplied by AGP;
successful JVM resource loading alone does not prove APK packaging.

`BundledAnnotationsDiagnosticTest#exportExistingTencentAnnotationCacheOnly`
is opt-in (`mochiExportBundledEnglish=true`) and excluded from CI smoke.
It exports only enabled Tencent public Tool schemas and existing cached English
annotations for maintaining bundled resources. Missing cache entries fail;
it does not translate, invoke business Tools, export credentials or change cache.
Run it only with authorization on a matching signed instrumentation build.

Memory retrieval regression sources and diagnostic instructions are owned by
[Memory design](architecture/MEMORY_DESIGN.md#2-diagnostics-and-verification).

Tool discovery and payload regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*ToolDiscoveryTest" `
  --tests "*EnglishToolSchemasTest" `
  --tests "*BaseToolSchemasTest" --tests "*AgentOrchestratorTest" `
  --tests "*ResponsesAdapterTest" --tests "*ToolCatalogTest" `
  --tests "*MochiDatabaseTest" --no-daemon
```

These exercise local discovery, both ordinary-function API loops, scoped/live
availability, shared Skill relations, scoped-search revocation/cancellation,
Skill readiness and the actual serialized base-schema budgets.
`BaseToolSchemasTest` prints `SCHEMA_SIZE_TOTALS` in its test output without
executing Tools or contacting a model. Policy, workflow and current measurements
are owned by [Tool discovery and disclosure](architecture/TOOL_DESIGN.md).

### Opt-in Tool and shopping diagnostics

Update matching app/test APKs in place before running device diagnostics.
They are excluded from CI and require explicit authorization; never enable
providers, grant permissions or clear application data to make them pass.
Live model calls and uncached schema/Skill translations consume quota.

| Test class / method | Instrumentation arguments and scope |
| --- | --- |
| `core.agent.ToolSearchDiagnosticTest#inspectAvailableCatalog` | `mochiToolRetrievalDiagnostic=true`; enabled Tool names only |
| `#measureRetrievalCases` in the same class | Same opt-in; scripted `tool_search`, no business execution. Optional `mochiCompareSkillScopes=true` |
| `#verifyEnglishSkillInputs` in the same class | Same opt-in; check model-facing Skill language without executing workflows |
| `#liveReadOnlyWeatherLoop` in the same class | `mochiToolSearchLiveDiagnostic=true`; permits discovery and one configured Amap weather lookup |
| `core.agent.LiveToolSearchQueryDiagnosticTest#measureModelGeneratedQueries` | `mochiLiveToolQueryDiagnostic=true`; model-generated search only, business calls rejected |

Retrieval cases use app-cache `tool-retrieval-cases.json` (`group`, `query`,
optional `skill_name`, `expected`) or bundled `tool-search-english-cases.json`.
Live cases use `live-tool-query-cases.json` (at most 60 cases) or bundled
`tool-search-chinese-cases.json`; expected labels never reach the model.
`mochiCompareSkillDirectories=true` compares absent Skills, Skills without
directories and normal directories; `mochiCapabilitySelectionOnly=true`
isolates final-capability selection from natural task routing.
Results are checkpointed in `tool-retrieval-results.json`,
`tool-retrieval-timings.json` and `live-tool-query-results.json`; supporting
schema/directory audits also stay in app cache. Distinguish search accuracy,
coverage, preparation time and model latency. Serialized bytes are not billed
tokens; scripted timings and individual runs do not prove production performance.

`core.agent.AuthorizedShoppingDiagnosticTest` requires
`-e mochiAuthorizedSwitchShopping true`. Its `researchSwitchAndSaveDocument`
fixture compares new non-Japanese Switch 2 listings, may write a task-specific
Tencent document and may add one verified item. It never orders, pays, changes
settings or edits unrelated documents. App operations are restricted to the
user-selected Taobao app; browser mode reuses the existing website session.

| Additional argument (`-e <name> true` unless noted) | Purpose |
| --- | --- |
| `mochiShoppingBrowser` | Use the browser instead of app control |
| `mochiShoppingCartOnly` | Browser-only SKU verification/cart stage, no document operations |
| `mochiShoppingCartAcceptance` | With cart-only mode, limit comparison to two candidates |
| `mochiShoppingSelectionOnly` | With cart-only mode, inspect two candidates and reject further adds |
| `mochiShoppingSelectionDiagnostic` | Bounded clicked-control state/style evidence; no editable values or page source |
| `mochiShoppingCartReadback` | With cart-only mode, navigate only to the known cart URL; no click/input or repeated add |
| `mochiShoppingDocumentId <file_id>` | Continue only that task document; no duplicate creation |
| `mochiRecoverShoppingDocument` | Read-only document recovery by the fixture's exact title |

Other methods: `inspectShoppingPrerequisites` checks app selection/accessibility;
`inspectMarketplaceSearchActivation` records search geometry/obstruction flags;
`inspectCartReadiness` samples loading, target-presence flags and sanitized
frame/resource metadata without model calls or clicks. The last two support
`mochiShoppingAssistVerification=true` for a user-ready native handoff.
`documentWriteGuardRejectsOtherFiles` is the deterministic write-target check.

Keep `authorized-shopping-results.json` and other app-cache diagnostic artifacts
out of Git. A finished test, click acknowledgement or completed handoff is not
business success: verify SKU/price, document and cart readback independently.
After an uncertain add, use readback mode rather than re-adding. Website
verification is user-only; stop if it cannot be completed.

App Control and Media Control regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*AppToolsTest" --tests "*MediaToolsTest" `
  --tests "*AndroidMediaPlatformTest" --tests "*MediaToolsUiTest" `
  --tests "*ToolCatalogTest" --tests "*AppUiPrivacyTest" --no-daemon
```

These use fake media state, Robolectric native controllers/audio settings and
Compose to cover permissions, exact player targeting, self-session exclusion,
supported actions, single-dispatch/uncertain outcomes, cancellation, local-only
volume, installed-player discovery, foreground/unlocked launch guards,
package-targeted song Intents, exact session/track readback, scheduled launch
rejection, independent migrated switches and concise Browser > App Control > Media Control > Amap
presentation with authorization-time disclosure. They
do not grant notification access on a phone, change real device volume or
certify a particular QQ Music/NetEase/OEM player version. Real-player acceptance
requires explicit user authorization and readback on the installed version.
App assistance additionally covers persistent explicit app selection, empty
selection, live app revocation, filtered controls, safe popup-dismiss semantics,
native close/search icon discovery, rejected ambiguous ad wrappers, shared registry references and
separate playback verification/navigation results. The opt-in device fixture uses
`UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`; it must not suppress the
user-authorized production service while testing it.
`AppAssistanceDeviceTest#verifyAuthorizedPopupDismissal` is separate opt-in
acceptance for a popup already displayed in an authorized app. Require device-owner
approval and pass `mochiDismissPopup=true`, `mochiPopupPackage` and the exact
`mochiPopupCloseLabel`. It applies the production snapshot/semantic policy to real
`UiAutomation` nodes, uses the production node-bound touch-point policy for one
uniquely matched dismiss control, then observes its disappearance without
retrying the touch. It never opens an ad or
changes app selections. This verifies native dismissal, not a complete Agent run;
JVM fixtures separately cover service dispatch and reference revalidation.
Do not grant accessibility via ADB; users enable it manually after disclosure.
Focus navigation regressions are in `NavigationPolicyTest`,
`MochiNavigationReducerTest` and `MochiHomeViewModelTest`: explicit-intent policy,
Tool/final-directive parsing, saved Focus state, idempotent enter/exit and
preserved Home presentation. Real-device return/Focus verification must not
restart the host with instrumentation while exercising its bound accessibility
service.

Planner/Agent integration regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*PlannerRepositoryTest" `
  --tests "*AgentScheduleTest" --tests "*MochiDatabaseMigrationTest" `
  --tests "*AgentToolRegistryTest" --tests "*PlannerUiTest" `
  --tests "*UserReminderTest" --tests "*NavigationPolicyTest" --no-daemon
```

These cover native recurrence expansion and per-occurrence changes, finite
defaults, revision conflicts, durable manual/scheduled runs, migration from
every released schema, opt-in reminders and notification denial, large-text
editor behavior, unified week/date navigation, grouped execution history,
projected recurrence versus recorded outcomes, and exact execution-result presentation. They use synthetic
records, Room and Robolectric, not real provider or personal-device operations.
Device force-stop, OEM delivery restrictions and real voice parsing still need
separately authorized device acceptance.

Daily journal regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*Journal*Test" `
  --tests "*MochiDatabaseMigrationTest" --tests "*AgentMemoryRepositoryTest" --no-daemon
```

These use synthetic records and fake model replies to verify whole-day paging,
DST windows, source deduplication, cutoff states, bounded prompt assembly,
claim fencing, deletion tombstones, default-off migration, source counts,
missing-input versus empty-summary states, consent and
large-text journal controls. They do not invoke a live Provider or establish
OEM midnight delivery guarantees.

Skill readiness/content regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*MochiDatabaseTest" `
  --tests "*ToolCatalogTest" --tests "*AgentOrchestratorTest" `
  --tests "*MochiHomeViewModelTest" --tests "*ExtensionSetupUiTest" `
  --tests "*SkillsShClientTest" --tests "*AgentLinkToolTest" --no-daemon
```

These cover every built-in Skill's mandatory dependencies, document-provider
any-one-Tool readiness, exact role-scoped `allowed-tools` headers, multiline
imported declarations and explicit invalid-metadata rejection, suspended/unknown
UI states, and the absence of retired-operation/version-history guidance in
built-in prompts. They do not modify phone configuration or call live providers.

Tencent Docs Smart Canvas regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*ToolCatalogTest" `
  --tests "*MochiDatabaseTest" --tests "*AgentOrchestratorTest" --no-daemon
```

These use synthetic schemas to cover default-on current Smart Canvas Tools,
version-1 catalog upgrade, preserved individual switches, deferred discovery
for disabled connections, and the concise Skill's update/readiness contract.
For separately authorized device diagnostics, `DocumentToolCatalogDiagnosticTest`
has an opt-in `inspectLiveTencentTools` method (`mochiTencentDiscoveryDiagnostic=true`).
It lists the live, unfiltered Tencent MCP catalog using the existing native
connection, logging only tool metadata, never credentials or document contents.
This distinguishes server changes from stale caches and allowlist omissions;
normal instrumentation runs skip live discovery.

Only after explicit user authorization, the same class's
`createAndEditIndependentSmartCanvas` (`mochiTencentWriteDiagnostic=true`) creates
one uniquely titled fixture through the enabled production Tools, verifies its
initial body, appends MDX, updates that exact appended block, and reads back
the result while checking the original paragraph. It never searches,
edits or deletes existing user documents. A private cache receipt is written
before creation and retained with the returned file ID/link to prevent blind
replay after a timeout. Inspect that exact receipt and its fixture before
authorizing another run; never delete unrelated app data.
`updatePreviouslyCreatedFixture` (`mochiTencentUpdateFixtureDiagnostic=true`)
can separately verify updating the still-unmodified appended paragraph of that
exact receipt's fixture; it rejects missing or ambiguous targets and does not
create another document. Live checks are not
part of CI and require a same-signer in-place app/test APK update.

Browser assistance regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*UserAssistanceTest" `
  --tests "*BrowserSettingsTest" --tests "*BrowserModeTest" --tests "*BrowserViewOwnershipTest" `
  --tests "*BrowserCredentialsTest" --tests "*BrowserCredentialCaptureTest" `
  --tests "*BrowserCredentialsUiTest" `
  --tests "*AgentOrchestratorTest" --tests "*Skill*Test" --no-daemon
```

Skill catalog changes additionally run `:app:testDebugUnitTest --tests
"*MochiDatabaseTest" --tests "*AgentOrchestratorTest"`. These cover legacy Web
Search enablement moving to Browser without duplicate entries, new-ID override
precedence, read-only discovery/loading, and optional tool headers restricted to
the calling registry. These deterministic checks validate the contract, not
live-provider model choices or real-site authentication.

`AgentBrowserSemanticSnapshotTest` uses local synthetic HTML to cover unmarked
DIV/SPAN statistics, action prioritization beyond 100 links, shadow controls,
editable-value redaction, native input/select events, reference replacement and
covered/hidden click rejection. No real video likes/favorites are mutated.
Its nested-shadow comment fixture also requires typing and clicking a reply
control to activate focus-driven editor UI: the publish button must become
visible in both the DOM and the Tool snapshot without any publication. This
exercises native WebView input focus even without a mounted browser card.
`WakeKeywordDeviceTest` feeds 16 kHz mono PCM16 fixtures through the production
native detector. For each selected language, it requires its wake phrase to be
accepted and the other phrase plus two ordinary commands to be rejected.
Fixtures under `app/src/androidTest/assets/wake` are offline Windows SAPI output:
Zira says "Hi Mochi" and "Please show the latest video"; Huihui says "老莫老莫"
and "请看看最新的视频有多少收藏". They contain no user recordings and do not
ship in the application. Generate with `SAPI.SpVoice` and `SAPI.SpFileStream`,
`Format.Type=18` (16 kHz, 16-bit mono), rate 0. Zira mispronounces the brand by
default, so its wake fixture uses SAPI
`<pron sym="m ow 1 ch iy">Mochi</pron>` for "MOH-chee". Synthetic acceptance is not
evidence of human, distance, noise or echo accuracy; those still need device
acoustic evaluation.

After an in-place app/test APK update, `feature.home.BrowserExperienceSmokeTest`
checks the always-visible management entry, desktop viewport, explicit handoff,
snapshot pause, continuation, credential-save confirmation, password redaction,
account deletion without logout, Cookie reuse across turns and complete per-site
deletion. Its form-less SMS fixture uses a real touch to verify phone-only saving,
masked-code exclusion, and filling without changing the code or auto-submitting.
No real SMS is sent. JVM coverage verifies legacy password-catalog reads, SMS
records rejecting codes, encrypted storage, stale revisions, exact-origin
capture, public/private suffix grouping, and half-width credential/data swipe
actions. Grouping tests initialize OkHttp's Android assets under Robolectric,
so the actual bundled public-suffix list is exercised rather than a fake resolver.
Handoff layout cases in `BrowserCredentialsUiTest` cover compact page allocation,
large text, explicit return, details/menu actions and question-sheet answers.
The device handoff case checks website history without returning control, keyboard
insets hiding/restoring the request strip, filling through the exact-origin picker,
and rejection of stale handoff navigation; after Return to Mochi the same WebView
must be attached and visible in Home, not merely readable while detached.
`BrowserViewOwnershipTest` covers delayed/duplicate release of an old UI host
after reparenting, current-host detachment and remounting without replacing the
page. These cases never use a real saved account.
A separate device case submits the
non-sensitive query `mochi browser fixture` to public Bing and checks full-screen
manual browsing, back/forward, the shared credentials popup and Home/resume
preserving the same session and entered form text, then confirms scoped data
deletion closes the manual page without losing its result. A fourth case opens
the nested website list, deletes a credential without removing its Cookie, and
deletes parent/subdomain data without removing the remaining account or an
unrelated fixture site's Cookie. The layout test renders
`app/build/reports/browser-accounts-fixture.png` and
`app/build/reports/browser-website-details-fixture.png` using synthetic metadata.
Login fixtures use synthetic HTML under the reserved
`mochi-browser-fixture.example` host, no real website/account request, and
deletes only that fixture site's data. Actual website login/expiry, authentication
compatibility and mode quality still require manual user-owned website testing.
The handoff may speak its synthetic explanation through the configured TTS.
Never clear all phone website data as a test or record real login credentials.
Only after explicit authorization, `platform.browser.BrowserSiteDataDiagnosticTest`
can clear one real website with `mochiAuthorizeBrowserSiteDeletion=true` and
`mochiClearBrowserSite=<exact-registrable-domain>`. It uses the production scoped
deletion path, verifies absent site data and unchanged saved-account metadata,
and never prints Cookie/credential values. It rejects subdomains, URLs and public
suffixes rather than silently broadening the target; normal runs skip it.

On MIUI, a runner can report a test as started while
`Instrumentation.startActivitySync` is still waiting: system logs may show
`Abort background activity starts` before any test-body or Activity lifecycle
events. Keep the phone unlocked and inspect that evidence before retrying.
For an already-waiting `MainActivity` scenario, explicitly launch its matching
intent from a second terminal; a component-only launch does not match:

```powershell
adb -s <serial> shell am start -a android.intent.action.MAIN `
  -c android.intent.category.LAUNCHER -f 0x10008000 `
  -n com.example.mochi_pet/.MainActivity
```

Use this only for a confirmed blocked launch, not while a test body is running.
Each subsequent scenario can need the same assistance. Do not change background
permissions or weaken assertions to get a pass. Require all selected tests to
pass; an instrumentation crash can still return shell exit code zero.
Expression-bodied JUnit methods must return `Unit`; use `runBlocking<Unit>`
when the last UI assertion/action returns a semantics interaction rather than
`Unit`, otherwise JUnit rejects the class before any fixture runs.
If the user approves temporary stay-awake, record and restore the original
`stay_on_while_plugged_in` value in `finally`. Check the actual charging type:
some phones report computer power as AC, so USB-only stay-awake does not apply.

Custom REST regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*Rest*Test" `
  --tests "*ToolCatalogTest" --tests "*MochiHomeViewModelTest" --no-daemon
```

These cover typed requests, encrypted catalog persistence, revision revocation,
single-dispatch HTTP fixtures, cancellation, response limits and Compose setup.
Transport fixtures allow loopback only through an internal test client; the
production client always applies the public-address policy. No real API
credentials or provider calls are used.
After `adb install -r`, `feature.home.RestApiSmokeTest` verifies both Add tool
paths without saving or testing an endpoint and checks AI/speech catalogs remain
unchanged. Real API business semantics require separate authorized testing.

Saved AI connection regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*ProviderSettingsRepositoryTest" `
  --tests "*ProviderShareManagerTest" --tests "*ProviderSharingTest" `
  --tests "*ProviderProfilesUiTest" --tests "*OkHttpOpenAiChatClientTest" `
  --tests "*MochiHomeViewModelTest" --no-daemon
```

These use synthetic credentials and intercept preset requests without contacting
real providers. Device `feature.home.ProviderProfilesSmokeTest` opens Settings,
checks Share/import is first, opens the saved speech profile editor, confirms
active AI/speech credential decryption without printing it, and verifies both
catalogs are unchanged. Update with `adb install -r`;
never uninstall or clear data. Real account/model Tool compatibility still needs
authorized provider-specific testing and is not implied by endpoint presets.

Responses regressions additionally run `:app:testDebugUnitTest --tests
"*ResponsesAdapterTest" --tests "*OkHttpOpenAiChatClientTest" --tests
"*AgentOrchestratorTest" --tests "*ProviderSharingTest" --tests
"*ProviderShareManagerTest" --tests "*ProviderSettingsRepositoryTest" --tests
"*ProviderProfilesUiTest"`. They cover stateless tool continuation, images, exact
URLs/auth, optional schemas, failure/cancellation without fallback, legacy Chat
defaults, same-key protocol changes, v5 shares and the advanced selector.

After an in-place app/test APK update, the opt-in
`core.agent.llm.AzureResponsesDiagnosticTest` uses the active saved connection
only when its host and deployment match explicit instrumentation arguments:
`-e mochiResponsesDiagnostic true -e mochiAzureResourceHost <host>
-e mochiAzureDeployment <deployment>`. It sends a fixed synthetic Agent prompt,
executes only a local no-side-effect fixture tool, and checks the final reply
through the production Agent loop with the saved Provider request timeout.
It consumes model quota, but sends no user history/persona, real Tool definitions,
or business data. Logs contain only request durations and counts.
Only with explicit permission, `-e mochiEnableResponses true` switches that
connection's protocol after success, preserving its key and all other settings.
Without the diagnostic opt-in, the test is skipped.

`core.agent.llm.AzureTransportDiagnosticTest#measureRealResponseCompression`
adds payload-free, test-only transport observations. Run it with
`-e mochiAzureTransportDiagnostic true`, the same explicit
`mochiAzureResourceHost`/`mochiAzureDeployment` arguments, and an already active
Azure Responses connection. It does not enable a provider, change protocol or
timeout settings, or export the Keystore-backed credential.

The fixture captures the current base schemas and the base set plus the
already-enabled `tencent_docs_smartsheet_add_fields` definition through a
scripted, local `tool_search`. No captured Agent prompt is sent to a provider.
The live requests use only a fixed synthetic prompt and zero, base, or
base-plus-large Tool definitions. Returned calls are never dispatched.
Two repetitions alternate default OkHttp gzip negotiation and explicit
`Accept-Encoding: identity`, for twelve non-streaming requests with the saved
Provider request timeout. These share a test-owned connection pool; the first request
can include cold-connection cost, so raw variant timings are not a causal
compression benchmark.

`azure-transport-results.json` is checkpointed in app cache. It contains a
bounded DNS/connection/TLS/upload/response event timeline, connection-attempt and
exchange counts, sanitized encoding/protocol categories, request bytes,
pre-decompression network-body bytes and post-decompression bytes. Network-body
counts exclude HTTP headers/framing and TLS overhead. Multi-exchange counters
are cumulative; the encoding fields describe the last exchange, so compare
compression ratios only on successful single-exchange samples.
Failures remain in the report; each schema set must have at least one success
under both variants for the fixture to pass. It records no URLs, IP addresses,
headers beyond encoding categories, keys, prompts, output text or Tool arguments.
This diagnostic consumes model quota and is never part of CI.
`byteCountersDistinguishCompressedAndDecodedBodies` checks the counters against
synthetic gzip data without a provider. Production transport behavior is described in
[Technical design](architecture/TECHNICAL.md#transport-observations).

`core.agent.PreparationDiagnosticTest#inspectAndReplayEnglishPreparation`
requires `-e mochiPreparationDiagnostic true` and an already active Azure
connection. It inventories preparation-cache write times, enabled metadata
counts and metadata-loading durations without exporting names or text.
With separate permission, `-e mochiColdPreparation true` replays English
Skill-description and external Tool-schema preparation into a new isolated
temporary cache, then repeats against that cache. This uses the saved model,
consumes quota, and is bounded to 64 translation requests and ten minutes.
It sends only the same metadata annotations as production preparation, never
conversation history, persona, business Tool calls or credentials in reports.
The original cache, Provider settings and speech settings must remain unchanged.
The diagnostic keeps its own foreground Activity screen awake during measurement;
keep the phone unlocked and do not switch apps. Each request records elapsed and
uptime durations so device sleep is distinguishable from active request time.
The temporary cache is deleted even on failure; numeric timing/count/error
evidence is retained in `preparation-diagnostic.json` and instrumentation output.
Use an instrumentation APK signed to match the installed app; never uninstall
the app or clear its cache to create a cold sample.

`core.agent.llm.PhoneAiNetworkDiagnosticTest#traceReadOnlySwitchPrices`
requires `-e mochiPhoneAiNetworkDiagnostic true` and explicit
`mochiAzureResourceHost`/`mochiAzureDeployment` matching the active Azure
Responses connection. It runs a synthetic public Switch 2 price lookup through
the main Agent and researcher, with no private history and a guard permitting
only Skill/discovery, delegation and Browser navigation/read/scroll.
An explicitly authorized `mochiReadOnlyQuery` (1-2000 characters) can replace
that query to reproduce another read-only public lookup; it is never logged.
The same opt-in permits `#reportConfiguredTimeout` to report only the saved timeout
without a network request, credential export or configuration change.
It does not log prompts, responses, credentials, URLs or Tool arguments.
Per-request instrumentation records contain actor, DNS/TCP/TLS/HTTP phases,
HTTP status/API error code, exception classes, bounded Azure request IDs and
screen/idle state. DNS, socket, TLS, transport timeout and HTTP/protocol failures
are classified separately; no response body text is exported. Records
also include allowlisted response status/item/content types, phase, incomplete
reason and known static protocol-failure reasons; unknown strings become `other`.
This separates incomplete/refused/commentary-only or malformed Responses
without retaining message content, Tool arguments or opaque reasoning.
The summary is checkpointed to `phone-ai-network-diagnostic.json`. The fixture permits at
most 60 model requests and four minutes, consumes quota, and is excluded from
CI. It changes no power/network/provider settings and does not keep the screen
awake. Run it only with explicit permission on matching signed app/test APKs.

Speech profile regressions additionally cover `SpeechSettingsRepositoryTest`,
`SpeechSynthesisSettingsTest`, `CloudSpeechRuntimeTest`, and `WakeBriefingTest`:
legacy active/inactive migration, isolated same-provider accounts, non-overwriting
multi-share import, inactive-account preview, and voice-only switch cancellation.
Device smoke does not send recognition audio or consume synthesis quota.

Feishu integration regressions:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*Feishu*Test" `
  --tests "*McpClientTest" --tests "*ToolCatalogTest" `
  --tests "*MochiDatabaseTest" --no-daemon
```

These use synthetic credentials and local fixtures, not an actual Feishu account.
Device acceptance separately requires a user-owned published Feishu app: follow
Tools > Feishu MCP, confirm browser return, permission denial, cancellation,
refresh and process-death retry, then read/search an authorized document.
Only with explicit permission create/update a test document and verify readback.
Never request App Secret/tokens in chat or put them in logs/screenshots.
The callback is `http://127.0.0.1:43827/oauth/feishu` on the same phone; do not
configure it as a manual MCP endpoint or weaken the public HTTPS policy.

After an in-place app/test APK update, the opt-in
`com.example.mochi_pet.core.tools.FeishuCallbackDiagnosticTest` with
`-e mochiFeishuCallbackDiagnostic true` opens the phone's browser on a synthetic
localhost callback and checks receipt and port release. It does not contact
Feishu, exchange tokens, or modify provider settings. This proves local browser
return only, not acceptance of the redirect by a real Feishu app.

Task center and configuration-check regression coverage:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*AgentTaskRuntimeTest" `
  --tests "*AgentLinkTaskSnapshotTest" --tests "*ConfigurationCheckTest" `
  --tests "*ConfigurationDiagnosticsTest" --tests "*TaskCenterUiTest" `
  --tests "*TaskDashboardTest" --tests "*AgentScheduleTest" --no-daemon
```

Device acceptance should cover empty and restored task lists, foreground and
child cancellation, stopping a queued/running schedule without disabling the
next recurrence, Termux refresh/output/Stop/Forget, and AgentLink revocation,
unknown outcomes and native chat handoff. Confirm checks do not run on open,
show the quota disclosure, remain cancellable, and never change configuration.
Run model checks only with explicitly authorized test credentials; the JVM
suite verifies the fixed request and failure handling without network access.
Verify repair entry points and narrow-screen/large-font reachability.
The dashboard Compose tests also render English/Chinese synthetic fixtures to
`app/build/reports/task-dashboard-fixture.png` and
`app/build/reports/task-dashboard-zh-fixture.png`. These use the real Mochi
theme without user data; inspect them when changing task layout or typography.
`feature.home.TaskCenterSmokeTest` in the app instrumentation suite exercises
the real header, task center and diagnostic entry without starting a model
probe or changing Provider settings. It may perform the task center's normal
read-only refresh of existing connected tasks.

AgentLink domain/registry regression coverage:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*AgentLinkToolTest" --no-daemon
```

For device acceptance install both Mochi and the independently signed AgentLink
APK. Verify nonce-confirmed authorization and cancellation, provider/individual
switch exclusion, shared CLI/App chat reads, native linked-chat opening, human
revision conflict, revoke, Binder death, reconnect and unknown-write outcomes.
Verify a running remote task survives Mochi cancellation. JVM tests do not prove
cross-APK Android identity, Activity result, or Bridge connectivity behavior.

Receipt/next-wake regressions also cover `AgentLinkResultsTest`,
`DataStoreAgentLinkResultsTest`, `WakeBriefingTest` and `MochiHomeViewModelTest`.
Run with an updated AgentLink APK and Bridge supporting `task.read`. Device
acceptance must cover lost send replies, reconnect/restart, approval/completion,
permission/switch revocation, unread versus announced state, and exact linked-chat
handoff. Test immediate user speech, full local playback, ordinary interruption,
a second `Hi Mochi` (including a command immediately after it), echo-only capture,
unavailable offline TTS/AEC, all three STT providers, and no microphone overlap.
No attached device means these gates are outstanding, not proven by unit tests.

To diagnose cloud synthesis against the phone's saved settings, build
`:app:assembleDebug :app:assembleDebugAndroidTest`, update the matching-signed
app and test APKs with `adb install -r`, and run:

```powershell
adb -s <device-id> shell am instrument -w `
  -e class com.example.mochi_pet.platform.voice.SpeechSynthesisDiagnosticTest `
  -e mochiSpeechDiagnostic true `
  com.example.mochi_pet.test/androidx.test.runner.AndroidJUnitRunner
adb -s <device-id> logcat -d -s MochiSpeech
```

This explicit opt-in sends only a fixed test greeting and consumes the selected
Provider's synthesis quota. Credentials stay on the device, returned audio stays
in memory without playback, and saved settings/history are unchanged. Without
the opt-in argument the diagnostic test is skipped. Never uninstall the target
app or clear its data to run diagnostics.
Optional `-e mochiSpeechDiagnosticExtended true` uses a longer fixed test passage
to exercise streaming responses. Optional `-e mochiSpeechDiagnosticPlayback true`
plays the returned test audio through the same media-volume path as replies,
with transient speech audio focus; it does not change system volume levels.

## Install on a device

Document Tool catalog acceptance is an opt-in test:
build `:app:assembleDebugAndroidTest`, update the matching-signed app/test APKs
with `adb install -r`, then run
`adb shell am instrument -w -e class com.example.mochi_pet.core.tools.DocumentToolCatalogDiagnosticTest -e mochiDocumentToolDiagnostic true com.example.mochi_pet.test/androidx.test.runner.AndroidJUnitRunner`.
It applies the normal local default-policy migration and may rediscover schemas
using saved authorization. It never calls document read/write Tools, and logs
only built-in provider IDs, Tool names and enabled flags to `MochiDocumentTools`,
not tokens, document content or account information.

Mi Home television capability inspection is an explicit read-only device test:
build `:extensions:mijia:assembleDebugAndroidTest`, install the matching-signed
test APK with `adb install -r`, then run
`adb shell am instrument -w -e class com.example.mochi_mijia.TelevisionCapabilityDiagnosticTest -e mochiTvDiagnostic true com.example.mochi_pet.extension.mijia.test/androidx.test.runner.AndroidJUnitRunner`.
It uses the extension's existing authorization in-process and queries selected
televisions only. `MochiTvDiagnostic` logs public model/specification identifiers
and capability IDs, never credentials, home names or device IDs. It also reads
supported state to validate response identity, logging only counts/errors.
Without the opt-in it is skipped. The ordinary diagnostic does not control a
device. Only after explicit user authorization for a physical shutdown, add
`-e mochiTvPowerOff <exact-model>`; this requires exactly one selected television,
sends one power-off through the production Tool, and reports verification
without claiming visual confirmation. Ask the user to observe whether it
actually shuts down or only opens a menu. Never automatically repeat the write.

List connected devices:

```powershell
adb devices -l
```

Install the debuggable APK:

```powershell
adb -s <device-id> install -r `
  app\build\outputs\apk\debug\app-debug.apk
```

The default release artifact is unsigned unless a local signing configuration
is supplied.

Install or update the optional extension without uninstalling either package:

```powershell
adb -s <device-id> install -r `
  extensions\mijia\build\outputs\apk\release\mijia-release.apk
```

## Publish an Android release

Android releases use the next unused monotonic `1.0.x` tag. The tag is the
shared allocator for both supported publication paths, so a pipeline release
and a locally uploaded APK cannot intentionally reuse the same version.

To build and publish in GitHub Actions, open **Actions > Manual Android
Release > Run workflow**. The workflow calculates the next version, injects
it into Gradle, builds and verifies a signed APK, uploads the APK as a workflow
artifact, and publishes it with the matching `v1.0.x` GitHub Release.

For a locally signed APK, create `android\signing.properties`, authenticate
GitHub CLI with `gh auth login`, then run:

```powershell
.\scripts\Build-LocalAndroidRelease.ps1
.\scripts\Publish-LocalAndroidRelease.ps1 `
  -ReleaseDirectory '<release-directory-printed-by-build>'
```

The build script calculates the next remote version and embeds it in five
signed base APKs: `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`, and `universal`,
plus one signed universal `Mochi-Mijia-Extension` APK. It writes them to one
versioned directory together with `Mochi-Termux-Extension` and
`Mochi-WebDAV-Extension`, `Mochi-WorkBuddy-Extension`, `Mochi-Headset-Extension` and `Mochi-HomeAssistant-Extension`. All six extension APKs
must match the base application's signing certificate and version. It writes a
release metadata file and shared SHA-256 manifest. Use
the exact directory printed by that script in the publish command. Local builds
require a clean worktree. The publish script verifies every APK's application
ID, metadata, signature, embedded version, expected ABI set, launcher policy,
and hash, then uploads the APKs and checksum manifest to a new GitHub Release.
If another release wins the version race, rebuild with the newly allocated
version instead of overwriting or reusing a tag. Once a publisher reserves a
remote tag it is never deleted automatically; an interrupted publication may
therefore leave a skipped `1.0.x` value, but can never make a released version
move backward or be silently replaced.

If Git tag discovery fails for a GitHub remote, local release scripts warn and
read the same remote tag namespace through the GitHub CLI REST API instead.
Both paths include reserved tags, not only published Releases; API failure
stops allocation rather than guessing a version. Run
`.\scripts\Test-AndroidReleaseVersion.ps1` to check this fallback without network
access. Git transfers use a bounded low-speed timeout; configure `gh`
authentication as above before relying on the API fallback.

### WorkBuddy desktop sign-in

The optional extension uses a personal WorkBuddy account and its selected
desktop. No developer application or publisher-operated authorization service
is required.

1. Run `.\gradlew.bat :extensions:workbuddy:testDebugUnitTest
   :extensions:workbuddy:lintDebug` from `android` for the offline fixtures.
2. Install matching signed host and extension APKs. Keep desktop WorkBuddy
   online with the same account and allow mobile connections there.
3. In Mochi Tools, connect WorkBuddy, complete sign-in on the official page,
   tap **Read my devices**, and select the intended computer. Enable the
   provider, chat Tool and optional AgentLink Skill explicitly. Task files is
   a separate default-off switch.
4. Verify status, conversation listing and read-only history on that desktop.
   With the owner's approval, create an isolated task, submit one benign prompt
   and confirm the reply in pending updates/Task Center. Check disconnect,
   cancellation, expired sessions and uncertain sends without replaying writes.
5. For file acceptance, use an owner-approved isolated task artifact. Verify
   list and inline read without locate, then explicitly request one download
   (which may upload/share via Tencent). Verify the returned directory/path
   exists under `workbuddy_ws` with identical original bytes and no file picker.
   Check byte/hash mismatches, same-name collisions, limits, cancellation cleanup,
   permission revocation and disconnect. Do not retry an uncertain locate automatically.

The relay protocol is unofficial and version-sensitive. Offline test success
does not prove official-page login, cookie compatibility, relay interoperability
or Windows desktop support. These real-account checks remain required before
claiming a usable connector. Do not record credentials or private task contents
in test fixtures, logs, screenshots or reports.

### Optional CNB download mirror

GitHub remains the canonical signed release publisher. The optional CNB mirror
copies all five published app APKs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`,
and `universal`), the published official extension APKs, and the original SHA-256
manifest without rebuilding or resigning anything. App and official extension updates use CNB
for Chinese Android system locales and GitHub for other languages, independently
of the in-app language override. After anonymous verification, only the latest
stable GitHub release may advance the CNB `updates` branch's `latest.json`.
The index includes GitHub asset identities, sizes, SHA-256 and release notes.
Clients read it anonymously via `/-/git/raw/updates/latest.json` and verify
the corresponding CNB file's availability and size without contacting GitHub.
The workflow needs branch push access; no mirror credentials go on the phone.
See [Application updates](PRD.md#313-application-updates) for fallback behavior.

Create a dedicated public repository at `https://cnb.cool/`. Configure GitHub
**Settings > Secrets and variables > Actions**:

- Repository variable `CNB_REPOSITORY`: the path `organization/hi-mochi`,
  without a URL scheme or `.git` suffix.
- Repository secret `CNB_TOKEN`: a CNB access token restricted to that repository,
  with code read/write, `repo-basic-info:r`, and `repo-release:rw` permissions.
  Never put this token in an APK, public download URL, source file, or chat.

Run **Actions > Mirror Android Release to CNB > Run workflow** with an already
published stable tag, such as `v1.0.22`, for the initial verification or a retry.
Once the variable is configured, Manual Android Release invokes the same mirror
workflow after GitHub publication. A missing/expired token or mirror failure
fails the mirror job visibly; it does not remove or roll back the GitHub Release.
Locally published GitHub releases can be mirrored using the manual workflow.

The mirror pushes only the original source tag (never force-pushes), starts new
releases as drafts, uploads missing assets without overwriting, then downloads
and verifies every draft asset before publication. It downloads every published
mirror file again anonymously and verifies its full size and SHA-256 against
GitHub metadata and the original checksum manifest. Public verification
necessarily follows publication: a failed check leaves the CNB release in place
for diagnosis and fails the job, without reporting the mirror as verified.
The mirror checkout must include full Git history (`fetch-depth: 0`); CNB
rejects source-tag pushes from an incomplete shallow history.
Conflicting assets require manual investigation, never automatic replacement.
An incomplete already-published mirror fails by default. To intentionally expand
an older ARM64-only mirror, select `complete_published_release` in the manual
workflow (or pass `-CompletePublishedRelease` locally). This first checks all
existing asset metadata and anonymously verifies every existing selected file,
then adds only missing official files with overwrite disabled and verifies the
entire public set again. It never changes existing attachments or source tags,
and does not hide or recreate the published release. Temporary downloads are removed on
normal success/failure; hosted runners are disposable if a job is cancelled.

Use a dedicated CNB organization and do not bind a paid Tencent Cloud budget.
CNB currently includes 100 GiB of object storage; this is an allowance, not an
unlimited free CDN guarantee. The script additionally stops before the mirror's
release attachments plus the incoming batch exceed 20 GiB. This conservative
check is not an organization-wide billing meter and does not count other
repositories, Git, LFS, or build use. No old releases are deleted automatically.
See [CNB pricing](https://docs.cnb.cool/zh/pricing.html) and
[public download permissions](https://docs.cnb.cool/zh/guide/role-permissions.html).

Run `.\scripts\Test-CnbAndroidRelease.ps1` with PowerShell 7 for deterministic,
offline contract checks. Real acceptance additionally requires a user-owned CNB
repository/token and a successful complete anonymous download of the mirrored
Mochi release; a fixture test or unrelated public download is not that acceptance.

### WebDAV acceptance

Run `:extensions:webdav:testDebugUnitTest :extensions:webdav:lintDebug
:extensions:webdav:assembleDebug`, plus the host ToolCatalog, extension-client,
setup-UI, database Skill and AgentOrchestrator tests. Local HTTPS fixtures cover
scope, XML, chunked/oversized bodies, conditional mutations, partial failure,
TLS trust, cancellation and staged-file lifetime; they do not prove live-provider
compatibility.

Before promotion, use user-owned test folders on Nutstore and a compatible
NAS/private cloud. Check valid-certificate HTTPS, LAN opt-in/denial, strong
ETag compatibility, read-only Skill gating, mutation switches, SAF import/export
byte equality, expired IDs, connection-change revocation and interrupted writes.
Exercise the configuration page in English/Chinese, at 320 dp and 200% font
scale, with keyboard and file-picker return. Never use real user files as
mutation fixtures, put passwords in command arguments, or clear app data.
Real-service/device acceptance remains pending until that evidence is recorded.

### Termux acceptance

Use matching-signed base and `extensions\termux\build\outputs\apk\debug\termux-debug.apk`
APKs, updating existing packages with `adb install -r`. Termux is installed
separately from its official channels; do not uninstall an existing Termux to
change its source. Follow Tools > Extensions > Termux > Configure.
The connector uses RUN_COMMAND callbacks (Termux 0.109+) and per-command log
control (0.118+); use a current compatible official Termux build.

Verify permission denial/revocation, initial stopped-package setup, callback
delivery with the host foreground, no App switch during background execution,
automatic execution without native/voice confirmation, normal/nonzero exit,
large stdout/stderr, timeout, Stop, process death, reconnect and retained task
inspection. Verify connected, enabled Termux works for foreground conversations,
Scheduled Agents and both Subagent roles with no separate background switch.
Check upgrades preserve provider/Tool selections. Skill readiness follows each
registry; permission/provider/
individual Tool revocation blocks subsequent calls, including stale registries
after re-enabling, without claiming to stop submitted work.
Mi Home and AgentLink must remain excluded from scheduled/subagent registries.
Use matching base and Termux extension APKs.
JVM and Linux tests do not establish real-device cross-App or
OEM background behavior. No connected Android device means that acceptance is
blocked, not passed.

For an opt-in connection diagnostic, build
`:extensions:termux:assembleDebug :extensions:termux:assembleDebugAndroidTest`,
update the matching-signed extension and its test APK with `adb install -r`,
and run:

```powershell
adb -s <device-id> shell am instrument -w `
  -e class com.example.mochi_termux.TermuxConnectionDiagnosticTest `
  -e mochiTermuxDiagnostic true `
  com.example.mochi_pet.extension.termux.test/androidx.test.runner.AndroidJUnitRunner
adb -s <device-id> logcat -d -s MochiTermuxCheck
```

This checks only a fixed utility list and installs/verifies the bundled helper.
It requires existing Termux command permission and external-access setup.
Only allowlisted availability markers are logged, never user files, raw
command errors, credentials, or model requests. Without explicit opt-in it is
skipped. Shell assets must retain LF line endings in Windows-built APKs;
the formatting gate rejects CR bytes before delivery.

To verify automatic execution across all three real Binder contexts, build
`:app:assembleDebug :app:assembleDebugAndroidTest`, update the matching-signed
base and test APKs in place, and run:

```powershell
adb -s <device-id> shell am instrument -w `
  -e class com.example.mochi_pet.platform.extensions.TermuxAutomaticExecutionTest `
  -e mochiTermuxExecutionDiagnostic true `
  com.example.mochi_pet.test/androidx.test.runner.AndroidJUnitRunner
```

The provider must already be connected and enabled; this diagnostic never
changes provider or Tool settings. It submits one fixed `printf` command per
foreground/scheduled/subagent registry, reads the callback-backed result, and
forgets only its own completed task records. It does not call a model or read
user files. This proves the real execution adapters, not voice recognition,
schedule timing, or LLM delegation.

## Engineering expectations

- Follow the harness loop in [`AGENTS.md`](../AGENTS.md).
- Keep Compose, ViewModel, repository, and platform boundaries aligned with
  `architecture/APP_ARCHITECTURE.md`.
- Add Room migrations, schema snapshots, and migration coverage together.
- Use fake clocks, fake providers, in-memory Room, and local mock servers for
  deterministic tests.
- Validate wake word, recognition, TTS, audio focus, notifications, alarms,
  media buttons, process death, and OEM behavior on a real device.
- Never commit credentials, local SDK paths, APKs, build output, or captured
  private user data.

## Documentation changes

Put user onboarding in the root README, development instructions here, concise
product and delivery documents in `docs/`, and detailed architecture contracts
in `architecture/`. Link to an authoritative definition instead of copying it
into another document.
