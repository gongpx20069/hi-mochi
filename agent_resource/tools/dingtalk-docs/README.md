# DingTalk document English descriptions

Maintain `descriptions.en.json` independently of the unified DingTalk Skill.
The [document API reference](https://github.com/aliramw/dingtalk-docs/blob/main/references/api-reference.md)
was reviewed 2026-12-08. It describes a ten-result search limit, ALIDOC Markdown,
document/folder creation and block editing. It is a document MCP reference,
not proof that every schema matches the authenticated Workspace endpoint.

Use the [official Workspace source](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli)
for Workspace integration boundaries. A CLI release is not an authenticated
MCP schema version. Preserve upstream English descriptions, actual discovered
parameters and per-Tool switches. Update this directory when documented semantics
change; new full annotation maps require captured schemas and matching fingerprints.
