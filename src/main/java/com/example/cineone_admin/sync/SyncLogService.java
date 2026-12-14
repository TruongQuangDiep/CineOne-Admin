package com.example.cineone_admin.sync;

import com.example.cineone_admin.entity.*;
import com.example.cineone_admin.service.SystemSettingsService;

import jakarta.persistence.*;

import java.nio.charset.StandardCharsets;
import java.util.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class SyncLogService {

    static final String STARTUP_INTERRUPTED_MESSAGE =
            "{\"errors\":[{\"reason\":\"Lượt đồng bộ bị gián đoạn do máy chủ khởi động lại.\"}]}";

    private final EntityManager em;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired(required = false)
    private SystemSettingsService systemSettingsService;

    public SyncLogService(EntityManager em) {
        this.em = em;
    }

    public record Reservation(
            Long id,
            boolean created,
            int attempt
    ) {
    }

    private void gate() {
        var rows = em.createQuery(
                        "select p from DataProvider p order by p.providerId",
                        DataProvider.class)
                .setMaxResults(1)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();

        if (rows.isEmpty()) {
            throw new IllegalArgumentException(
                    "Chưa có nhà cung cấp.");
        }
    }

    private void idle() {
        long count = em.createQuery(
                        "select count(l) from ProviderSyncLog l where l.status='PROCESSING'",
                        Long.class)
                .getSingleResult();

        if (count > 0) {
            throw new SyncAlreadyRunningException();
        }
    }

    private ObjectNode body(ProviderSyncLog log) {
        try {
            return (ObjectNode) json.readTree(
                    Objects.requireNonNullElse(
                            log.getMessage(), "{}"));

        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }

    private int attempt(ProviderSyncLog log) {
        return body(log).path("attempt").asInt(1);
    }

    public String phase(ProviderSyncLog log) {
        return body(log).path("phase").asText("LEGACY");
    }

    private void phase(ProviderSyncLog log, String value) {
        var node = body(log);

        node.put("phase", value);
        node.put("phaseAt", System.currentTimeMillis());

        log.setMessage(node.toString());
    }

    private ProviderSyncLog create(
            Long providerId,
            String key) {

        if (em.find(DataProvider.class, providerId) == null) {
            throw new IllegalArgumentException(
                    "Không có nhà cung cấp.");
        }

        idle();

        var log = new ProviderSyncLog();

        log.setProvider(
                em.getReference(DataProvider.class, providerId));

        log.setStatus("PROCESSING");

        var node = json.createObjectNode();

        node.put("total", 0);
        node.put("success", 0);
        node.put("failed", 0);
        node.put("durationMs", 0);
        node.putArray("errors");

        if (key != null) {
            node.put("requestKey", key);
            node.put("phase", "PREPARED");
            node.put("attempt", 1);
            node.put("phaseAt", System.currentTimeMillis());
        }

        log.setMessage(node.toString());

        em.persist(log);
        em.flush();

        return log;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long start(Long providerId) {
        gate();
        return create(providerId, null).getSyncLogId();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Reservation reserve(Long providerId, String key) {
        if (key == null
                || !key.matches("[a-z0-9:-]{1,120}")) {

            throw new IllegalArgumentException(
                    "Request key không hợp lệ.");
        }

        gate();

        var found = em.createQuery("""
                        select l from ProviderSyncLog l
                        where l.provider.providerId = :id
                          and l.message like :key
                        """, ProviderSyncLog.class)
                .setParameter("id", providerId)
                .setParameter(
                        "key",
                        "%\"requestKey\":\"" + key + "\"%")
                .getResultList();

        if (found.isEmpty()) {
            var log = create(providerId, key);

            return new Reservation(
                    log.getSyncLogId(), true, 1);
        }

        var log = found.getFirst();

        if ("FAILED".equals(log.getStatus())
                && "RETRYABLE".equals(phase(log))
                && attempt(log) < 3) {

            idle();

            var node = body(log);
            node.put("attempt", attempt(log) + 1);

            log.setMessage(node.toString());
            log.setStatus("PROCESSING");
            phase(log, "PREPARED");

            return new Reservation(
                    log.getSyncLogId(),
                    true,
                    attempt(log));
        }

        return new Reservation(
                log.getSyncLogId(),
                false,
                attempt(log));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean claim(Long id, int generation) {
        var log = em.find(
                ProviderSyncLog.class,
                id,
                LockModeType.PESSIMISTIC_WRITE);

        if (log == null
                || !"PROCESSING".equals(log.getStatus())
                || !"PREPARED".equals(phase(log))
                || attempt(log) != generation) {

            return false;
        }

        phase(log, "RUNNING");
        return true;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> state(Long id) {
        var log = em.find(ProviderSyncLog.class, id);

        if (log == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }

        return Map.of(
                "id", id,
                "status", log.getStatus(),
                "phase", phase(log),
                "attempt", attempt(log));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requestCancel(Long id) {
        var log = em.find(
                ProviderSyncLog.class,
                id,
                LockModeType.PESSIMISTIC_WRITE);

        if (log != null
                && "PROCESSING".equals(log.getStatus())) {

            var node = body(log);
            node.put("cancelRequested", true);
            log.setMessage(node.toString());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void running(Long id) {
        var log = em.find(
                ProviderSyncLog.class,
                id,
                LockModeType.PESSIMISTIC_WRITE);

        if (log == null
                || !"PROCESSING".equals(log.getStatus())) {

            throw new java.util.concurrent.CancellationException();
        }

        if ("PREPARED".equals(phase(log))) {
            phase(log, "RUNNING");
        }
    }

    private void failed(
            ProviderSyncLog log,
            String reason) {

        String previous = phase(log);

        log.setStatus("FAILED");

        var node = body(log);

        node.putArray("errors")
                .addObject()
                .put("reason", reason);

        log.setMessage(node.toString());

        boolean canRetry = "PREPARED".equals(previous)
                && node.has("requestKey")
                && !node.path("cancelRequested").asBoolean(false);

        phase(
                log,
                canRetry
                        ? attempt(log) < 3
                            ? "RETRYABLE"
                            : "EXHAUSTED"
                        : "INTERRUPTED"
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void preparationFailed(
            Long id,
            int generation) {

        var log = em.find(
                ProviderSyncLog.class,
                id,
                LockModeType.PESSIMISTIC_WRITE);

        if (log != null
                && "PROCESSING".equals(log.getStatus())
                && "PREPARED".equals(phase(log))
                && attempt(log) == generation) {

            failed(
                    log,
                    "Chưa khởi chạy được tác vụ đồng bộ.");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failUnfinished(Long id) {
        var log = em.find(
                ProviderSyncLog.class,
                id,
                LockModeType.PESSIMISTIC_WRITE);

        if (log != null
                && "PROCESSING".equals(log.getStatus())) {

            failed(log, "Lượt đồng bộ bị gián đoạn.");

            if (systemSettingsService != null) {
                systemSettingsService.recordSyncFailure(
                        log.getProvider().getCode(),
                        "Lượt đồng bộ bị gián đoạn.");
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int failAllUnfinishedOnStartup() {
        var rows = em.createQuery(
                        "select l from ProviderSyncLog l where l.status='PROCESSING'",
                        ProviderSyncLog.class)
                .getResultList();

        for (var log : rows) {
            if (body(log).has("requestKey")) {
                failed(
                        log,
                        "Máy chủ đã khởi động lại.");

            } else {
                log.setStatus("FAILED");
                log.setMessage(STARTUP_INTERRUPTED_MESSAGE);
            }
        }

        return rows.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(SyncRunResult result) {
        var log = em.find(
                ProviderSyncLog.class,
                result.syncLogId(),
                LockModeType.PESSIMISTIC_WRITE);

        if (log == null) {
            throw new IllegalStateException(
                    "Không có log đồng bộ.");
        }

        var previous = body(log);

        var next = (ObjectNode)
                json.readTree(message(result));

        for (String key : List.of("requestKey", "attempt")) {
            if (previous.has(key)) {
                next.set(key, previous.get(key));
            }
        }

        log.setMessage(next.toString());
        log.setStatus(result.status());
        phase(log, "DONE");

        em.flush();

        if (systemSettingsService != null) {
            systemSettingsService.recordSyncResult(result);
        }
    }

    String message(SyncRunResult result) {
        Map<String, Object> body = new LinkedHashMap<>();

        body.put("total", result.total());
        body.put("success", result.success());
        body.put("failed", result.failed());
        body.put("durationMs", result.durationMs());
        body.put("referenceDate", result.referenceDate().toString());

        int low = 0;
        int high = result.errors().size();
        String encoded = "";

        while (low <= high) {
            int count = low + (high - low) / 2;

            body.put(
                    "errors",
                    result.errors().subList(0, count));

            body.put(
                    "errorsOmitted",
                    result.errors().size() - count);

            String candidate = json.writeValueAsString(body);

            if (candidate.getBytes(StandardCharsets.UTF_8).length <= 65000) {
                encoded = candidate;
                low = count + 1;
            } else {
                high = count - 1;
            }
        }

        return encoded;
    }
}
