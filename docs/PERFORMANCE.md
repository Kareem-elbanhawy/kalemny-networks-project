# Performance experiments

The automated benchmark creates disposable test users and chats inside an isolated
file-backed H2 database under `tmp/benchmark/`, with WRITE_DELAY=0, and starts a real
server on a random local port. It does not
touch your demo database. No additional packages beyond Maven/JDK are required.

```sh
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Benchmark -Samples 30 -Trials 3
# Or with Maven on any platform:
mvn -Dlink.benchmark=true -Dtest=BenchmarkTest -Dlink.samples=30 -Dlink.trials=3 test
```

The harness writes JSON and CSV in `docs/`. It compares HTTP and WebSocket for a
private conversation (2 clients) and a group conversation (4 clients).

Three metrics:

1. **Recipient-acknowledgment RTT**, mean and p95. Time on the sender's monotonic
   clock from sending until delivery receipts arrive from every other member.
   This is round-trip acknowledgment latency, not one-way latency.
2. **Delivered recipient copies per second** for the specified sequential workload.
   A message to three recipients counts as three copies. This is not a stress-test
   estimate of maximum server throughput.
3. **Received JSON payload bytes per delivered recipient copy** across clients.
   Includes events, message-acceptance responses, and receipt responses for BOTH modes.
   HTTP send acknowledgments are counted just like WebSocket ACK frames. Excludes
   HTTP/TCP/IP headers and outgoing requests. Do not call it total wire bandwidth.

Each configuration uses three trials by default. Each trial uses 5 warmup messages,
then the requested number of measured
messages with 128-byte ASCII bodies. Every measured message waits for all recipient
receipts. Both modes use HTTP for recipient acknowledgments, matching the browser.
One JVM creates several concurrent receiving clients; it does not simulate phones
with independent CPU clocks or radio links. Group versus private chat evaluates an
additional feature. Protocol comparisons keep the workload the same. JSON includes
raw per-message RTT samples and trial results; CSV contains the four aggregate rows.
Mean/p95 pool all measured messages. Trial-mean standard deviation reports variability
between trials. Throughput divides total copies by total measured time.

## Measure against a second laptop over Wi-Fi

Start a separate test server on the host laptop (replace JAVA with the Java executable):

```sh
JAVA -jar target/kalemny-chat-1.0.0.jar --server.port=8082 --spring.datasource.url=jdbc:h2:file:./tmp/wifi-benchmark/link
```

On another laptop, use the host's current Wi-Fi address and record actual conditions:

```powershell
.\run.ps1 -Benchmark -BenchmarkUrl 'http://HOST-WIFI-IP:8082' -BenchmarkEnvironment 'REPLACE: devices, Wi-Fi, distance, date' -Trials 3 -Samples 30
```

This creates test accounts on the selected remote server. Use its disposable database,
not the personal/demo database. A local Spring test context also starts for the harness,
but its clients use the explicit remote URL. Save/rename earlier result files before
running another experiment: the default JSON/CSV paths are replaced by each run.

## What your team still must measure

Repeat the actual four-phone demo on the assessment Wi-Fi. The remote harness can
measure the link between two laptops; it does not replace actual phone testing.
Record laptop/phone models, network arrangement, distance, date, repeated trials,
mean and variation. Label loopback results as loopback; never present them as Wi-Fi.
Use packet capture if claiming actual network-byte overhead. The code's 100 ms
delivery checks and sequential workload may dominate the results; explain that.
