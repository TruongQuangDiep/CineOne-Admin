package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.sync.SyncRequestDTO;
import com.example.cineone_admin.entity.DataProvider;
import com.example.cineone_admin.enums.ProviderEntityType;
import com.example.cineone_admin.enums.SyncMode;
import com.example.cineone_admin.repository.DataProviderRepository;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduledSyncServiceTests {
    private static DataProvider provider(Long id, String code, String status) {
        var p = new DataProvider();
        p.setProviderId(id);
        p.setCode(code);
        p.setName(code);
        p.setProviderType("CINEMA");
        p.setStatus(status);
        return p;
    }

    @Test
    void syncsOnlyActiveSupportedProvidersInOrder() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var cgv = provider(1L, "CGV", "ACTIVE");
        var tmdb = provider(2L, "TMDB", "ACTIVE");
        var lotte = provider(3L, "LOTTE", "INACTIVE");
        var beta = provider(4L, "BETA", "ACTIVE");

        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(cgv, tmdb, lotte, beta));
        when(adapters.supports("CGV")).thenReturn(true);
        when(adapters.supports("TMDB")).thenReturn(false);
        when(adapters.supports("LOTTE")).thenReturn(true);
        when(adapters.supports("BETA")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(logs.start(4L)).thenReturn(104L);

        var expectedRequest = new SyncRequestDTO(EnumSet.of(
                ProviderEntityType.CINEMA_BRAND, ProviderEntityType.CINEMA,
                ProviderEntityType.ROOM, ProviderEntityType.SEAT,
                ProviderEntityType.FNB_ITEM, ProviderEntityType.SHOWTIME),
                SyncMode.FULL, null, null, null);
        var cgvResult = new SyncRunResult(101L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 14), 10, 10, 0, 50, List.of());
        var betaResult = new SyncRunResult(104L, "BETA", "SUCCESS", LocalDate.of(2026, 11, 14), 8, 8, 0, 40, List.of());
        when(sync.syncStarted("CGV", expectedRequest, 101L)).thenReturn(cgvResult);
        when(sync.syncStarted("BETA", expectedRequest, 104L)).thenReturn(betaResult);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        var results = scheduler.syncAllActive();

        assertEquals(List.of(cgvResult, betaResult), results);
        InOrder order = inOrder(logs, sync);
        order.verify(logs).start(1L);
        order.verify(sync).syncStarted("CGV", expectedRequest, 101L);
        order.verify(logs).start(4L);
        order.verify(sync).syncStarted("BETA", expectedRequest, 104L);
        verify(logs, never()).start(2L);
        verify(logs, never()).start(3L);
    }

    @Test
    void continuesWhenOneProviderIsAlreadyRunningOrInterrupted() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var cgv = provider(1L, "CGV", "ACTIVE");
        var beta = provider(2L, "BETA", "ACTIVE");
        var megags = provider(3L, "MEGAGS", "ACTIVE");

        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(cgv, beta, megags));
        when(adapters.supports(anyString())).thenReturn(true);
        when(logs.start(1L)).thenThrow(new SyncAlreadyRunningException());
        when(logs.start(2L)).thenReturn(202L);
        when(logs.start(3L)).thenReturn(203L);
        when(sync.syncStarted(eq("BETA"), any(), eq(202L))).thenThrow(new IllegalStateException("interrupted"));
        var megagsResult = new SyncRunResult(203L, "MEGAGS", "SUCCESS", LocalDate.of(2026, 11, 14), 5, 5, 0, 30, List.of());
        when(sync.syncStarted(eq("MEGAGS"), any(), eq(203L))).thenReturn(megagsResult);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        var results = scheduler.syncAllActive();

        assertEquals(List.of(megagsResult), results);
        verify(logs).failUnfinished(202L);
        verify(logs, never()).failUnfinished(203L);
    }

    @Test
    void schedulesDailyAtTwoAmVietnamTime() throws NoSuchMethodException {
        var method = LocalSyncScheduler.class.getDeclaredMethod("runDailySync");
        var scheduled = method.getAnnotation(Scheduled.class);
        assertNotNull(scheduled);
        assertEquals("${cineone.sync.cron:0 0 2 * * *}", scheduled.cron());
        assertEquals("${cineone.sync.zone:Asia/Ho_Chi_Minh}", scheduled.zone());

        var cron = CronExpression.parse("0 0 2 * * *");
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var beforeTwoAm = ZonedDateTime.of(2026, 11, 14, 1, 59, 59, 0, zone);
        var atTwoAm = cron.next(beforeTwoAm);
        assertEquals(ZonedDateTime.of(2026, 11, 14, 2, 0, 0, 0, zone), atTwoAm);
        assertEquals(ZonedDateTime.of(2026, 11, 15, 2, 0, 0, 0, zone), cron.next(atTwoAm));

        var sync = mock(ScheduledSyncService.class);
        new LocalSyncScheduler(sync).runDailySync();
        verify(sync).syncAllActive();
    }

    @Test
    void skipsDailyCronWhenIntervalModeIsSelected() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = mock(com.example.cineone_admin.service.SystemSettingsService.class);
        when(settingsService.getSettings()).thenReturn(
                new com.example.cineone_admin.dto.settings.SystemSettingsDTO("hotro@cineone.com", true, 360, true));

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        var results = scheduler.syncAllActive();

        assertTrue(results.isEmpty());
        verifyNoInteractions(providers, logs, sync);
    }

    @Test
    void skipsDailyCronWhenAutoSyncIsDisabled() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = mock(com.example.cineone_admin.service.SystemSettingsService.class);
        when(settingsService.getSettings()).thenReturn(
                new com.example.cineone_admin.dto.settings.SystemSettingsDTO(
                        "hotro@cineone.com", false,
                        com.example.cineone_admin.dto.settings.SystemSettingsDTO.DAILY_AT_2AM_MODE, true));

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        var results = scheduler.syncAllActive();

        assertTrue(results.isEmpty());
        verifyNoInteractions(providers, logs, sync);
    }

    @Test
    void reportsBatchErrorWhenOneProviderSucceedsAndAnotherFailsToCreateSyncLog() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = new com.example.cineone_admin.service.SystemSettingsService(
                mock(com.example.cineone_admin.repository.ProviderSyncLogRepository.class),
                mock(com.example.cineone_admin.repository.UserRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
        org.springframework.test.util.ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"),
                        "cineone-test-batch-err-" + java.util.UUID.randomUUID() + ".json").toString());

        var providerA = provider(1L, "CGV", "ACTIVE");
        var providerB = provider(2L, "BETA", "ACTIVE");
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(providerA, providerB));
        when(adapters.supports("CGV")).thenReturn(true);
        when(adapters.supports("BETA")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(logs.start(2L)).thenThrow(new IllegalStateException("DB error while creating sync log"));
        var resA = new SyncRunResult(101L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 10, 10, 0, 50, List.of());
        when(sync.syncStarted(eq("CGV"), any(), eq(101L))).thenReturn(resA);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        var results = scheduler.runAllActiveProviders(LocalDateTime.of(2026, 11, 30, 2, 0));

        assertEquals(List.of(resA), results);
        var notification = settingsService.getVisibleSyncNotification();
        assertNotNull(notification);
        assertEquals("PARTIAL", notification.getStatus());
        assertTrue(notification.getTitle().contains("có lỗi"));
        assertTrue(notification.getSummary().contains("1 thành công, 1 thất bại, 0 bị bỏ qua"));
    }

    @Test
    void distinguishesSkippedAlreadyRunningProviderFromLogCreationFailure() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = new com.example.cineone_admin.service.SystemSettingsService(
                mock(com.example.cineone_admin.repository.ProviderSyncLogRepository.class),
                mock(com.example.cineone_admin.repository.UserRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
        org.springframework.test.util.ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"),
                        "cineone-test-batch-skip-" + java.util.UUID.randomUUID() + ".json").toString());

        var providerA = provider(1L, "CGV", "ACTIVE");
        var providerB = provider(2L, "BETA", "ACTIVE");
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(providerA, providerB));
        when(adapters.supports("CGV")).thenReturn(true);
        when(adapters.supports("BETA")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(logs.start(2L)).thenThrow(new SyncAlreadyRunningException());
        var resA = new SyncRunResult(101L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 10, 10, 0, 50, List.of());
        when(sync.syncStarted(eq("CGV"), any(), eq(101L))).thenReturn(resA);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        scheduler.runAllActiveProviders(LocalDateTime.of(2026, 11, 30, 2, 0));

        var notification = settingsService.getVisibleSyncNotification();
        assertNotNull(notification);
        assertEquals("PARTIAL", notification.getStatus());
        assertTrue(notification.getTitle().contains("bị bỏ qua"));
        assertTrue(notification.getSummary().contains("1 thành công, 0 thất bại, 1 bị bỏ qua"));
    }

    @Test
    void reportsBatchNotificationEvenWhenNoProviderCouldStart() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = new com.example.cineone_admin.service.SystemSettingsService(
                mock(com.example.cineone_admin.repository.ProviderSyncLogRepository.class),
                mock(com.example.cineone_admin.repository.UserRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
        org.springframework.test.util.ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"),
                        "cineone-test-batch-none-" + java.util.UUID.randomUUID() + ".json").toString());

        var providerA = provider(1L, "CGV", "ACTIVE");
        var providerB = provider(2L, "BETA", "ACTIVE");
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(providerA, providerB));
        when(adapters.supports("CGV")).thenReturn(true);
        when(adapters.supports("BETA")).thenReturn(true);
        when(logs.start(1L)).thenThrow(new IllegalStateException("lock error"));
        when(logs.start(2L)).thenThrow(new SyncAlreadyRunningException());

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        var results = scheduler.runAllActiveProviders(LocalDateTime.of(2026, 11, 30, 2, 0));

        assertTrue(results.isEmpty());
        var notification = settingsService.getVisibleSyncNotification();
        assertNotNull(notification);
        assertEquals("FAILED", notification.getStatus());
        assertTrue(notification.getSummary().contains("0 thành công, 1 thất bại, 1 bị bỏ qua"));
    }

    @Test
    void dailyCronRecordsFailureNotificationWhenPersistingAutoSyncTimestampFails() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = spy(new com.example.cineone_admin.service.SystemSettingsService(
                mock(com.example.cineone_admin.repository.ProviderSyncLogRepository.class),
                mock(com.example.cineone_admin.repository.UserRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder()));
        org.springframework.test.util.ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"),
                        "cineone-test-cron-fail-" + java.util.UUID.randomUUID() + ".json").toString());

        LocalDateTime twoAm = LocalDateTime.of(2026, 11, 30, 2, 0);
        doThrow(new com.example.cineone_admin.exception.BusinessException("Disk read-only"))
                .when(settingsService).recordAutoSyncRun(twoAm);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(provider(1L, "CGV", "ACTIVE")));

        assertThrows(com.example.cineone_admin.exception.BusinessException.class,
                () -> scheduler.syncAllActive(twoAm));

        verifyNoInteractions(logs, sync);
        var notification = settingsService.getVisibleSyncNotification();
        assertNotNull(notification);
        assertEquals("FAILED", notification.getStatus());
        assertTrue(notification.getSummary().contains("Không thể lưu mốc thời gian đồng bộ tự động"));
        assertTrue(notification.getSummary().contains("Disk read-only"));
    }

    @Test
    void continuesSyncingRemainingProvidersWhenFailUnfinishedThrowsException() {
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        var settingsService = new com.example.cineone_admin.service.SystemSettingsService(
                mock(com.example.cineone_admin.repository.ProviderSyncLogRepository.class),
                mock(com.example.cineone_admin.repository.UserRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
        org.springframework.test.util.ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"),
                        "cineone-test-fail-unfinished-" + java.util.UUID.randomUUID() + ".json").toString());

        var providerA = provider(1L, "CGV", "ACTIVE");
        var providerB = provider(2L, "BETA", "ACTIVE");
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(providerA, providerB));
        when(adapters.supports("CGV")).thenReturn(true);
        when(adapters.supports("BETA")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(logs.start(2L)).thenReturn(202L);
        when(sync.syncStarted(eq("CGV"), any(), eq(101L))).thenThrow(new IllegalStateException("sync interrupted"));
        doThrow(new RuntimeException("DB timeout updating failed log")).when(logs).failUnfinished(101L);
        var resB = new SyncRunResult(202L, "BETA", "SUCCESS", LocalDate.of(2026, 11, 30), 6, 6, 0, 45, List.of());
        when(sync.syncStarted(eq("BETA"), any(), eq(202L))).thenReturn(resB);

        var scheduler = new ScheduledSyncService(providers, adapters, logs, sync);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "systemSettingsService", settingsService);

        var results = scheduler.runAllActiveProviders(LocalDateTime.of(2026, 11, 30, 2, 0));

        assertEquals(List.of(resB), results);
        verify(logs).failUnfinished(101L);
        verify(logs, never()).failUnfinished(202L);
        var notification = settingsService.getVisibleSyncNotification();
        assertNotNull(notification);
        assertEquals("PARTIAL", notification.getStatus());
        assertTrue(notification.getSummary().contains("1 thành công, 1 thất bại, 0 bị bỏ qua"));
    }
}
