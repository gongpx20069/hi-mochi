# Mochi Spaces: persistent interactive pages

**Status: proposal only.** No implementation or release is scheduled.

A Space is a personal dashboard or small app that Mochi creates from a
conversation. Unlike a temporary [Companion card](../architecture/CARD_PRESENTATION.md),
it keeps its data and can be reopened, used offline and revised by asking
Mochi. For example, a water tracker records each tap locally. A price tracker
can refresh on a schedule and notify the user when a price drops.

## UI draft for discussion

- **Entry:** Try a Spaces shortcut beside Browse in Chat and Companion.
  Keep the five bottom destinations. Back restores the originating mode
  and any unsent draft.
- **Library:** Show pinned Spaces first, then recently opened ones. Use
  two columns on phones or one with large text. Each tile shows a title,
  a useful value (such as “1,250 / 2,000 ml”) and freshness, not a live
  WebView. An empty library offers a creation prompt and example requests.
- **Create:** The plus button opens a short text or voice request. Show a
  working preview before saving. Scheduling is a separate opt-in.
- **Use and edit:** Open the page full screen with native Back, title and
  overflow controls. “Ask Mochi” opens a bottom sheet scoped to this Space.
  Preview layout changes before applying or discarding them. Ordinary taps
  such as logging a drink save immediately without an Agent round trip.

Open decisions: shortcut placement, tile density and whether editing should
stay on the page or return to Chat.

## Proposed design

- **Interaction:** Create a Space from Chat or Companion. Reopen it from a
  Spaces list and use “Ask Mochi” to edit that Space without repeating its
  context. Show the last successful refresh and any subsequent failure.
- **Agent:** Reuse the Main Agent with a `spaces` Skill and three deferred
  Tools: `space_manage` for lifecycle, `space_content` for scoped reads and
  edits, and `space_open` for foreground display.
- **Storage:** Keep metadata and the active revision in Room. Separate local
  HTML/CSS/JS and assets from Agent-updated data and user-entered state.
  Validate revisions before switching atomically. Rolling back a layout or
  refreshing data must not erase user entries.
- **Runtime:** Render untrusted pages in an isolated WebView with no network,
  arbitrary file access, Android APIs or direct Tool calls. Expose only a
  bounded state interface scoped to the current Space. Keep `present_card`
  script-free and destroy the Space WebView when closed.
- **Updates and cost:** Reuse authorized schedules and `follow_up` rather than
  keeping pages running. Update only changed data. Opening, filtering and
  logging entries should require no model calls.

Cloud sync, public sharing, collaboration and a template marketplace are
outside the proposed first version.
