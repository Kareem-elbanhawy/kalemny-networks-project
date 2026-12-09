# Kalemny release evidence and remaining real-world checks

Use [EVALUATION_V1.md](EVALUATION_V1.md) for the complete 34-point rubric and exact TA rehearsal.

This file separates software verification from tasks that require the actual team,
phones, assessment network or GitHub account. Do not mark physical checks complete
based on a laptop browser viewport or synthetic clients.

## Implemented and locally verifiable

| Requirement | Implementation | Evidence |
| --- | --- | --- |
| Multiple simultaneous clients | HTTP server and per-socket sessions | Four live sockets send concurrently; all receive all group messages |
| Bidirectional communication | Shared ChatService for HTTP and WebSocket | Mixed-protocol integration test and browser protocol switching |
| Offline synchronization | Durable event log, ordered cursor, SYNCED | Multi-batch HTTP/WS replay tests and browser recovery |
| No duplicate insertion/rendering | Unique sender/client ID; browser server-ID Map | Concurrent retry, lost ACK and client replay tests |
| No acknowledged loss on process restart | Atomic message/events; H2 WRITE_DELAY=0 | Packaged-app forced-restart test |
| Atomic failure handling | TransactionTemplate | Forced recipient-event failure rolls back message and prior recipient events |
| Correct encapsulation | JSON DTOs, validation, frame limit | Unicode, malformed frames, oversize/blank messages and sender spoof test |
| Separate private histories | Membership checks and per-user events | Non-member send/receipt/history isolation tests |
| Responsive interface | Mobile/desktop layouts; DOM-only rendering | Browser QA at desktop and 390 x 844 viewport |
| Server statistics | MetricsService and Connection studio | Live counters and JSON snapshot |
| Closed/slow socket isolation | Per-session cleanup, delivery workers and send timeout | Blocked-client test; surviving-client exchange |
| Two application-layer messaging modes | HTTP long polling; custom JSON commands over WebSocket | Both actually send and receive messages |
| Registration and persistent cross-device history | Accounts, password hashes, file-backed H2 | Account, login and restart tests; new session replays history |
| Group chats | Conversation memberships and fan-out | Four-user group tests and browser group creation |
| Three performance metrics | Receipt RTT, delivered copies/s, received JSON bytes/copy | Repeated trials saved in benchmark-results.json/.csv |
| Additional-feature comparison | Private vs four-user group | Same workloads in benchmark configurations |
| Maintainable OOP code | Models, repository, services, transport handlers; separate UI/client | README, protocol and frontend contracts |
| Automated verification | Java, JavaScript and process-restart checks | Local tests; .github/workflows/verify.yml prepared |

## Before the assessment: team verification

- [ ] All four real phones connect to the assessment Wi-Fi and the laptop's current IP.
- [ ] Each phone sends in both modes; other phones receive without refresh.
- [ ] Turn one phone's Wi-Fi off, send it messages, restore Wi-Fi and verify recovery.
- [ ] Queue a message on the disconnected phone; verify one delivery after reconnecting.
- [ ] Check the real phone keyboard, scrolling, back navigation and group dialog.
- [ ] Sign into the same account on another device and verify history.
- [ ] Run and record the actual network experiment; retain raw results and device details.
- [ ] Complete the five-minute demonstration without setup delays.
- [ ] Add names/IDs and the final repository URL; upload the three-page PDF and README to the repo. V1 does not require printing.
- [ ] Push to the agreed GitHub repository; verify the first CI run and configure branch protection.
- [ ] Record the real contribution breakdown together; each person practices the oral defense.
- [ ] Confirm team registration, assigned TA and appointment using course communications.

## Suggested Wi-Fi test record

Record date, laptop model, all phone models/browsers, access-point/hotspot arrangement,
distance, protocol on each phone, messages attempted/received, reconnect time, duplicate
count, observed failures and the fix. A remote benchmark result is a laptop-to-laptop
measurement unless actual phone clients were used. Keep that distinction in the report.

## Commands

- `run.ps1 -Test`: browser-client logic and Java correctness tests (JDK/Maven/Node required).
- `run.ps1 -BuildOnly`: package the runnable JAR.
- `python tools/verify_restart.py --java PATH_TO_JAVA`: isolated process-restart test.
- `run.ps1 -Benchmark -Trials 3 -Samples 30`: repeated file-backed loopback experiment.
- `Start-Kalemny.cmd`: start the normal application and keep the terminal open.

The tests use disposable databases. The real app keeps data in `data/`. Back it up
only while stopped. Do not run two processes against the same database file.
