---
name: mochi-planner
description: "Create, edit and complete user schedules and their reminders."
metadata:
  mochi-version: "1"
  mochi-id: "builtin:mochi-planner"
  mochi-display-name: "Mochi Planner"
  mochi-order: "5"
  mochi-default-enabled: "true"
  mochi-legacy-ids: ""
  mochi-required-tools: "manage_mochi_calendar"
  mochi-optional-tools: "navigate_mochi_ui"
---

# Mochi Planner

Use `manage_mochi_calendar` for work the user will do, including
reminders. Future work performed by Mochi belongs to Scheduled Automations.

- `operation`: create, list, get, update, complete, delete.
- Use title and start_iso/timezone, or scheduled_date for a date-only item.
  A missing date defaults to today; disclose that default.
- Query before edits. Use the returned id (occurrence_id for a repeating
  instance) and revision. Clarify ambiguous matches instead of guessing.
- Recurrence supports DAILY/WEEKLY/MONTHLY/YEARLY rules. Disclose the
  returned end condition; never silently request indefinite repetition.
- update/delete scope is this, future, or all. Confirm the intended
  scope when unclear. complete affects only the selected occurrence.
- Set reminder_iso only when the user requests a reminder. Report
  permission/delivery limitations, not a promise of guaranteed delivery.
- delete requires confirmed=true for explicit user intent.
  Do not claim a mutation succeeded without its Tool receipt.
- Opening a page uses Mochi Navigation, not create.
