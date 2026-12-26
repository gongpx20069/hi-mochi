# Mochi Lab (工坊)

A Mini App (小应用) is an interactive page
created and revised through conversation. Unlike a transient [Companion
card](CARD_PRESENTATION.md), it can run offline and remember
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
- `+` creates an app; **More > Edit with Mochi** edits the current one. Both
  use Chat's composer with up to five lines and a right-hand send button.
  Hold to dictate, release to transcribe or slide out to cancel.
  Full screen is a direct header action. Chat and Companion can also initiate
  either flow. No separate editor, registration form or manual publish step.
- Native controls own full screen, rename, icon, rollback and confirmed
  deletion. Renaming or reordering never changes the app ID.
  **More > Name and icon** accepts emoji or an image from Android's photo
  picker. Drag and zoom the square crop before saving. Only the cropped
  thumbnail is kept in private installation storage, outside Workspace,
  WebView and model inputs. Updates and rollback preserve it. Switching back
  to emoji or deleting the app removes it.

## Creation and updates

The `miniapp` Skill uses the Main Agent's `list_files`, `read_file` and
versioned `write_file`. A local write must supply a matching `miniapp_id`.
`navigate_mochi_ui(show_miniapp, miniapp_id)` previews edits made in this
turn or selects the installed app. It never opens an arbitrary path.

```text
Workspace/miniapp/<stable-id>/
  index.html       required; inline CSS and JS suffice for simple apps
  app.json         optional title and icon metadata
  style.css        optional
  main.js          optional
  assets/          bundled local resources
  data/            Agent-refreshed data, separate from user entries
```

The host provisions draft directories and permits CSS/JS only here. A bundle
is limited to 128 files, 1 MiB per code file, 256 KiB per data file and 30 MiB
total including local data, not version copies. Lab allows 30 apps, counting
unfinished drafts from the first successful write so users can delete them.
The 300 MiB total counts file bytes in both the workspace and private Lab
storage, including the catalog, current and previous code, pending preview,
state, updates and icons. Replacements count their net change; transient
atomic-write staging is not a second persisted copy. Refuse growth over quota
without evicting apps or entries. The delete dialog estimates the space freed
from both app directories. Keep one previous working revision.
The store checks local references and snapshots the code. Only a
matching successful render activates a preview. Failure keeps the last working
revision; rollback restores code without reverting live data.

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
New authorized schedules and `follow_up` watches can bind to an installation
with `miniapp_id`. The host exposes the latest successful reply as
`mochi.data.read("latest.json")` (`{text}`), even after a later failure.
Only changed results notify the page. Reusing a deleted ID does not reconnect
old updates.
