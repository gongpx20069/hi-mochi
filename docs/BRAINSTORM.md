# Mochi product ideas

These are deferred ideas, not shipped features or a commitment to implement
them next. Current requirements belong in [PRD](PRD.md); implemented capabilities
and verification boundaries belong in [Implementation status](IMPLEMENTATION_STATUS.md).

## Voice and background reliability

Make everyday use dependable before adding more integrations.

- Exercise wake, recognition, synthesis and interruption after long idle
  periods, screen locking, network changes and Android process recreation.
- Explain whether a scheduled run is queued, missed, interrupted or finished.
  Define recovery policies explicitly; never blindly replay a task that may
  already have changed a file or a remote system.
- Measure wake-to-listening latency, recognition-to-first-response latency,
  overnight battery use and missed-run rates on representative devices.
- Keep Android permission and battery-setting guidance actionable without
  promising exemption from OEM background restrictions.

## Headset assistant follow-ups

Consider screen-off operation only after verifying microphone authorization,
private routing and locked-device safeguards. Do not infer physical gestures
from track controls or claim them to simulate custom bindings.

## Ready-to-use scenario templates

Build on existing Scheduled Agents and Skills rather than another executor.

- Morning briefing: weather, today's agenda and important unfinished todos.
- Evening review: completed work, remaining items and tomorrow's plan.
- Weekly research: gather sources, summarize findings and write to an
  explicitly selected Notion or Tencent Docs destination.
- Ask for only the time, topics and destination needed by the template.
- Show dependencies and the resulting editable instruction before enabling it.
- Distinguish informational output from actions that modify external data.
- Installing a template must not enable Providers, Tools or permissions.

## Memory management and local backup

Evidence-backed event organization remains a deferred idea, not part of the
[current memory architecture](architecture/MEMORY_DESIGN.md).
Local backup is also deferred:

- Offer versioned local export/import for persona, conversation and planner
  data with preview and explicit merge/replace behavior.
- Exclude API keys, extension sessions, camera images and command output by
  default. Provider sharing remains a separate, explicit flow.
- Test restoration to a fresh installation and recovery from interrupted
  imports. Define schema migration and secret reconfiguration requirements.

## Channel extensions

The current owner-bound messaging implementation is specified in
[Channels](architecture/CHANNELS.md). Group conversations, an optional always-on
gateway, and durable execution snapshots that survive process death remain
deferred. Do not resume interrupted side effects by replaying a prompt.

## Prioritization

Favor repeatable daily usefulness and reliability over the number of optional
extensions. Validate a small set of complete user journeys before expanding
platform coverage. Track future work in GitHub Issues. Promote an idea into the
PRD and interaction contract only after its scope and measurable acceptance
conditions are agreed; describe it in implementation status only when implemented.
