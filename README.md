# Kalemny · A little closer

A real-time messaging project for CSEN 503. Java handles accounts, conversations,
storage, delivery and both messaging protocols. The mobile-friendly frontend is
plain HTML, CSS and JavaScript: no frontend build tools or Internet assets.

**Evaluation V1:** [34-point checklist and oral-defense code map](docs/EVALUATION_V1.md).
Our chosen extras are registration/persistent storage and group chat. The report is
in [docs/Design-Report-Draft.pdf](docs/Design-Report-Draft.pdf); V1 requires it and the
README in the repository, not a printed copy. Complete the real-phone rehearsal
and fill in IDs/repository details before submitting.

Renamed from Link to **Kalemny**. Existing accounts/history and queued messages are
preserved: the legacy Java package, database filename, cookie and storage keys remain
compatible. Use `Start-Kalemny.cmd`; the old launcher forwards to it.

![Desktop chat preview](docs/screenshots/desktop-chat.jpg)

## Start on Windows

Double-click **Start-Kalemny.cmd**, or run:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1
```

Open **http://localhost:8080** on the laptop. Each teammate creates their own account.

- Requires a **JDK 17+** and **Maven 3.6.3+**. Java 8 is insufficient.
- On the original development laptop, `run.ps1` finds the portable JDK in `.tools`
  and the existing Maven cache automatically. `.tools` is not committed to GitHub.
- On teammates' laptops, install a JDK and Maven and set `JAVA_HOME` and `PATH`.
- The first build downloads Maven dependencies. Later runs can work offline once cached.
- Stop with Ctrl+C. Accounts, groups, messages and receipts remain in `data/`.
- Stop an already-running server before rebuilding; Windows locks a running JAR.
- Login sessions are intentionally in memory: sign in again after restarting the server.
- Do not run two servers against the same database file.

Other platforms:

```sh
mvn test
mvn package
java -jar target/kalemny-chat-1.0.0.jar
```

## Connect the four phones

1. Connect the laptop and all phones to the same Wi-Fi or a suitable hotspot.
2. Run `ipconfig`; find the laptop's Wi-Fi IPv4 address.
3. Open `http://LAPTOP-IP:8080` in each phone browser. Do not use `localhost` on a phone.
4. If prompted by Windows Firewall, allow Java on the **private network**.
5. Avoid guest/campus Wi-Fi with client isolation. Test the actual demo network early.
6. Keep the laptop awake and the server terminal running during the demonstration.

No port forwarding or public hosting is needed. The server listens on `0.0.0.0:8080`.
This is a trusted-LAN coursework app using HTTP/WS, **not encrypted Internet messaging**.
Use demo passwords, not passwords reused for personal accounts. TLS, rate limiting,
password reset, account deletion and production administration are outside this version.

## What works

- Registration and login; salted PBKDF2 password hashing; HttpOnly session cookies.
- Separate private conversations and named group chats (up to 20 members).
- Persistent H2 database and history available after logging in from another device.
- HTTP long-poll messaging and WebSocket messaging, switchable in Connection studio.
- Cross-protocol conversations: HTTP users and WebSocket users can message each other.
- Persistent browser outbox, stable client IDs, retry deduplication and server acknowledgments.
- Automatic reconnect, ordered missed-event replay and duplicate-free rendering.
- Recipient delivery acknowledgments. **Delivered means received, not read.**
- Search, groups/unread filters, mobile conversation navigation and keyboard sending.
- Live connection counts, message rate, payload byte rate, stored messages and retries.
- JSON export of a metrics snapshot.

Queued messages live on the sending browser until accepted. Clearing browser storage,
deleting the database, permanent device loss or storage failure is outside the no-loss
guarantee. Normal temporary disconnections and repeated requests are covered.

