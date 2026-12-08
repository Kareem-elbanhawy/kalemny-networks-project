package edu.guc.link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in measurement harness, not part of the regular correctness test suite. */
@EnabledIfSystemProperty(named = "link.benchmark", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.datasource.url=jdbc:h2:file:./tmp/benchmark/link;DB_CLOSE_ON_EXIT=FALSE")
class BenchmarkTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    String baseUrl() { return System.getProperty("link.server", "http://localhost:" + port).replaceAll("/$", ""); }

    private class Client implements WebSocket.Listener, AutoCloseable {
        final String mode;
        final AtomicLong bytes = new AtomicLong();
        final Map<Long, Set<Long>> deliveries = new ConcurrentHashMap<>();
        final StringBuilder fragments = new StringBuilder();
        final List<Throwable> errors = new CopyOnWriteArrayList<>();
        volatile boolean running = true;
        volatile long cursor;
        volatile int activeReceipts;
        String cookie = "";
        long id;
        WebSocket socket;
        Thread receiver;

        Client(String mode, int index) throws Exception {
            this.mode = mode;
            String username = "b" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
            id = api("POST", "/register", Map.of("username", username, "displayName", "Benchmark " + index, "password", UUID.randomUUID().toString())).path("id").asLong();
            if (mode.equals("websocket")) {
                socket = http.newWebSocketBuilder().header("Cookie", cookie).buildAsync(URI.create(baseUrl().replaceFirst("^http", "ws") + "/ws/chat"), this).join();
                socket.sendText("{\"type\":\"SYNC\",\"after\":0}", true).join();
            } else {
                receiver = new Thread(() -> {
                    while (running) try { process(api("GET", "/events?after=" + cursor + "&waitSeconds=1", null)); }
                    catch (Exception error) { if (running) errors.add(error); break; }
                });
                receiver.setDaemon(true); receiver.start();
            }
        }

        JsonNode api(String method, String path, Object body) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api" + path))
                .timeout(Duration.ofSeconds(25)).header("Content-Type", "application/json").header("Cookie", cookie)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException(response.body());
            if (response.headers().firstValue("set-cookie").isPresent()) cookie = response.headers().firstValue("set-cookie").get().split(";")[0];
            if (path.startsWith("/events") || path.equals("/messages") || path.equals("/receipts")) {
                bytes.addAndGet(response.body().getBytes(StandardCharsets.UTF_8).length);
            }
            return json.readTree(response.body());
        }

        @Override public void onOpen(WebSocket socket) { socket.request(1); }
        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
            fragments.append(text);
            if (last) {
                String full = fragments.toString(); fragments.setLength(0);
                bytes.addAndGet(full.getBytes(StandardCharsets.UTF_8).length);
                try { process(json.readTree(full)); } catch (Exception error) { errors.add(error); }
            }
            socket.request(1); return null;
        }
        @Override public void onError(WebSocket socket, Throwable error) { if (running) errors.add(error); }

        void process(JsonNode frame) throws Exception {
            if (frame.path("type").asText().equals("ERROR")) throw new IllegalStateException(frame.toString());
            for (JsonNode event : frame.path("events")) {
                JsonNode data = event.path("data");
                if (data.path("type").asText().equals("MESSAGE") && data.path("message").path("senderId").asLong() != id) {
                    activeReceipts++;
                    try { api("POST", "/receipts", Map.of("messageId", data.path("message").path("id").asLong())); }
                    finally { activeReceipts--; }
                }
                if (data.path("type").asText().equals("DELIVERED")) {
                    deliveries.computeIfAbsent(data.path("messageId").asLong(), key -> ConcurrentHashMap.newKeySet()).add(data.path("userId").asLong());
                }
                cursor = event.path("sequence").asLong();
            }
        }

        void send(long chat) throws Exception {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "SEND"); payload.put("conversationId", chat);
            payload.put("clientMessageId", UUID.randomUUID().toString()); payload.put("body", "x".repeat(128));
            if (socket == null) api("POST", "/messages", payload);
            else socket.sendText(json.writeValueAsString(payload), true).join();
        }
        void waitFor(int messages, int recipients) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (deliveries.values().stream().filter(set -> set.size() == recipients).count() < messages) {
                if (!errors.isEmpty()) throw new IllegalStateException("Receiver failed", errors.get(0));
                if (System.nanoTime() > deadline) throw new TimeoutException("Missing delivery receipts");
                Thread.sleep(1);
            }
        }
        @Override public void close() throws Exception {
            running = false;
            if (socket != null) socket.sendClose(WebSocket.NORMAL_CLOSURE, "benchmark done").join();
            if (receiver != null) receiver.join(2500);
        }
    }

    @Test void compareProtocolsAndGroupFanout() throws Exception {
        int samples = Integer.getInteger("link.samples", 30);
        int trials = Integer.getInteger("link.trials", 3);
        assertTrue(samples >= 5);
        assertTrue(trials >= 1);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int trial = 1; trial <= trials; trial++) for (int members : List.of(2, 4)) for (String mode : List.of("http", "websocket")) {
            List<Client> clients = new ArrayList<>();
            try {
                for (int i = 0; i < members; i++) clients.add(new Client(mode, i));
                Client sender = clients.get(0);
                List<Long> ids = clients.subList(1, members).stream().map(c -> c.id).toList();
                long chat = sender.api("POST", "/conversations", Map.of("group", members > 2, "title", "Benchmark group", "memberIds", ids)).path("id").asLong();
                for (int i = 0; i < 5; i++) { sender.send(chat); sender.waitFor(i + 1, members - 1); }
                waitForReceipts(clients);
                long beforeBytes = clients.stream().mapToLong(c -> c.bytes.get()).sum();
                List<Double> durations = new ArrayList<>();
                long started = System.nanoTime();
                for (int i = 0; i < samples; i++) {
                    long start = System.nanoTime(); sender.send(chat); sender.waitFor(6 + i, members - 1);
                    durations.add((System.nanoTime() - start) / 1_000_000.0);
                }
                double elapsed = (System.nanoTime() - started) / 1_000_000_000.0;
                waitForReceipts(clients);
                for (Client c : clients) assertTrue(c.errors.isEmpty(), c.errors.toString());
                long afterBytes = clients.stream().mapToLong(c -> c.bytes.get()).sum();
                List<Double> sorted = new ArrayList<>(durations); Collections.sort(sorted);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("protocol", mode); result.put("members", members); result.put("samples", samples); result.put("bodyBytes", 128);
                result.put("meanReceiptRttMs", round(durations.stream().mapToDouble(Double::doubleValue).average().orElseThrow()));
                result.put("p95ReceiptRttMs", round(sorted.get((int) Math.ceil(samples * .95) - 1)));
                result.put("deliveredCopiesPerSecond", round(samples * (members - 1) / elapsed));
                result.put("receivedEventBytesPerDeliveredCopy", round((afterBytes - beforeBytes) / (double) (samples * (members - 1))));
                result.put("elapsedSeconds", round(elapsed));
                result.put("trial", trial);
                System.out.println("BENCHMARK " + json.writeValueAsString(result));
                result.put("receiptRttSamplesMs", durations);
                rows.add(result);
            } finally { for (Client c : clients) c.close(); }
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("environment", System.getProperty("link.server") == null
            ? "Windows laptop loopback; Java " + System.getProperty("java.version") + "; isolated file-backed H2 database with synchronous writes; not physical-phone Wi-Fi measurements"
            : "Remote server " + baseUrl() + "; " + System.getProperty("link.environment", "network/device details not supplied"));
        output.put("capturedAt", Instant.now().toString());
        output.put("method", "Sequential 128-byte messages; 5 warmups per trial/configuration; all-recipient receipt RTT on sender clock; HTTP receipt endpoint in both modes; received event, message acknowledgment and recipient receipt-response JSON bytes in both modes; headers and outgoing requests excluded. Not maximum-throughput testing. " + trials + " trials per configuration.");
        output.put("trials", rows);
        List<Map<String, Object>> summaries = summarize(rows, samples, trials);
        output.put("results", summaries);
        Files.createDirectories(Path.of("docs"));
        json.writerWithDefaultPrettyPrinter().writeValue(Path.of("docs/benchmark-results.json").toFile(), output);
        StringBuilder csv = new StringBuilder(String.join(",", summaries.get(0).keySet()) + "\n");
        for (Map<String, Object> row : summaries) csv.append(String.join(",", row.values().stream().map(Object::toString).toList())).append('\n');
        Files.writeString(Path.of("docs/benchmark-results.csv"), csv);
    }
    private double round(double value) { return Math.round(value * 100.0) / 100.0; }

    private void waitForReceipts(List<Client> clients) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (clients.stream().anyMatch(c -> c.activeReceipts != 0)) {
            if (System.nanoTime() > deadline) throw new TimeoutException("Receipt response did not complete");
            Thread.sleep(1);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> summarize(List<Map<String, Object>> rows, int samples, int trials) {
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (int members : List.of(2, 4)) for (String mode : List.of("http", "websocket")) {
            List<Double> times = new ArrayList<>(); List<Double> means = new ArrayList<>();
            double seconds = 0; double bytesPerCopy = 0;
            for (Map<String, Object> row : rows) if (row.get("protocol").equals(mode) && row.get("members").equals(members)) {
                times.addAll((List<Double>) row.get("receiptRttSamplesMs"));
                means.add((Double) row.get("meanReceiptRttMs"));
                seconds += (Double) row.get("elapsedSeconds");
                bytesPerCopy += (Double) row.get("receivedEventBytesPerDeliveredCopy");
            }
            Collections.sort(times);
            double mean = times.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
            double trialMean = means.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
            double variance = means.stream().mapToDouble(v -> (v - trialMean) * (v - trialMean)).sum() / Math.max(1, trials - 1);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("protocol", mode); summary.put("members", members); summary.put("trials", trials);
            summary.put("samples", samples * trials); summary.put("bodyBytes", 128);
            summary.put("meanReceiptRttMs", round(mean));
            summary.put("p95ReceiptRttMs", round(times.get((int) Math.ceil(times.size() * .95) - 1)));
            summary.put("trialMeanStdDevMs", round(Math.sqrt(variance)));
            summary.put("deliveredCopiesPerSecond", round(samples * trials * (members - 1) / seconds));
            summary.put("receivedEventBytesPerDeliveredCopy", round(bytesPerCopy / trials));
            summary.put("elapsedSeconds", round(seconds)); summaries.add(summary);
        }
        return summaries;
    }
}
