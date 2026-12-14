package com.example.cineone_admin.sync;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.atomic.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class CloudSyncRuntime {

    private static final class Flight {

        final Long id;
        final long deadline;
        final AtomicBoolean cancelled = new AtomicBoolean();

        volatile Thread thread;

        Flight(Long id, long deadline) {
            this.id = id;
            this.deadline = deadline;
        }
    }

    private final AtomicReference<Flight> active =
            new AtomicReference<>();

    private final boolean enabled;
    private final String secret;
    private final String url;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public CloudSyncRuntime(
            @Value("${cineone.cloud-sync.enabled:false}") boolean enabled,
            @Value("${cineone.cloud-sync.secret:}") String secret,
            @Value("${cineone.cloud-sync.worker-url:}") String url) {

        this.enabled = enabled;
        this.secret = secret;
        this.url = url;

        if (enabled
                && (secret.length() < 32
                || !url.startsWith("https://"))) {

            throw new IllegalStateException(
                    "Thiếu URL Worker HTTPS hoặc Secret đồng bộ.");
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean busy(Long id) {
        var flight = active.get();
        return flight != null && flight.id.equals(id);
    }

    public boolean cancelling(Long id) {
        var flight = active.get();

        return flight != null
                && flight.id.equals(id)
                && flight.cancelled.get();
    }

    private String call(
            String path,
            String method,
            String body) {

        var builder = HttpRequest.newBuilder(
                        URI.create(url).resolve(path))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header("X-Internal-Sync-Secret", secret);

        var request = builder.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)
        ).build();

        try {
            var response = http.send(
                    request,
                    HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() < 200
                    || response.statusCode() >= 300) {

                throw new IllegalStateException(
                        "Worker từ chối yêu cầu nội bộ.");
            }

            return response.body();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Yêu cầu Worker bị ngắt.");

        } catch (java.io.IOException e) {
            throw new IllegalStateException(
                    "Không kết nối được Worker.");
        }
    }

    public String settings(String body) {
        return call(
                "/__cineone/settings",
                body == null ? "GET" : "PUT",
                body
        );
    }

    public java.util.Map<String,Object> enqueue(Long providerId,String providerName,String requestKey) {
        try {
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
            String body=mapper.writeValueAsString(java.util.Map.of(
                    "providerId",providerId,"providerName",providerName,"requestKey",requestKey));
            return mapper.readValue(call("/__cineone/manual-queue","POST",body),
                    new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String,Object>>(){});
        } catch(java.io.IOException e){throw new IllegalStateException("Không đọc được phản hồi hàng đợi.");}
    }

    public java.util.Map<String,Object> queueSnapshot() {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                    call("/__cineone/manual-queue","GET",null),
                    new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String,Object>>(){});
        } catch(java.io.IOException e){throw new IllegalStateException("Không đọc được hàng đợi.");}
    }

    public void protect(Long id, long deadline) {
        long now = System.currentTimeMillis();
        long maxDuration = 2 * 60 * 60 * 1000L;
        long clockTolerance = 60 * 1000L;

        if (deadline <= now
                || deadline > now + maxDuration + clockTolerance) {
            throw new IllegalArgumentException(
                    "Invalid sync deadline"
            );
        }

        long effectiveDeadline = Math.min(
                deadline,
                now + maxDuration
        );

        var mine = new Flight(id, effectiveDeadline);

        if (!active.compareAndSet(null, mine)) {
            throw new IllegalStateException(
                    "Dang co tac vu dong bo."
            );
        }

        try {
            if (enabled) {
                call(
                        "/__cineone/watch",
                        "POST",
                        "{\"logId\":" + id
                                + ",\"deadlineAt\":"
                                + effectiveDeadline + "}"
                );
            }
        } catch (RuntimeException e) {
            active.compareAndSet(mine, null);
            throw e;
        }
    }

    public void run(Long id, Runnable action) {
        var mine = active.get();

        if (mine == null || !mine.id.equals(id)) {
            throw new IllegalStateException(
                    "Tác vụ chưa được bảo vệ.");
        }

        mine.thread = Thread.currentThread();

        try (var guard = SyncExecutionGuard.begin(
                mine.deadline,
                mine.cancelled::get)) {

            SyncExecutionGuard.check();
            action.run();
            SyncExecutionGuard.check();

        } finally {
            synchronized (mine) {
                mine.thread = null;
                Thread.interrupted();
                active.compareAndSet(mine, null);
            }
        }
    }

    public void discard(Long id) {
        var flight = active.get();

        if (flight != null
                && flight.id.equals(id)
                && flight.thread == null) {

            active.compareAndSet(flight, null);
        }
    }

    public void cancel(Long id) {
        var flight = active.get();

        if (flight != null && flight.id.equals(id)) {
            synchronized (flight) {
                if (active.get() == flight) {
                    flight.cancelled.set(true);

                    if (flight.thread != null) {
                        flight.thread.interrupt();
                    }
                }
            }
        }
    }

    @Scheduled(fixedDelay = 30000)
    public void checkDeadlines() {
        var flight = active.get();

        if (flight != null
                && System.currentTimeMillis() >= flight.deadline) {

            cancel(flight.id);
        }
    }
}