## Test

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1 -Test
```

The full test command also requires Node.js 22+ (only for tests, not to run Kalemny).
It runs browser-client logic tests followed by Java tests. The client tests use fake
network/storage/timers, so they require no browser installation.

Integration tests start a real HTTP/WebSocket server on a random port and an isolated
in-memory database. They cover login/revocation, idempotent retries, membership checks,
offline replay, four-user groups, simultaneous requests, long polling, mixed protocols,
malformed frames, multi-batch recovery, transaction rollback, lost acknowledgments,
four simultaneous live sockets, exact special-character preservation, group replay,
and disconnected-client expiry within about 10 seconds. No accounts are added to
your normal database. A GitHub Actions workflow runs these checks and restart verification
after the project is pushed; its first GitHub run is still pending.

For human testing use different phones, different browser profiles or an incognito
window. Tabs in one browser profile share the login cookie.

Connection studio refreshes every 2 seconds. HTTP clients send a separate per-tab
presence heartbeat every 2 seconds with a 7-second expiry. WebSocket control Ping/Pong
expires silent sockets after 8 seconds. The laptop's own chat tab counts too. After
switching away from HTTP, its old lease can linger for 7 seconds. Message throughput
is a trailing 10-second average, not an instantaneous burst count.

## Learn the code

Start with `model/Message.java`, then read `service/ChatService.java` and follow a send
into `repository/ChatRepository.java`. Read the transport handlers last.

| Class / folder | Responsibility |
| --- | --- |
| `model/` | Simple objects for users, messages, conversations and delivery events |
| `ChatRepository` | SQL, transactions, membership checks and durable event log |
| `ChatService` | Shared messaging rules used by both transports |
| `AuthService`, `Passwords` | Identity, password verification and login sessions |
| `ApiController` | HTTP endpoints; translates requests into service calls |
| `ChatSocketHandler` | WebSocket frames, per-connection cursors and cleanup |
| `MetricsService` | Runtime counters and rolling 10-second rates |
| `static/main.js` | Connects the client and the interface |
| `static/js/client/chat-client.mjs` | Browser state, protocol selection, retries, outbox and recovery; no DOM access |
| `static/app.js` | Screens, rendering and user interactions; no direct network calls |
| `static/style.css` | Responsive monochrome/sage interface |

OOP choices: composition and constructor injection; one main responsibility per class;
encapsulated repository state; shared service behavior; inheritance only where Spring's
WebSocket handler and filter APIs require it. Model/request objects use public fields to
avoid pages of trivial getters/setters. No Lombok, React, microservices or custom ORM.

For simplicity the single-server repository serializes transactions. This preserves
event commit order and makes retries easy to reason about, at the cost of high-load
scalability. The HTTP long-poll handler occupies one request thread per waiting request.
WebSocket event delivery is checked every 100 ms and also immediately after incoming
WebSocket frames. Eight delivery workers keep a stalled client off the scheduler;
native Tomcat sends have a five-second timeout. A SYNCED frame marks completion of
history replay. Browser retries increase from about one second to a ten-second cap,
with jitter. These choices should be included in the performance discussion.

## Develop the interface without Java

```sh
node tools/mock-preview.mjs
```

Open http://localhost:8083. This developer-only preview uses a fake ChatClient with
sample data and no network calls. The title/connection label explicitly identify it
as a mock. It is not packaged in the Java application and must not be used for the demo.
The UI contract is described in [FRONTEND_CONTRACT.md](docs/FRONTEND_CONTRACT.md).

## Documentation

- [Protocol specification](docs/PROTOCOLS.md)
- [Demo and oral-defense guide](docs/DEMO.md)
- [Team responsibilities and workflow](docs/TEAM_WORKFLOW.md)
- [Benchmark instructions](docs/PERFORMANCE.md)
- [Requirement evidence and release checklist](docs/RELEASE_CHECKLIST.md)
- [Three-page design report draft](docs/Design-Report-Draft.pdf) - add team details and real Wi-Fi findings before submission.

Restart/crash persistence can also be checked with Python's standard library after building:

```sh
python tools/verify_restart.py --java PATH_TO_JDK_BIN_JAVA
```

This launches and terminates only its own test servers against a disposable database.
The default H2 schema disables delayed writes (`WRITE_DELAY=0`) so an accepted message
is committed to disk before its acknowledgment.

## Repository hygiene and attribution

Generated output, databases, portable tools, logs and temporary QA data are ignored.
The project was developed with AI assistance. Team members are responsible for
reviewing, testing and understanding the implementation.

## Team responsibilities

These are primary responsibilities; implementation and review overlap across the team.

| Member | GitHub | Primary responsibilities |
| --- | --- | --- |
| Yassin El Agamy | [yassinelagamy](https://github.com/yassinelagamy) | Domain models, database, message persistence, group rules and duplicate prevention |
| Petro | [petoshicop2-sketch](https://github.com/petoshicop2-sketch) | WebSocket communication, browser networking, offline outbox, reconnect and replay |
| Ahmed | [Ahmed360-coder](https://github.com/Ahmed360-coder) | HTTP messaging, authentication, password hashing, sessions, validation and access security |
| Kareem Elbanhawy | [Kareem-elbanhawy](https://github.com/Kareem-elbanhawy) | Metrics, integration tests, performance measurements, build/CI, deployment and report assembly |

Each member also covers module-specific verification and technical explanations.
The interface is included as shared integration work and is excluded from the
comparison of the four primary responsibility areas.

Repository: [yassinelagamy/kalemny](https://github.com/yassinelagamy/kalemny).
