# Tencent Docs resources

Keep discovery summaries in `descriptions.en.json` and schema annotations in
each Tool's `annotations.en.json`, bound to its exact captured schema hash.
Neither filenames nor a provider release announcement prove schema freshness.
Never update a fingerprint without capturing and reviewing the matching source.

The [official MCP setup entry](https://docs.qq.com/open/auth/mcp.html) was checked
2026-12-08; it redirects to a client-rendered setup page, not a public versioned
`tools/list` snapshot. The existing captured annotations are retained, not
claimed to match every current authenticated account. Changed schemas miss the
bundled map and use the shared preparation cache.

Use the authorized diagnostic in [Development](../../../docs/DEVELOPMENT.md#bundled-agent-resources)
to capture public Tool schemas and cached annotations. Do not copy tokens,
account data or document contents into resources. Allowlist changes need a
catalog-version update and must preserve individual switches; translating
descriptions alone must not change authorization.
