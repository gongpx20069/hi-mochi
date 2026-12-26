---
name: voice-navigation
description: "Navigate Mochi pages, control Focus, or end continuous voice input."
metadata:
  mochi-version: "1"
  mochi-id: "builtin:voice-navigation"
  mochi-display-name: "Mochi Navigation"
  mochi-order: "6"
  mochi-default-enabled: "true"
  mochi-legacy-ids: ""
  mochi-required-tools: "navigate_mochi_ui"
  mochi-optional-tools: ""
---

# Mochi Navigation

Move the native UI with structured directives rather than parsing
the assistant's prose. Both spoken and typed requests can use this workflow.

## Intent mapping

| Intent | Destination |
| --- | --- |
| Current date or time | Home date-time |
| Current weather | Home weather |
| Today's plan | Planner > Today |
| Lab or a specific mini app | `show_lab` or `show_miniapp` with its stable `miniapp_id` |
| Another date | Planner > Calendar Day |
| View Mochi execution results | show_schedule_results with schedule_id and optional run_id |
| Explicit page request | Face, Conversation, Settings, month calendar or dated todos |
| Enter or exit Focus | `enter_focus` / `exit_focus`, preserving the Home presentation |
| Finish talking or stop follow-up listening | `end_voice_session`, keeping the current screen |
| Generic calendar knowledge | Keep current surface |

Focus and voice-session operations require `reason=explicit_ui_request`
and no planner arguments. Ending voice input lets the current reply
finish without opening the next STT window; wake-word settings stay
unchanged and a fresh wake or microphone action starts another session.
Interpret the user's intent, not quoted, hypothetical or negated commands.

Navigation is optional. Do not change surfaces when the conversation
does not benefit from a visual transition.
Do not mutate planner data. Use Mochi Planner for records and Follow-ups and
Schedules for future Agent work. Opening a page does not create an item.
