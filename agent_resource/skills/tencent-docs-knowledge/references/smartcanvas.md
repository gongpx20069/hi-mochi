# Smart Canvas: create with content, then edit

- Prefer `tencent_docs_create_smartcanvas_by_mdx` for a new note.
  Set `title` (at most 36 characters), `content_format="markdown"`
  and `mdx` to the nonempty Markdown body. Do not substitute
  `manage.create_file`: it may create only an empty file.
  Keep the returned file ID/link; never create a copy to edit a file.
- Read with `tencent_docs_smartcanvas_read`. Discover multiple pages
  with `smartcanvas.get_top_level_pages`; pass each page ID and
  follow `next_token`. The read returns MDX and real block IDs.
- Write with `tencent_docs_smartcanvas_edit`:
  `INSERT_AFTER` without `id` appends; `INSERT_BEFORE` / `INSERT_AFTER`
  with `id` inserts beside an existing block; `UPDATE` replaces the
  exact block; `DELETE` removes it. UPDATE/DELETE require its real ID.
- Inserts/updates require `content` in Tencent MDX, not the creation
  Tool's Markdown mode. Use simple text/paragraphs or supported
  structures from the read result; do not invent components.
  For example: `<Paragraph>\n    New paragraph\n</Paragraph>`.
  Block components use multiline tags, four-space indentation and
  double-quoted attributes; no expressions, scripts or imports.
- Read back the affected page to confirm the requested text and
  preserved surrounding content.
