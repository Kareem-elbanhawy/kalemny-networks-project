# Five-minute demonstration

Before the appointment: all four phones on the same usable Wi-Fi, server running,
accounts created, a private conversation and group prepared, PDF and README in the repo.
Use EVALUATION_V1.md for the full rubric rehearsal. Set phone auto-lock to at least
10 minutes and rehearse with the exact hotspot and devices used for grading.

| Time | Action |
| --- | --- |
| 0:00–0:40 | Open the application on all four phones. Identify the laptop server and its IP. |
| 0:40–1:30 | Exchange private messages. Show different histories for different conversations. |
| 1:30–2:15 | Set one phone to HTTP in Connection studio and another to WebSocket. Exchange messages. |
| 2:15–3:15 | Put one phone offline, send it several messages, reconnect it and show automatic recovery. |
| 3:15–4:00 | Send a group message to all four users. Show delivery count and persistent history. |
| 4:00–4:40 | Show connection/rate metrics and the measured protocol/group comparison. |
| 4:40–5:00 | Identify code, report and repository. Leave time for transition to oral defense. |

## Manual acceptance checklist

- All four physical phones connect to the laptop, including after a Wi-Fi interruption.
- Sending while offline shows Queued, then Saved/Delivered after reconnecting.
- Closing/reopening the tab does not discard the browser's pending outbox.
- Closing one phone does not prevent the other three exchanging messages.
- Sign in from another device and see the account's saved private/group history.
- Use different users to confirm private conversations never appear for outsiders.
- Switch protocol while messages are arriving; no duplicate bubbles or missing messages.
- Restart server; sign in again; history remains. Pending messages retry with the same IDs.
- Narrow phone layout: back button, scrolling, on-screen keyboard, dialog and composer work.

## Oral-defense prompts

- Why are both HTTP and WebSocket application-layer protocols? Why is TCP different?
- What are the IP address, listening port and socket in this project?
- What is a client message ID versus server message ID versus event cursor?
- Why does TCP alone not recover missed chat history after reconnecting?
- What happens if a database commit succeeds but the acknowledgment is lost?
- Why must message insertion and recipient events share a transaction?
- Why are gaps in event sequences normal? Why serialize commit order?
- How does the server determine the sender and check conversation membership?
- What is the difference between Queued, Saved and Delivered?
- Why are passwords hashed? Does hashing make HTTP traffic encrypted? (No.)
- Where are OOP composition, encapsulation and inheritance used?
- What are the scalability tradeoffs of synchronized repository access and long polling?
- What exactly did the measurements include, and which measurements were only loopback?
