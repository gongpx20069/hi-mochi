# Mochi Lab (工坊)

**Design proposal, not shipped.** A Mini App (小应用) is an interactive page
created and revised through conversation. Unlike a transient [Companion
card](../architecture/CARD_PRESENTATION.md), it can run offline and remember
user entries. Examples include a water tracker, a game and a price dashboard.

## Navigation and interaction

- Use **Lab / Channels / Mochi / Skills / Tools**. Move Planner beside Browse
  in the Chat and Companion header. Preserve voice navigation, the existing
  Planner screens and the originating mode and draft on return.
- Open the last Mini App directly. When empty, show Mochi and a few example
  requests, not a template picker or management page.
- A collapsible left rail shows app icons. Tap to switch, scroll vertically
  to browse and long-press to drag and persist the order. Keep `+` fixed at
  the bottom. Page gestures stay inside the app. Remember rail visibility.
- `+` opens a text/voice sheet for creation. The Mochi face opens the same
  sheet for changes to the current app. Chat and Companion can also initiate
  either flow. No separate editor, registration form or manual publish step.
- Native controls own full screen, rename, icon, rollback and confirmed
  deletion. Renaming or reordering never changes the app ID.

## Creation and updates

Reuse the Main Agent and add one `miniapp` Skill. Plan no new Agent or Tool.
Use `list_files`, `read_file` and versioned `write_file` edits. Extend
`navigate_mochi_ui` with `show_miniapp` and `miniapp_id` for foreground use.
Navigation opens a validated revision; it never executes an arbitrary path.

```text
Workspace/miniapp/<stable-id>/
  index.html       required; inline CSS and JS suffice for simple apps
  app.json         optional title and icon metadata
  style.css        optional
  main.js          optional
  assets/          bundled local resources
  data/            Agent-refreshed data, separate from user entries
```

Today `write_file` needs an existing directory and does not accept standalone
CSS or JS. The host should provision app directories and scope extra file
types and writes to the authorized app draft. Do not expand general file
permissions. Stage related changes together, validate local references and
preview the result before atomically activating a revision. On failure keep
the last working version and show the error. Never activate a partial write.

Protect `Workspace/miniapp` from automatic expiry, cache or chat cleanup and
ordinary file-tool deletion or overwrite. Keep app order, active revision
and per-app user state in private native storage. Refreshes and code rollback
must preserve entries. Only confirmed deletion in Lab removes an app and its
data; stop its linked updates first.

## Runtime and cost

Run only the visible app in an isolated WebView. Destroy it on close or
switch. Treat generated code as untrusted: no direct network, arbitrary file
access, Android APIs, cross-app data or Agent Tool calls. Keep `present_card`
script-free. Expose a small, bounded SDK scoped by the host to the active app:

```js
await mochi.storage.set("water", 1250)
const water = await mochi.storage.get("water")
const prices = await mochi.data.read("prices.json")
mochi.theme.current()
mochi.onDataChanged(refresh)
```

Opening, sorting, filtering and recording entries need no model calls.
Use authorized schedules and `follow_up` for external updates without a live
WebView. Refresh only changed data, notify the visible app and show the last
successful refresh separately from any subsequent failure.

## First implementation checkpoint

Create a water tracker by voice, log a drink offline, switch apps, restart
Mochi and change the layout through conversation. Verify the entry survives
cleanup, a failed edit and rollback. Verify another app cannot read it.
Then exercise a multi-file dashboard with a scheduled refresh while closed.

Evaluate Android home-screen shortcuts and import/export after this flow.
Cloud sync, public sharing, collaboration and a marketplace are out of scope
for the first version.
