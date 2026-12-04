# Track & Tap LAN protocol, version 1

Both the Kotlin Multiplatform app and the updated Swift app implement this protocol. The original, unchanged MultipeerConnectivity app cannot join these LAN sessions.

## Transport and discovery

- A foreground host listens on TCP port **47652**. Tests may choose another port.
- Bonjour/DNS-SD service: **`_tracktap._tcp.local.`**. Android uses NSD; Apple uses Bonjour; desktop uses JmDNS. Discovery is a convenience: manual IPv4/hostname and port entry connects directly.
- Put all devices on the same reachable Wi-Fi/LAN. Guest/client isolation can block connections even on the same Wi-Fi name. The host stays open during play.
- Each frame is one UTF-8 JSON object followed by LF (`0x0a`), with a maximum of **16,384 bytes before LF**. Receivers handle partial frames and multiple frames in one TCP read. Senders serialize writes per connection.
- This protocol is intended for a trusted local game. It has no account service, Internet relay, TLS, or host migration.

## Envelope

All messages carry `version: 1` and a string `type`. Unused optional fields may be omitted. Unknown JSON fields are ignored to permit compatible extensions. Unsupported versions and malformed/oversized frames terminate the connection.

### Guest hello

The first frame identifies a client. IDs are nonblank strings of at most 128 characters, unique among currently connected clients. Names are nonblank and at most 64 UTF-16 code units. A guest must complete the handshake promptly; the Kotlin host permits eight seconds and the Swift host ten.

```json
{"version":1,"type":"hello","clientId":"4a50a8c1","name":"Android phone"}
```

The host assigns the first free seat. A host is a controller and does not reserve a seat; up to four guests may join. A full game or duplicate active ID produces an error and closes that incoming connection. Rejoining releases/reassigns a seat explicitly; there is no persistent player identity across app sessions.

### Host snapshot

Each accepted hello, life change, assignment, start, reset, or departure causes the host to publish a full snapshot. The envelope `playerIndex` is individualized for its recipient; seat indices are zero-based.

```json
{"version":1,"type":"snapshot","playerIndex":0,"snapshot":{"sessionId":"game-123","revision":2,"totals":[40,40,40,40],"started":true,"peers":[{"id":"4a50a8c1","name":"Android phone","playerIndex":0}]}}
```

`totals` always has four signed 32-bit integers. Negative life is valid. `peers` contains at most four entries with unique IDs and unique seats 0–3. A nonnegative signed 32-bit `revision` increases on state mutations. `sessionId` identifies one hosted session. Guests accept snapshots only over their host connection, validate their own ID/seat, bind to the first session ID, and ignore older revisions. They never apply another guest's state.

### Guest life change

```json
{"version":1,"type":"change","requestId":"tap-123","playerIndex":0,"delta":-1}
```

The host validates connection membership, seat ownership, a nonblank request ID (at most 128 characters), game start, and delta in -100…100 excluding zero. The UI emits +1/-1. The host applies the delta to its current total and increments the revision. Additive operations are processed in order at the host, so concurrent taps do not overwrite one another. Values outside the signed 32-bit range are rejected.

Duplicate `(clientId, requestId)` pairs in the host's most recent 2,048 accepted changes have no further effect. This history survives a life reset and is cleared for a newly hosted session. Clients should generate a fresh request ID for every new tap.

### Errors and liveness

```json
{"version":1,"type":"error","code":"unauthorized","message":"You may change only your assigned seat."}
{"version":1,"type":"ping"}
{"version":1,"type":"pong"}
```

An `error` contains a machine-readable code and a displayable message. Errors during join are fatal; invalid gameplay requests are rejected without changing state. A receiver replies to `ping` with `pong`. Kotlin sessions send ping every five seconds and consider a silent peer disconnected after 25 seconds. Apple sessions also monitor connection liveness. TCP close/host loss returns guests to a disconnected state and disables life changes.

Start, reset and seat assignment are host-local actions, conveyed to guests through snapshots. Guests cannot invoke them over the wire. Reset restores four totals to 40, increments revision, retains the connected players and request history, and returns everyone to the lobby. A late join receives the current totals and started flag immediately.

## Verification

`HostGameTest` covers game rules and deduplication. `ProtocolTest` covers portable JSON, version/frame limits and invalid snapshots. `NetworkIntegrationTest` uses real loopback TCP sockets to test concurrent portable clients, a full lobby, duplicate/unauthorized requests, late joining, malformed frames, disconnects and Kotlin host/guest convergence. Cross-language checks use the Swift connector validation harness described in the README.

Physical iOS/Android devices remain necessary to verify permission prompts, Wi-Fi multicast discovery, background behavior and real device interoperability.
