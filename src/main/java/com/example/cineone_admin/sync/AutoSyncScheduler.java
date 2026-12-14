package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.service.SystemSettingsService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Bộ lập lịch đồng bộ tự động theo chu kỳ đọc cấu hình từ trang Cài đặt hệ thống (/settings).
 * Dùng chung mốc lastAutoSyncAt với lượt cron 02:00 hằng ngày, và hoàn toàn độc lập với các lượt
 * đồng bộ thủ công riêng lẻ của từng nhà cung cấp.
 */
@Component
@ConditionalOnProperty(
    name = "cineone.sync.java-scheduler-enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class AutoSyncScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(AutoSyncScheduler.class);

    private final SystemSettingsService systemSettingsService;
    private final ScheduledSyncService scheduledSyncService;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile LocalDateTime lastAutoSyncAt;

    public AutoSyncScheduler(SystemSettingsService systemSettingsService,
                             ScheduledSyncService scheduledSyncService) {
        this.systemSettingsService = systemSettingsService;
        this.scheduledSyncService = scheduledSyncService;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void pollAndRunIfDue() {
        pollAndRunIfDue(LocalDateTime.now());
    }

    void pollAndRunIfDue(LocalDateTime now) {
        SystemSettingsDTO settings = systemSettingsService.getSettings();
        if (!settings.isAutoSyncEnabled()) {
            return;
        }
        // Chế độ hằng ngày lúc 02:00 sáng được đảm nhiệm bởi LocalSyncScheduler.
        if (settings.getSyncIntervalMinutes() == SystemSettingsDTO.DAILY_AT_2AM_MODE) {
            return;
        }

        int intervalMinutes = Math.max(15, settings.getSyncIntervalMinutes());
        LocalDateTime referenceTime = resolveLastAutoSyncTime(settings);
        if (referenceTime != null) {
            long elapsedMinutes = Duration.between(referenceTime, now).toMinutes();
            if (elapsedMinutes < intervalMinutes) {
                return;
            }
        }

        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            LOG.info("Auto-sync interval ({} min) reached; triggering runAllActiveProviders()", intervalMinutes);
            scheduledSyncService.runAllActiveProviders(now);
            lastAutoSyncAt = now;
        } catch (RuntimeException ex) {
            LOG.error("Auto-sync run failed before completion; keeping previous lastAutoSyncAt for retry", ex);
        } finally {
            running.set(false);
        }
    }

    private LocalDateTime resolveLastAutoSyncTime(SystemSettingsDTO settings) {
        LocalDateTime persisted = parseIsoTime(settings.getLastAutoSyncAt());
        if (lastAutoSyncAt == null) {
            return persisted;
        }
        if (persisted == null) {
            return lastAutoSyncAt;
        }
        return persisted.isAfter(lastAutoSyncAt) ? persisted : lastAutoSyncAt;
    }

    private LocalDateTime parseIsoTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim());
        } catch (DateTimeParseException ex) {
            LOG.warn("Không thể parse lastAutoSyncAt '{}': {}", value, ex.getMessage());
            return null;
        }
    }
}
