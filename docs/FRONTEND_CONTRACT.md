# Frontend boundary

`main.js` creates a `ChatClient` and passes it to `mountChat(client)` in `app.js`.
The renderer never calls fetch or WebSocket and never writes the outgoing queue.
The client never touches the DOM. UI work can use `tools/mock-preview.mjs` instead.

## Client methods

| Method | Behavior |
| --- | --- |
| `getSnapshot()` | Current user, conversations/messages/receipts Maps, unread Map, pending array, active conversation, protocol and connection state |
| `subscribe(listener)` | Listener receives `(snapshot, reason, message)`; returns an unsubscribe function |
| `register(details)`, `login(details)`, `restore()` | Authenticate and start transport; return a Promise |
| `logout()` | Revoke server session and clear visible state; retain that user's unsent disk queue |
| `listUsers()`, `getMetrics()` | Return a Promise with server data |
| `createConversation(details)` | Create a private/group conversation and return it |
| `setActive(id)` | Set viewed conversation and clear its unread count |
| `sendMessage(id, text)` | Validate, durably queue locally, notify UI, attempt delivery; throws if local storage fails |
| `setProtocol('http' or 'websocket')` | Preserve message state, cancel old requests and reconnect |
| `dismissPending(clientMessageId)` | Remove a permanently rejected queued item |
| `offline()`, `reconnectIfNeeded()` | Browser connectivity/visibility lifecycle hooks |

Snapshots are read-only by convention: call methods to change state. Notification
reasons are `login`, `logout`, `expired`, `connection`, `selection`, `change`, `error`.
Map keys are numeric server IDs. No password or session token appears in a snapshot.

The client owns the event cursor and the ordered replay. Changing the protocol keeps
the cursor; reloading the page replays from zero to rebuild its in-memory history.
Outgoing messages persist under `link.outbox.USER_ID` on the current origin. Pending
items retain their random client ID across retries. Network requests and sockets are
tagged with a generation so old callbacks cannot modify a new user's state.

## Independent verification

```sh
node --test src/test/js/chat-client.test.mjs
node tools/mock-preview.mjs
```

The mock's data is visibly labeled and stored only in memory. Its files live outside
the production resources. The normal application's entry point always uses ChatClient.
