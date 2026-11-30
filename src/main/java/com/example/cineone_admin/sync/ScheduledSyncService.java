package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.dto.sync.SyncRequestDTO;
import com.example.cineone_admin.entity.DataProvider;
import com.example.cineone_admin.enums.ProviderEntityType;
import com.example.cineone_admin.enums.SyncMode;
import com.example.cineone_admin.repository.DataProviderRepository;
import com.example.cineone_admin.service.SystemSettingsService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class ScheduledSyncService {
    private static final Logger LOG = LoggerFactory.getLogger(ScheduledSyncService.class);
    static final Set<ProviderEntityType> FULL_ENTITIES = Set.of(
            ProviderEntityType.CINEMA_BRAND, ProviderEntityType.CINEMA,
            ProviderEntityType.ROOM, ProviderEntityType.SEAT,
            ProviderEntityType.FNB_ITEM, ProviderEntityType.SHOWTIME);

    private final DataProviderRepository providers;
    private final CinemaSyncAdapterFactory adapters;
    private final SyncLogService logs;
    private final CinemaSyncService sync;

    @Autowired(required = false)
    private SystemSettingsService systemSettingsService;

    public ScheduledSyncService(DataProviderRepository providers, CinemaSyncAdapterFactory adapters,
            SyncLogService logs, CinemaSyncService sync) {
        this.providers = providers;
        this.adapters = adapters;
        this.logs = logs;
        this.sync = sync;
    }

    @Scheduled(cron = "${cineone.sync.cron:0 0 2 * * *}", zone = "${cineone.sync.zone:Asia/Ho_Chi_Minh}")
    public List<SyncRunResult> syncAllActive() {
        return syncAllActive(LocalDateTime.now());
    }

    List<SyncRunResult> syncAllActive(LocalDateTime runAt) {
        if (systemSettingsService != null) {
            SystemSettingsDTO settings = systemSettingsService.getSettings();
            if (!settings.isAutoSyncEnabled()) {
                LOG.info("Skipping scheduled cinema sync because autoSyncEnabled is disabled in system settings");
                return List.of();
            }
            if (settings.getSyncIntervalMinutes() != SystemSettingsDTO.DAILY_AT_2AM_MODE) {
                LOG.info("Skipping 02:00 daily cron because interval mode ({} min) is active",
                        settings.getSyncIntervalMinutes());
                return List.of();
            }
        }
        return runAllActiveProviders(runAt);
    }

    List<SyncRunResult> runAllActiveProviders() {
        return runAllActiveProviders(LocalDateTime.now());
    }

    List<SyncRunResult> runAllActiveProviders(LocalDateTime runAt) {
        LOG.info("Starting scheduled cinema sync for all active providers");
        List<DataProvider> allProviders = providers.findAll(Sort.by("providerId"));
        if (systemSettingsService != null && runAt != null) {
            try {
                systemSettingsService.recordAutoSyncRun(runAt);
            } catch (RuntimeException ex) {
                LOG.error("Failed to persist lastAutoSyncAt {}; aborting scheduled sync run", runAt, ex);
                systemSettingsService.recordSyncFailure("đồng bộ tự động",
                        "Không thể lưu mốc thời gian đồng bộ tự động nên lượt đồng bộ chưa khởi chạy: " + ex.getMessage());
                throw ex;
            }
        }
        var request = new SyncRequestDTO(FULL_ENTITIES, SyncMode.FULL, null, null, null);
        List<SyncRunResult> results = new ArrayList<>();
        int startFailedCount = 0;
        int interruptedCount = 0;
        int skippedCount = 0;
        for (DataProvider provider : allProviders) {
            if (!"ACTIVE".equals(provider.getStatus()) || !adapters.supports(provider.getCode())) continue;
            Long logId;
            try {
                logId = logs.start(provider.getProviderId());
            } catch (SyncAlreadyRunningException ex) {
                skippedCount++;
                LOG.warn("Skipping scheduled sync for provider {}: {}", provider.getCode(), ex.getMessage());
                continue;
            } catch (RuntimeException ex) {
                startFailedCount++;
                LOG.error("Failed to create sync log for provider {}", provider.getCode(), ex);
                continue;
            }
            try {
                var result = sync.syncStarted(provider.getCode(), request, logId);
                results.add(result);
                LOG.info("Finished scheduled sync {} for provider {}: status={}, success={}, failed={}",
                        logId, provider.getCode(), result.status(), result.success(), result.failed());
            } catch (RuntimeException ex) {
                interruptedCount++;
                LOG.error("Scheduled sync {} for provider {} interrupted", logId, provider.getCode(), ex);
                try {
                    logs.failUnfinished(logId);
                } catch (RuntimeException failEx) {
                    LOG.error("Failed to update interrupted sync log {} for provider {}: {}",
                            logId, provider.getCode(), failEx.getMessage(), failEx);
                }
            }
        }
        int failedWithoutResult = startFailedCount + interruptedCount;
        LOG.info("Completed scheduled cinema sync run (completed={}, failedToRun={}, skipped={})",
                results.size(), failedWithoutResult, skippedCount);
        if (systemSettingsService != null && (!results.isEmpty() || failedWithoutResult > 0 || skippedCount > 0)) {
            systemSettingsService.recordBatchSyncNotification(results, failedWithoutResult, skippedCount);
        }
        return List.copyOf(results);
    }
}
