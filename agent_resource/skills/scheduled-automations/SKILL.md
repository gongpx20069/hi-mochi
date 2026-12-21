---
name: scheduled-automations
description: "Watch for replies or changes, schedule Agent runs, and check results."
metadata:
  mochi-version: "1"
  mochi-id: "builtin:scheduled-automations"
  mochi-display-name: "Follow-ups and Schedules"
  mochi-order: "7"
  mochi-default-enabled: "true"
  mochi-legacy-ids: ""
  mochi-required-tools: "manage_mochi_schedule follow_up"
  mochi-optional-tools: ""
---

# Follow-ups and Schedules

Choose one trigger. Use Mochi Planner for personal reminders.

- **Condition** — `follow_up` checks without an Agent. For replies, price
  changes or PR merges, bind a supported source and report the expiry.
  Never resend a message to start watching or poll in chat.
- **Time** — `manage_mochi_schedule` runs an Agent once or repeatedly.
  Resolve local time and report the next run and end condition. Read the
  current revision before edits; preserve expiry unless asked.
  Queued is not complete. Check `results` by `run_id`.

Do not automate unattended purchases, payments, destructive actions or
messages to third parties.
