# CapriLab network flow

## Payload

- Identifier: `capri:action`
- Direction: client to server
- Codec: VarInt
- Action `0`: status request
- Action `1`: local test action

No arbitrary command string or player-supplied command is deserialized.

## Registration

The common initializer registers the C2S payload codec. On `SERVER_STARTING`, CapriLab registers a global receiver for the logical server. This supports both a dedicated local server and the integrated server inside a single-player client.

## Server-side decisions

All world changes occur in the server receiver. Before handling an action, the server verifies that it is a local lab instance:

- Integrated server: single-player, not shared to LAN, exactly one connected player.
- Dedicated server: `server-ip` must explicitly be `127.0.0.1`, `localhost`, or `::1`.

Then the selected mode applies:

- `secure`: operator check is required for the test action.
- `unsafe_local`: the operator check is intentionally omitted to demonstrate why trusting client requests is dangerous. The local-only guard remains mandatory.

A regular Minecraft server that does not run CapriLab has no receiver for this payload.
