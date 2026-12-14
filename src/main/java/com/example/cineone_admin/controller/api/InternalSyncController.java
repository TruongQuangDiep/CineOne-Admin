package com.example.cineone_admin.controller.api;

import com.example.cineone_admin.sync.*;
import com.example.cineone_admin.service.*;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;

import java.time.*;
import java.util.*;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/internal/sync")
@ConditionalOnProperty(
        name = "cineone.cloud-sync.enabled",
        havingValue = "true")
public class InternalSyncController {

    private final ManualSyncService manual;
    private final SyncHistoryService history;
    private final SystemSettingsService settings;
    private final CloudSyncRuntime runtime;
    private final SyncLogService logs;

    public InternalSyncController(
            ManualSyncService manual,
            SyncHistoryService history,
            SystemSettingsService settings,
            CloudSyncRuntime runtime,
            SyncLogService logs) {

        this.manual = manual;
        this.history = history;
        this.settings = settings;
        this.runtime = runtime;
        this.logs = logs;
    }

    private boolean automaticEnabled() {
        var config = settings.getSettings();

        return config.isAutoSyncEnabled()
                && config.getSyncIntervalMinutes()
                == SystemSettingsDTO.DAILY_AT_2AM_MODE;
    }

    @GetMapping("/plan")
    public Map<String,Object> plan() {
        boolean enabled=automaticEnabled();
        var eligible=enabled ? history.options().stream()
                .filter(SyncHistoryService.ProviderOption::eligible)
                .sorted(Comparator.comparing(SyncHistoryService.ProviderOption::id)).toList()
                : List.<SyncHistoryService.ProviderOption>of();
        return Map.of("enabled",enabled,
                "providerIds",eligible.stream().map(SyncHistoryService.ProviderOption::id).toList(),
                "providers",eligible.stream().map(p->Map.of("id",p.id(),"name",p.name())).toList());
    }

    public record StartRequest(
            Long providerId,
            String requestKey,
            long deadlineAt) {
    }

    private long validatedDeadline(long deadline) {
    long now = System.currentTimeMillis();
    long maxDuration = 2 * 60 * 60 * 1000L;
    long clockTolerance = 60 * 1000L;

    if (deadline <= now) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_DEADLINE_EXPIRED"
        );
    }

    if (deadline > now + maxDuration + clockTolerance) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_DEADLINE_TOO_FAR"
        );
    }

    // Cho phep dung sai khi nhan yeu cau,
    // nhung Backend van gioi han toi da 2 gio.
    return Math.min(deadline, now + maxDuration);
}

@ExceptionHandler(ResponseStatusException.class)
public ResponseEntity<Map<String, String>> internalError(
        ResponseStatusException ex) {

    String reason = ex.getReason();

    String code = reason != null && Set.of(
            "SYNC_DEADLINE_EXPIRED",
            "SYNC_DEADLINE_TOO_FAR",
            "SYNC_INVALID_PROVIDER",
            "SYNC_INVALID_REQUEST_KEY",
            "SYNC_AUTO_DISABLED"
    ).contains(reason)
            ? reason
            : "HTTP_" + ex.getStatusCode().value();

    return ResponseEntity.status(ex.getStatusCode())
            .cacheControl(CacheControl.noStore())
            .body(Map.of("code", code));
}

@PostMapping("/start")
public ResponseEntity<ManualSyncService.Start> start(
        @RequestBody StartRequest body) {

    if (!automaticEnabled()) {
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "SYNC_AUTO_DISABLED"
        );
    }

    if (body.providerId() == null || body.providerId() <= 0) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_INVALID_PROVIDER"
        );
    }

    String expected = "auto:"
            + LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
            + ":" + body.providerId();

    if (!expected.equals(body.requestKey())) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_INVALID_REQUEST_KEY"
        );
    }

    long deadline = validatedDeadline(body.deadlineAt());

    var started = manual.startForWorker(
            body.providerId(),
            body.requestKey(),
            deadline
    );

    if (started.created()) {
        settings.recordAutoSyncRun(LocalDateTime.now());
    }

    return ResponseEntity.accepted()
            .cacheControl(CacheControl.noStore())
            .body(started);
}

@PostMapping("/manual-start")
public ResponseEntity<ManualSyncService.Start> manualStart(
        @RequestBody StartRequest body) {

    if (body.providerId() == null || body.providerId() <= 0) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_INVALID_PROVIDER"
        );
    }

    String key = body.requestKey();

    boolean validKey = key != null && (
            key.matches("manual:[a-z0-9:-]{1,120}")
            || key.matches(
                    "auto:[0-9]{4}-[0-9]{2}-[0-9]{2}:"
                            + body.providerId()
            )
    );

    if (!validKey) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SYNC_INVALID_REQUEST_KEY"
        );
    }

    long deadline = validatedDeadline(body.deadlineAt());

    return ResponseEntity.accepted()
            .cacheControl(CacheControl.noStore())
            .body(manual.startForWorker(
                    body.providerId(),
                    key,
                    deadline
            ));
}

    @GetMapping("/logs/{id}")
    public ResponseEntity<Map<String, Object>> status(
            @PathVariable Long id) {

        var state = new HashMap<>(logs.state(id));

        state.put("busy", runtime.busy(id));
        state.put("cancelling", runtime.cancelling(id));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(state);
    }

    @PostMapping("/logs/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(
            @PathVariable Long id) {

        logs.requestCancel(id);
        runtime.cancel(id);

        return status(id);
    }
}
