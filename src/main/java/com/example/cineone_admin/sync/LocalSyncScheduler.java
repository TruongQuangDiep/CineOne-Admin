package com.example.cineone_admin.sync;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "cineone.sync.java-scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class LocalSyncScheduler {

    private final ScheduledSyncService sync;

    public LocalSyncScheduler(ScheduledSyncService sync) {
        this.sync = sync;
    }

    @Scheduled(
            cron = "${cineone.sync.cron:0 0 2 * * *}",
            zone = "${cineone.sync.zone:Asia/Ho_Chi_Minh}"
    )
    public void runDailySync() {
        sync.syncAllActive();
    }
}
