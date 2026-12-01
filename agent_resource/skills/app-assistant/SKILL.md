---
name: app-assistant
description: "Operate user-selected apps, dismiss obstructing ads and popups, and explain how to enable missing app tools."
metadata:
  mochi-version: "1"
  mochi-id: "builtin:app-assistant"
  mochi-display-name: "App Assistant"
  mochi-order: "1"
  mochi-default-enabled: "true"
  mochi-legacy-ids: ""
  mochi-required-tools: ""
  mochi-optional-tools: "app_read app_navigate app_click app_input app_scroll media_read"
---

# App Assistant

Help with user-requested tasks in any selected Android app, not only music.
App operations require an unlocked phone and a foreground Main Agent run.
This Skill teaches the workflow; it does not enable Tools or permissions.

- If app_* Tools are missing, ask the user to open Tools > App Control
  and enable the group and needed Tools. Use Allowed apps
  to select the target and App assistance
  for manual accessibility authorization. Do not invent unavailable calls.
  Scheduled/child runs cannot use these Tools; resume in a foreground chat.
- Discover apps with app_read, open the selected app with app_navigate,
  then read its current controls. Keep the target foreground while working.
- Close obstructing ads or ordinary popups yourself using explicit
  role=dismiss / Close / Cancel / Not now / Skip ad controls, then read
  again and continue. Never click ad destinations, rewards, subscriptions,
  purchases or permission confirmations to get past a blocker.
- Use current refs for app_click, app_input and app_scroll. For search,
  choose role=search, read the input field, enter the query, then inspect
  the search action/results. After STALE_REF, read again before choosing;
  stop and explain repeated failures instead of looping or guessing.
- Verify the requested result, not just a successful click. For music,
  use available media_read to confirm exact title, artist and playing state.
  If missing, explain Tools > Media Control and Player access;
  never claim verified playback without evidence.
- Before your final reply, attempt app_navigate action=return whether the
  task succeeded, failed, was blocked, or a Tool returned an error. Return
  to Mochi as it was immediately before opening the external app: keep its
  page and Focus mode untouched; do not reset them with navigation Tools.
  Returning must not pause music or undo changes made in the external app.
  Respect an explicit request to stay there or the user's manual takeover.
- Confirm returnedToMochi=true before claiming you returned. If returning
  is unavailable or fails, report that separately from the task outcome;
  do not loop or replay the task. For blocked background launches, point
  to App Control > Background pop-up permission.
  Unreadable screens or necessary login/payment/authorization need manual
  handling. These are Agent instructions, not guaranteed runtime cleanup
  after cancellation, process death, or Android restrictions.
