# unimx ServerLink protocol v1

This document is normative for both the Bridge and Receiver.

## Transport

- TLS 1.3 is preferred; TLS 1.2 is the minimum.
- The Bridge performs normal certificate-chain and hostname/IP-SAN validation.
- It additionally pins the SHA-256 digest of the receiver leaf certificate's
  DER-encoded SubjectPublicKeyInfo (SPKI), represented as `sha256/<base64>`.
- Disabling trust or hostname validation is forbidden.
- Each TCP connection carries one request frame and one ACK frame, then closes.
- A frame is a signed 32-bit, four-byte, big-endian payload length followed by
  that many UTF-8 JSON bytes.
- Both peers reject negative lengths and frames larger than the configured
  `maxFrameBytes` (default 2 MiB).

## Snapshot

`protocolVersion`, `type`, `serverId`, `snapshotId`, `timestamp`, `nonce`,
`players`, and `signature` are required. Unknown fields must be ignored in v1.
`timestamp` is Unix epoch seconds. `snapshotId` is a UUID. `nonce` is 128 bits
from `SecureRandom`, base64 encoded.

All counters are non-negative JSON integers stored as signed 64-bit integers.
`distanceCentimeters` follows Minecraft's custom distance-stat unit. It is not
blocks or meters. The Bridge sums the vanilla walk, crouch, sprint,
walk-on-water, fall, climb, fly, walk-under-water, minecart, boat, pig, horse,
aviate, swim, and strider distance counters.

`players` contains only players online when the Minecraft main thread creates
the snapshot. It is not a complete list of every player known to the server.
The Receiver must retain stored rows for absent/offline players; absence from a
snapshot is never a deletion signal.

`blockItemUses` is the sum of Minecraft `ITEM_USED` counters for items that are
blocks. It measures block-item use, not confirmed successful block placement.

### HMAC input

The signing input is the compact UTF-8 JSON serialization of the snapshot with
the `signature` member absent, in this exact top-level order:

```text
protocolVersion,type,serverId,snapshotId,timestamp,nonce,players
```

Each player is serialized in `uuid,name,stats` order. Stats are serialized in:

```text
playTimeTicks,deaths,mobKills,playerKills,blocksMined,blockItemUses,distanceCentimeters
```

Strings use JSON escaping, numbers use base-10 integer notation, and no
insignificant whitespace is emitted. The signature is:

```text
base64(HMAC-SHA256(per-server-secret, signing-input))
```

The Receiver must compare decoded MAC bytes in constant time. Protocol v2
should adopt an explicit canonical-JSON standard if arbitrary extension fields
need to be signed.

## ACK

ACK is also length-prefixed JSON:

```json
{
  "protocolVersion": 1,
  "type": "ack",
  "snapshotId": "018f0000-0000-7000-8000-000000000001",
  "status": "accepted",
  "message": ""
}
```

| Status | Retry current snapshot |
| --- | --- |
| `accepted` | no |
| `duplicate` | no |
| `stale` | no |
| `unauthorized` | no; alert operator |
| `invalid_payload` | no; alert operator |
| `server_error` | yes |

Transport failures, timeouts, malformed ACKs, a mismatched `snapshotId`, and an
ACK with an unsupported version are retryable. Retries wait 5, 15, 30, then 60
seconds. Only the newest completed snapshot is retained.

## Receiver validation order

1. Enforce connection/read deadline and frame limit.
2. Parse strict UTF-8 JSON and enforce required fields/types/bounds.
3. Resolve `serverId` and verify HMAC before returning detailed errors.
4. Reject timestamps outside ±300 seconds.
5. Atomically claim `(serverId, snapshotId)` and nonce.
6. In one transaction, upsert included players by `(serverId, playerUuid)` only
   when the incoming snapshot timestamp is newer than the stored timestamp.
   Never delete or reset players omitted because they were offline.
7. Commit before returning `accepted`.

The Receiver should retain replay identifiers for longer than the accepted
timestamp window and rate-limit authentication failures.
