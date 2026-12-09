# Kalemny: 34-point evaluation rehearsal

Source: CSEN 503 Grading Rubric V1, supplied December 7, 2026 (four pages).
This maps every scored item to the implementation and the demonstration required.
Automated tests are evidence, not a promise of full marks or a substitute for real phones.
Our two selected extras are **registration/persistent storage** and **group chat**.
Encryption, native clients, UDP and peer-to-peer are alternative extras, not additional requirements.

Local verification on December 7, 2026: 18 Java correctness tests and 14 JavaScript
tests passed; 12 benchmark trials completed; the packaged-app forced-restart check
passed. Browser QA verified old account/history compatibility, exact message text,
two HTTP tabs counted separately then dropping to one after close, stable WebSocket
presence, and the 390 x 844 layout. PDF verified as 3 pages using only 11/12 pt text.

## Before the slot

1. Use the exact laptop, four phones and hotspot intended for grading. Set all phone screen timeouts to at least 10 minutes; keep browsers foregrounded.
2. Run `Start-Kalemny.cmd`. On phones open `http://LAPTOP-WIFI-IP:8080` (not localhost). Check hotspot client isolation and the existing private-network firewall rule. Keep the laptop awake.
3. Each member signs in separately. Open Connection studio on the laptop and select the same transport on all phones for each protocol round. The laptop itself also counts if its chat transport is connected: expect five with four phones plus one laptop.
4. Confirm the live count changes when a phone closes/rejoins. HTTP tab leases expire after 7 seconds; WS control-Pong leases after 8 seconds; the display refreshes every 2 seconds. During a protocol switch the old HTTP lease can remain for 7 seconds, so wait for it to expire before checking the baseline.
5. Prepare the repo URL, README, three-page PDF, charged devices and passwords. A printed PDF is **not required** under V1. Add university IDs and replace draft placeholders before uploading.

## Technical: 14 points

| Item | Points | Exact rehearsal / implementation evidence |
| --- | ---: | --- |
| All clients connect | 1 | Four phones join by URL without code/config edits. Close/reopen one. Confirm count baseline, drop and recovery in Connection studio. |
| Automatic reconnect | 1 | Leave server up. B enters airplane mode; A sends 2-3 messages; disable airplane mode without touching the app. Events must appear automatically. ChatClient online handler, reconnect and cursor replay. |
| Live server metrics | 1 | Keep studio open; connect/close a phone and send a burst. Active connections and messages/s must react without refresh. Rate is a trailing 10-second average. |
| Exact encapsulation | 1 | Send Arabic, quotes, braces, pipe, backslash, literal backslash-n/backslash-t, actual newlines and boundary spaces. Compare exactly. Then send rapidly; messages remain separate. Exact-text tests cover both protocols. |
| No loss | 1 | Send numbered 1-12 online; repeat 13-24 with recipient offline. Check no gaps after reconnect. |
| No duplicates | 1 | Use the same two runs; each number appears once. Stable retry IDs + SQL uniqueness + browser Map. |
| Simultaneous clients | 1 | A stays silent while B/C chat; join a fifth device; send from two phones simultaneously. Neither blocks others, messages arrive about 1 s. Four-socket and slow-client tests support this. |
| Bidirectional/private delivery | 1 | A→B→C→D→A; then A/B reply back and forth. C/D must not see private messages. Membership and per-user events enforce this. |
| Distinct usable logs | 1 | On a phone switch between two private chats and a group. Send/receive in each; confirm correct log, keyboard and scrolling. |
| Two protocols | 3 | For HTTP and WS separately: send, receive, airplane-mode recovery. Explain long polling request/response versus full-duplex upgraded socket; both use TCP and JSON, with real messaging on both. HTTP receipt support is shared. |
| Closed socket isolation | 1 | Cut off one phone abruptly while others continue chatting. Server keeps running; count drops by one within about 10 s. Test verifies silent socket expiry and a healthy survivor. |
| Modular, explainable code | 1 | Each teammate locates requested functionality in about 30 s using the map below, and explains it without relying on a memorized claim. |

## Chosen extras: 6 points

