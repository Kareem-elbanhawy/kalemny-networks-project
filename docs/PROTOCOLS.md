# Messaging protocols

Both modes provide actual chat exchange. HTTP is not counted merely for loading HTML.
JSON is a representation, not a third transport. This application implements two
documented messaging modes: HTTP request/response with long polling, and a custom
command/event protocol over WebSocket. Both run over TCP.

## Common identity and domain rules

- Register: `POST /api/register` with `username`, `displayName`, `password`.
- Login: `POST /api/login` with `username`, `password`.
- Both return a public user profile and an HttpOnly, SameSite=Strict session cookie.
- Sessions expire after 24 hours or logout; restart requires login again.
- `GET /api/me`, `GET /api/users` require authentication.
- `POST /api/conversations`: `{ "group": false, "memberIds": [2] }` for a private chat.
- For a group, use `group: true` and a `title` of 1–60 characters.
- The creator is automatically included. Nonexistent users and invalid group sizes fail.
- A private conversation for the same pair is reused, rather than duplicated.
- All send/receipt operations verify membership; clients cannot set their sender identity.
- Text: nonblank, at most 4,000 Java UTF-16 code units. Unicode is preserved.
- Client message IDs: 8–80 ASCII letters/digits/underscores/hyphens. The UI uses 128 random bits.
- The pair `(senderId, clientMessageId)` is unique. Reusing it with changed text/chat is a 409 error.

## HTTP messaging

Send `POST /api/messages`:

```json
{"conversationId":1,"clientMessageId":"3a56f28c15d34279bff0d3cab0146bd6","body":"Hello"}
```

Successful response: 200 with the saved message object (`id`, `conversationId`,
`senderId`, `clientMessageId`, `body`, `sentAt`). This response acknowledges durable
acceptance, not recipient delivery. Retry the same request after an ambiguous failure.

Receive `GET /api/events?after=0&waitSeconds=20`:

```json
{"type":"EVENTS","events":[{"sequence":42,"data":{"type":"MESSAGE","message":{"id":7,"conversationId":1,"senderId":2,"clientMessageId":"example-id","body":"Hello","sentAt":"2026-12-04T12:00:00Z"}}}]}
```

- Returns at most 250 events, ordered by sequence. Holds an empty request up to 20 seconds.
- Immediately issue another request after each response. With 250 events, drain the next batch.
- The cursor is the last successfully processed event's sequence, **not a message ID**.
- IDs are global, but results contain only the authenticated user's events; gaps are normal.
- Errors use HTTP 400/401/403/404/409 and `{ "error": "explanation" }`.
- Presence is independent of long polling: `POST /api/presence` with `clientId`
  (8-80 ASCII letters/digits/underscores/hyphens) every 2 seconds. The server keys
  a 7-second lease by session and tab ID, so two devices using one account count
  separately. Polling server-side does not falsely keep a disconnected client alive.

## WebSocket messaging

Open `/ws/chat` on the same origin. The handshake carries the session cookie.
Frames are UTF-8 JSON objects; maximum inbound text frame size is 32 KiB.

| Client frame | Server behavior |
| --- | --- |
| `{"type":"SYNC","after":0}` | Enable delivery and replay events after the cursor |
| `{"type":"SEND","conversationId":1,"clientMessageId":"unique-id","body":"Hello"}` | Save atomically; respond `ACK` with `message` |
| `{"type":"RECEIVED","messageId":7}` | Record a recipient receipt idempotently |
| `{"type":"PING"}` | Respond `{"type":"PONG"}` |

- Outgoing event batches have the same `EVENTS` shape as HTTP.
- After the initial replay drains below one full batch, `SYNCED` with `after` confirms
  completion. A replay of exactly 250 events requires a further empty query before
  this frame. The client never guesses completion using a timer.
- Errors: `ERROR` frame with `status`, `error` and, when known, `clientMessageId`.
- Malformed JSON produces an error without disrupting other clients.
- A revoked/expired session closes its connection. A failed socket is removed individually.
- Writes and the cursor on each socket are protected by its own lock.
- Browser heartbeat: PING every 10 seconds; close and reconnect after 35 seconds without PONG.
- Additionally, server **WebSocket control** Ping every 2 seconds requires control Pong
  within 8 seconds. Browsers answer automatically; the server expires a silent connection
  independently of OS TCP timeouts. These control frames differ from the JSON PING/PONG.
- Live metrics include activeConnections = webSocketConnections + httpActiveConnections;
  studio refreshes every 2 seconds. A just-switched HTTP lease may linger up to 7 seconds.
- Reconnect delay: exponential from 1 second to at most 10 seconds, with up to 250 ms
  jitter within the cap. Successful synchronization/heartbeat resets the attempt count.
  SYNC uses the last event the browser actually processed.
- All pending requests have a 25-second timeout. Protocol/session changes cancel old
  requests; generation checks prevent late responses from altering another session.
- Scheduled delivery uses eight workers, with at most one scheduled flush per socket.
  Tomcat blocking sends have a five-second timeout; the repository is never locked
  while a socket is written. A slow peer therefore cannot occupy the shared scheduler.
- A newly loaded page rebuilds its state from cursor 0. It does not keep a cursor without its history.
- The current browser sends receipts through the shared HTTP receipt endpoint even in
  WebSocket mode, to get an explicit success response; the WebSocket RECEIVED command is also supported.

## Events and delivery states

- `CONVERSATION`: a conversation with its member profiles; created before any messages.
- `MESSAGE`: one durable message; deduplicate browser rendering by its server message ID.
- `DELIVERED`: `messageId` and recipient `userId`, visible to the original sender only.
- `POST /api/receipts` accepts `{ "messageId": 7 }`; duplicate receipts have no additional effect.
- The browser stores unsent messages in localStorage before clearing the composer.
- `Queued`: waiting for server acceptance. `Saved`: committed on the server.
- `Delivered`: at least one recipient processed the message, with a recipient count for groups.
- Receipt state is not a read receipt and does not prove the human saw the message.

## Ordering, persistence and recovery

`ChatRepository` serializes mutations. `TransactionTemplate` commits message + all
recipient events together before releasing the repository lock. Event queries acquire
the same lock. This prevents a client advancing past an event that is not yet committed.
Receipts and group creation also use transactions. A reconnect replays the durable log.
Transport delivery may repeat; server insertion and browser rendering are idempotent.
This is not a claim of exactly-once network delivery.

The database is a local H2 file with WRITE_DELAY=0 so acknowledged commits are not
left in H2's default delayed-write buffer. Browser outboxes survive reloads on the same origin.
Server IP/port changes create a different browser origin: queued messages on the old
origin must be sent there first. Back up data only while the server is stopped; avoid
running a live database through competing OneDrive copies.
