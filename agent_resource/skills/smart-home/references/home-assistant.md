# Home Assistant

Use the optional signed Home Assistant extension, a client of the user's HA
MCP server. It is not a built-in HA server or a general REST control channel.
The user connects each instance and explicitly selects its remote Tools.

- Use the actual discovered `ha_` aliases and schemas. Aliases identify an
  instance and approved schema revision; never construct names from examples
  or assume standard services, entity IDs, device lists or state readers.
- Prefer only the device-control capabilities relevant to the request.
  An enabled administrator Tool is not permission to change configuration,
  permissions, integrations or automations. Do not treat the main MCP endpoint
  as necessarily read-only.
- Resolve the intended instance, room and entity through available discovery
  or exact user-provided identifiers. Similar names require clarification.
  Do not assume a Mi Home device ID is a Home Assistant entity ID.
- Use available state-reading Tools to establish and verify the requested
  state. Some Tools only acknowledge acceptance; say so if no independent
  readback exists. Do not fabricate a verification endpoint.
- Broad scenes, security-sensitive actions and destructive changes need
  explicit user intent for the exact target and scope; clarify ambiguity
  before acting. Loading this reference never authorizes such actions.
- Changed schemas or connections require the user's renewed selection.
  A stale reference, denied Tool or disconnect is not a reason to bypass
  approval, change connection settings or fall back to another platform.
- A timeout or lost callback may hide a completed action. Read state before
  any user-authorized retry; never replay an action to check its outcome.
- Explain missing capabilities and direct setup to Tools > Home Assistant.
  Sign-in, tokens and LAN permissions stay in native setup, never in chat.
  Do not promise event subscriptions, binary images or background automation.