| Feature/check | Points | Exact rehearsal |
| --- | ---: | --- |
| Registration 1 | 1 | Register, sign in, reject wrong password. Show AuthService PBKDF2 + random salt; password hashes are never returned in public profiles. |
| Registration 2 | 1 | Sign in on another device with that account; full history appears from the same database. |
| Registration 3 | 1 | After a message says Saved, stop/restart the Java process and sign back in. Accepted messages remain. Packaged-app restart test verifies this. |
| Group 1 | 1 | Create a group of at least three members; everyone gets a message. |
| Group 2 | 1 | One member offline, send numbered messages, restore network. Each missed group message appears once automatically. |
| Group 3 | 1 | Open private chats; none of the group messages is there. Rendering filters conversationId. |

## PDF: 9 points, presentation/repository: 5 points

| Item | Points | Readiness / action |
| --- | ---: | --- |
| Protocol descriptions | 3 | PDF page 2 defines both protocols, commands, fields, errors, rules and differences. Explain the same facts orally. |
| Extra-feature descriptions | 3 | PDF page 1 explains what each does, main storage/fan-out decision and limits. Locate corresponding code. |
| Performance | 3 | Page 3 has latency, throughput and payload overhead, method/setup, sample counts, table and interpretation. Current results are measured loopback, with distance not applicable; do not call them Wi-Fi results. Repeat on grading network and record distance/device details if presenting network results. |
| PDF format | 1 | At most 3 pages, single-spaced, 11-12 pt text, PDF. Generated report uses these sizes, including headings/footer. |
| Soft PDF and README in repo | 0.5 | Both files exist locally; verify both appear in the online repo after pushing. Printed copy no longer required. |
| Sections and bullets | 0.5 | Generated PDF uses headings and bullets plus a results table. |
| Repo organization/run instructions | 3 | README maps server/client/protocol/test folders and contains startup steps. Team must run these from its published checkout and verify CI. |

## 30-second code map and oral practice

All Java paths below start at `src/main/java/edu/guc/link/`. The old package name,
database path, cookie and browser storage keys are retained for compatibility;
the product, executable JAR, launcher, UI and report are named Kalemny.

| Locate | File / key explanation |
| --- | --- |
| Entrypoint / composition | ChatApplication; Spring constructor injection shares services. |
| Accounts and hashes | service/AuthService.java; salted PBKDF2, in-memory expiring sessions. |
| Request/response transport | web/ApiController.java; long-poll loop is bounded, each request has its own thread. |
| Socket transport | web/ChatSocketHandler.java; one cursor/lock per socket, worker pool, Ping/Pong lease, clean close. |
| Rules | service/ChatService.java; text validation and membership-mediated operations. |
| Persistence / exactly-once insertion | repository/ChatRepository.java; atomic transaction, unique sender/retry-key, synchronous disk writes. |
| Live metrics | service/MetricsService.java; counters, sliding rates and per-tab HTTP leases. |
| Browser networking | src/main/resources/static/js/client/chat-client.mjs; outbox, retry IDs, cursor, generation checks. |
| UI and log isolation | src/main/resources/static/app.js; DOM textContent, conversationId filter. |
| Tests / performance | src/test/java + src/test/js; BenchmarkTest and tools/verify_restart.py. |

Each of Yassin El Agamy, Petro, Ahmed and Kareem Elbanhawy should practice explaining:

- Why TCP alone cannot solve delivery after reconnect; what a saved ACK proves.
- Why a lost ACK causes a retry but not a second message; why events and messages have different IDs.
- Why group fan-out needs a transaction; what happens if an event write fails.
- Why a closed/silent phone cannot block other clients; how the live count expires.
- How HTTP and WebSocket differ; why JSON is a format, not another transport.
- What the three measurements count and exclude, and why loopback is not Wi-Fi evidence.
- Limits: no E2E encryption, no group membership editing, no password reset; restart requires login; storage deletion is not recoverable.

Record the real contribution breakdown together and verify every member's work appears
in the repository. V1 separately deducts for low/no contributions and weak/no coherent
oral answers; attendance and a published team repository also remain essential.

## Fill after the real-device rehearsal

Date / hotspot / laptop / phone models / distances: **pending**.
HTTP: count, private circle, exact text, numbered online/offline, group replay: **pending**.
WebSocket: same checks plus abrupt close and count within ~10 s: **pending**.
Restart persistence / second-device login / five-minute demo: **pending**.
Online repo URL / CI / university IDs / final PDF uploaded: **pending**.
