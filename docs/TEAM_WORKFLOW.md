# Team responsibilities and workflow

The README records primary responsibilities. Implementation and review overlap;
ownership identifies the contact for changes, not exclusive authorship.
Development used AI assistance; each member must understand the complete message path.

| Member | Primary area | Main source locations |
| --- | --- | --- |
| Yassin El Agamy | Domain, persistence and group rules | model/, repository/, ChatService, schema.sql |
| Petro | WebSocket and browser delivery/recovery | ChatSocketHandler, WebSocketConfig, static/js/client/ |
| Ahmed | HTTP, authentication and access security | ApiController, ApiErrors, BrowserSecurityFilter, AuthService, Passwords |
| Kareem Elbanhawy | Monitoring, integration and delivery | MetricsService, tests, benchmarks, build scripts, CI and report tooling |

Java paths are under src/main/java/edu/guc/link/. The frontend is shared
integration work and is not used to balance the four primary areas.

For future changes:

1. Create a branch for one coherent feature or fix.
2. Coordinate interface changes with affected module owners.
3. Run relevant tests against isolated databases, never the demo database.
4. Open a PR describing behavior and verification; have another member review it.
5. Preserve history and keep commits meaningful. Do not use empty or filler commits.

Each member should explain their module and trace a message through HTTP/WebSocket,
authentication, transaction commit, replay and recipient rendering. Commit counts
alone do not measure equal effort or determine assessment results.
