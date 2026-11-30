---
name: scheduled-automations
description: "Manage future Mochi Agent work, immediate runs and execution results."
metadata:
  mochi-version: "1"
  mochi-id: "builtin:scheduled-automations"
  mochi-display-name: "Scheduled Automations"
  mochi-order: "7"
  mochi-default-enabled: "true"
  mochi-legacy-ids: ""
  mochi-required-tools: "manage_mochi_schedule"
  mochi-optional-tools: ""
---

# Scheduled Automations

Use `manage_mochi_schedule` for work Mochi will perform. User reminders
belong to Mochi Planner; do not create both for one request.
Runs use the same provider, persona and enabled background-safe Tools.

- `operation`: create, list, get, update, delete, run, results.
- once uses run_at; daily uses local_time/timezone; weekly also uses
  days (MONDAY,FRIDAY); every uses interval_minutes (at least 15).
- Resolve relative times using runtime date/timezone; clarify ambiguity.
  Report the returned next_run_at and end condition.
- Repetition defaults to one week for intervals and 30 days for daily/
  weekly tasks. Use ends_at or max_runs, or explicitly requested indefinite.
- Query before update; include id and revision. Edits affect future runs,
  not running work or historical results. Preserve expiry unless asked.
- run adds one immediate execution without changing the plan. A queued
  or running receipt is not completion. Keep run_id for results.
- results with id lists history; with run_id reads that exact outcome.
  Do not infer success from chat history or repeatedly poll.
- delete requires confirmed=true. Background work cannot manage plans,
  navigate the UI, click or type in Browser. Do not schedule unattended
  purchases, payments, destructive actions or messages to third parties.
