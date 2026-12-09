# Feishu resources

`descriptions.en.json` covers Mochi's five allowed document Tools.
Source: [official hosted MCP contract](https://open.feishu.cn/document/mcp_open_tools/developers-call-remote-mcp-server),
reviewed 2026-12-08. The published contract describes user-only document search,
embedded-content limits, wiki pagination and unsupported URL-anchor edit locators.

User lookup, file download and comment Tools in the public catalog are outside
Mochi's allowlist. Documentation alone neither enables them nor establishes
native binary handling.

No authenticated parameter schemas were captured. Never infer them from examples;
follow the shared [resource maintenance rules](../../../docs/DEVELOPMENT.md#bundled-agent-resources).
