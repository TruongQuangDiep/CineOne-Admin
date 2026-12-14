package com.example.cineone_admin.sync;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class SyncStartupRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(SyncStartupRecovery.class);
    private final SyncLogService logs;
    private volatile boolean ready;

    public SyncStartupRecovery(SyncLogService logs) {
        this.logs = logs;
    }

    public boolean ready() {
        return ready;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverUnfinishedSyncs() {
        try {
            logs.failAllUnfinishedOnStartup();
            ready = true;
        } catch (RuntimeException ex) {
            LOG.error("Failed to recover unfinished PROCESSING sync logs on startup", ex);
        }
    }
}
