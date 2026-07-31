# unimx ServerLink protocol v2

This document is normative for the persistent Gateway session. Protocol v1
remains normative for short-lived statistics uploads.

## Transport and session

- The Bridge initiates a persistent TLS/TCP connection to the Gateway.
- TLS 1.3 is preferred and TLS 1.2 is the minimum. Normal PKIX trust and
  hostname/IP SAN validation are mandatory, followed by the configured leaf
  certificate SPKI SHA-256 pin.
- Frames use a four-byte unsigned-range, big-endian length followed by UTF-8
  JSON. Both peers enforce the configured maximum before allocating the body.
- The Bridge sends a signed `session.hello`; the Gateway answers with a signed
  `session.ready`. Application messages are sent only after `session.ready`.
- Either side may send `ping`; the peer answers `pong`. The Bridge sends a ping
  every 30 seconds and reconnects after three intervals without a valid frame.
- Reconnect delay is 1, 2, 5, 10, 30, then 60 seconds with ±20% jitter.

## Common envelope

Every v2 frame, including ACK, ping, pong and session messages, uses:

```json
{
  "protocolVersion": 2,
  "messageId": "018f0000-0000-7000-8000-000000000002",
  "type": "chat.qq_to_minecraft",
  "serverId": "atm10-main",
  "timestamp": 1785391200,
  "expiresAt": 1785391260,
  "payload": {},
  "signature": "base64 HMAC-SHA256"
}
```

The envelope permits exactly these fields. Unix times are integral seconds.
`expiresAt` is inclusive: a message is expired when `expiresAt < now`.
Messages more than 30 seconds in the future are rejected. Chat messages should
use a 60-second lifetime.

Allowed types are:

```text
session.hello
session.ready
ping
pong
chat.qq_to_minecraft
chat.minecraft_to_qq
ack
error
```

No type can execute a Minecraft command. Unknown versions, types and envelope
fields are rejected.

## Canonical HMAC

The HMAC input is the envelope with `signature` absent, encoded as compact
UTF-8 JSON using these rules:

1. Object keys are sorted by Unicode code-point order recursively.
2. Arrays preserve their input order.
3. Strings use JSON escaping without HTML escaping or Unicode normalization.
4. Booleans and null use the JSON literals.
5. Numbers use base-10 plain notation with insignificant trailing zeroes
   removed. Protocol-defined numbers are integers.
6. No insignificant whitespace is emitted.

The signature is:

```text
base64(HMAC-SHA256(per-server-secret, canonical-envelope))
```

Receivers decode base64 and compare MAC bytes in constant time. The checked-in
golden vector is [protocol-v2-golden.json](protocol-v2-golden.json).

## Payloads

`chat.qq_to_minecraft`:

```json
{
  "groupId": "123456",
  "senderId": "42",
  "senderName": "测试者",
  "text": "你好 👋"
}
```

`chat.minecraft_to_qq`:

```json
{
  "playerUuid": "8667ba71-b85a-4004-af54-457a9734eed7",
  "playerName": "Steve",
  "text": "你好"
}
```

`ack` uses its envelope's own `messageId`; the acknowledged ID is in payload:

```json
{
  "messageId": "018f0000-0000-7000-8000-000000000002",
  "status": "accepted",
  "reasonCode": ""
}
```

Statuses are `accepted`, `duplicate`, `expired`, `rejected`, `busy`, and
`server_error`. Only `busy` and `server_error` are retryable, and only before
expiry. A retry keeps the original message ID. Retryable failures are not
retained by the replay guard.

## Delivery and safety

- QQ-to-Minecraft messages must match the configured group ID.
- ACK `accepted` means responsibility transferred to the target thread/queue,
  not that a human viewed the message.
- Recent inbound chat IDs are retained in a bounded replay cache.
- Text is plain text only. CR, LF, NUL and control characters are rejected;
  Minecraft `§` formatting pairs are removed. Component JSON is never parsed.
- The default limits are 200 Unicode code points, 800 UTF-8 bytes, 30 messages
  per minute, a 10-second per-player outbound cooldown, and 100 queued messages
  in each direction.
