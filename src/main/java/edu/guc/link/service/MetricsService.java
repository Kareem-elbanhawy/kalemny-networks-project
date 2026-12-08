package edu.guc.link.service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Service;

@Service
public class MetricsService {
    private final long started = System.currentTimeMillis();
    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private final AtomicLong bytes = new AtomicLong();
    private final Map<String, Long> httpClients = new ConcurrentHashMap<>();
    private final Deque<Long> recentMessages = new ArrayDeque<>();
    private final Deque<long[]> recentBytes = new ArrayDeque<>();

    public synchronized void message(boolean duplicate) {
        if (duplicate) duplicates.incrementAndGet();
        else { accepted.incrementAndGet(); recentMessages.addLast(System.currentTimeMillis()); }
    }
    public synchronized void outbound(long count) {
        bytes.addAndGet(count);
        recentBytes.addLast(new long[]{System.currentTimeMillis(), count});
    }
    public void touchHttp(String session, String client) { httpClients.put(session + ":" + client, System.currentTimeMillis()); }
    public void forget(String session) { httpClients.keySet().removeIf(key -> key.startsWith(session + ":")); }

    public synchronized Map<String, Object> snapshot(int sockets, long stored) {
        long now = System.currentTimeMillis();
        while (!recentMessages.isEmpty() && recentMessages.peekFirst() < now - 10000) recentMessages.removeFirst();
        while (!recentBytes.isEmpty() && recentBytes.peekFirst()[0] < now - 10000) recentBytes.removeFirst();
        httpClients.values().removeIf(t -> t < now - 7000);
        long recent = 0;
        for (long[] sample : recentBytes) recent += sample[1];
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("webSocketConnections", sockets);
        result.put("httpActiveConnections", httpClients.size());
        result.put("activeConnections", sockets + httpClients.size());
        result.put("messagesPerSecond", recentMessages.size() / 10.0);
        result.put("payloadBytesPerSecond", recent / 10.0);
        result.put("acceptedMessages", accepted.get());
        result.put("duplicateRetries", duplicates.get());
        result.put("outboundPayloadBytes", bytes.get());
        result.put("storedMessages", stored);
        result.put("uptimeSeconds", (now - started) / 1000);
        return result;
    }
}
