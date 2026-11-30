package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.entity.DataProvider;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.repository.DataProviderRepository;
import com.example.cineone_admin.repository.ProviderSyncLogRepository;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.service.SystemSettingsService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutoSyncSchedulerTests {

    @TempDir
    Path tempDir;

    private static DataProvider activeProvider(Long id, String code) {
        var p = new DataProvider();
        p.setProviderId(id);
        p.setCode(code);
        p.setName(code);
        p.setProviderType("CINEMA");
        p.setStatus("ACTIVE");
        return p;
    }

    @Test
    void skipsWhenAutoSyncDisabled() {
        var settingsService = mock(SystemSettingsService.class);
        var scheduledSync = mock(ScheduledSyncService.class);
        when(settingsService.getSettings()).thenReturn(new SystemSettingsDTO("hotro@cineone.com", false, 30, true));

        var scheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        scheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 0));

        verify(scheduledSync, never()).runAllActiveProviders(any());
    }

    @Test
    void skipsWhenDailyAt2AmModeIsSelected() {
        var settingsService = mock(SystemSettingsService.class);
        var scheduledSync = mock(ScheduledSyncService.class);
        when(settingsService.getSettings()).thenReturn(
                new SystemSettingsDTO("hotro@cineone.com", true, SystemSettingsDTO.DAILY_AT_2AM_MODE, true));

        var scheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        scheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 0));

        verify(scheduledSync, never()).runAllActiveProviders(any());
    }

    @Test
    void skipsWhenAutoSyncIntervalNotElapsedYet() {
        var settingsService = mock(SystemSettingsService.class);
        var scheduledSync = mock(ScheduledSyncService.class);
        var dto = new SystemSettingsDTO("hotro@cineone.com", true, 30, true);
        dto.setLastAutoSyncAt(LocalDateTime.of(2026, 11, 30, 13, 45).toString());
        when(settingsService.getSettings()).thenReturn(dto);

        var scheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        scheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 0));

        verify(scheduledSync, never()).runAllActiveProviders(any());
    }

    @Test
    void triggersAutoSyncBasedOnLastAutoSyncOnlyIgnoringManualSingleProviderSync() {
        var settingsService = mock(SystemSettingsService.class);
        var scheduledSync = mock(ScheduledSyncService.class);
        var dto = new SystemSettingsDTO("hotro@cineone.com", true, 30, true);
        dto.setLastAutoSyncAt(LocalDateTime.of(2026, 11, 30, 13, 20).toString());
        when(settingsService.getSettings()).thenReturn(dto);

        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 14, 0);
        var scheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        scheduler.pollAndRunIfDue(now);

        verify(settingsService, never()).getLatestSyncLog();
        verify(scheduledSync, times(1)).runAllActiveProviders(now);
    }

    @Test
    void switchingFromDailyCronAt2AmToSixHourIntervalWaitsUntil8Am() {
        var settingsService = new SystemSettingsService(
                mock(ProviderSyncLogRepository.class),
                mock(UserRepository.class),
                new BCryptPasswordEncoder()
        );
        ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                tempDir.resolve("system-settings.json").toString());

        var providers = mock(DataProviderRepository.class);
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of());
        var scheduledSync = spy(new ScheduledSyncService(
                providers,
                mock(CinemaSyncAdapterFactory.class),
                mock(SyncLogService.class),
                mock(CinemaSyncService.class)
        ));
        ReflectionTestUtils.setField(scheduledSync, "systemSettingsService", settingsService);

        // 1. Lượt cron hằng ngày chạy lúc 02:00
        LocalDateTime twoAm = LocalDateTime.of(2026, 11, 30, 2, 0);
        scheduledSync.syncAllActive(twoAm);
        verify(scheduledSync, times(1)).runAllActiveProviders(twoAm);

        // 2. Lúc 02:05, admin đổi sang chu kỳ 6 giờ (360 phút)
        settingsService.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 360, true));

        // 3. Các lượt kiểm tra trước 08:00 không được chạy lại
        var autoScheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 2, 6));
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 7, 59));
        verify(scheduledSync, times(1)).runAllActiveProviders(any());

        // 4. Đúng 08:00 (đủ 6 giờ từ mốc 02:00), mới chạy lại
        LocalDateTime eightAm = LocalDateTime.of(2026, 11, 30, 8, 0);
        autoScheduler.pollAndRunIfDue(eightAm);
        verify(scheduledSync, times(1)).runAllActiveProviders(eightAm);
    }

    @Test
    void retriesImmediatelyAfterTimestampSaveFailureAndWaitsFullIntervalAfterSuccess() {
        var settingsService = spy(new SystemSettingsService(
                mock(ProviderSyncLogRepository.class),
                mock(UserRepository.class),
                new BCryptPasswordEncoder()
        ));
        ReflectionTestUtils.setField(settingsService, "settingsFilePath",
                tempDir.resolve("retry-settings.json").toString());
        settingsService.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));

        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        when(providers.findAll(Sort.by("providerId"))).thenReturn(List.of(activeProvider(1L, "CGV")));
        when(adapters.supports("CGV")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(sync.syncStarted(eq("CGV"), any(), eq(101L))).thenReturn(
                new SyncRunResult(101L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 5, 5, 0, 20, List.of()));

        var scheduledSync = new ScheduledSyncService(providers, adapters, logs, sync);
        ReflectionTestUtils.setField(scheduledSync, "systemSettingsService", settingsService);

        // Lần ghi mốc đầu tiên thất bại (ví dụ lỗi quyền ghi file)
        LocalDateTime firstDue = LocalDateTime.of(2026, 11, 30, 14, 0);
        doThrow(new BusinessException("Permission denied"))
                .when(settingsService).recordAutoSyncRun(firstDue);

        var autoScheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        autoScheduler.pollAndRunIfDue(firstDue);

        // Chưa có nhà cung cấp nào chạy khi ghi mốc thất bại
        verify(logs, never()).start(anyLong());
        verify(sync, never()).syncStarted(anyString(), any(), anyLong());

        // Quyền ghi được khôi phục: lần kiểm tra kế tiếp lúc 14:01 phải chạy được ngay
        LocalDateTime retryTime = LocalDateTime.of(2026, 11, 30, 14, 1);
        autoScheduler.pollAndRunIfDue(retryTime);
        verify(logs, times(1)).start(1L);

        // Sau khi chạy thành công lúc 14:01, các lần kiểm tra trước 14:31 phải chờ đúng chu kỳ 30 phút
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 2));
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 30));
        verify(logs, times(1)).start(1L);

        // Đúng 14:31 mới chạy lượt kế tiếp
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 31));
        verify(logs, times(2)).start(1L);
    }

    @Test
    void abortsRunAndPreservesCorruptedFileWhenSettingsBecomeCorruptedBeforeRecordingRun() throws IOException {
        Path settingsFile = tempDir.resolve("corrupted-mid-run.json");
        var settingsService = new SystemSettingsService(
                mock(ProviderSyncLogRepository.class),
                mock(UserRepository.class),
                new BCryptPasswordEncoder()
        );
        ReflectionTestUtils.setField(settingsService, "settingsFilePath", settingsFile.toString());
        settingsService.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));

        String corruptedPayload = "{ corrupted json before recordAutoSyncRun !!!";
        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        when(providers.findAll(Sort.by("providerId"))).thenAnswer(inv -> {
            // File cấu hình bị hỏng sau bước kiểm tra lịch nhưng trước lúc lưu mốc
            Files.writeString(settingsFile, corruptedPayload, StandardCharsets.UTF_8);
            return List.of(activeProvider(1L, "CGV"));
        });

        var scheduledSync = new ScheduledSyncService(providers, adapters, logs, sync);
        ReflectionTestUtils.setField(scheduledSync, "systemSettingsService", settingsService);

        var autoScheduler = new AutoSyncScheduler(settingsService, scheduledSync);
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 0));

        // Không nhà cung cấp nào được chạy và file hỏng giữ nguyên không bị ghi đè
        verifyNoInteractions(logs, sync);
        assertEquals(corruptedPayload, Files.readString(settingsFile, StandardCharsets.UTF_8));
    }

    @Test
    void preservesPreviousTimestampWhenProvidersFindAllFailsAndRetriesOnRecovery() {
        Path settingsFile = tempDir.resolve("db-recovery-settings.json");
        var settingsService = spy(new SystemSettingsService(
                mock(ProviderSyncLogRepository.class),
                mock(UserRepository.class),
                new BCryptPasswordEncoder()
        ));
        ReflectionTestUtils.setField(settingsService, "settingsFilePath", settingsFile.toString());

        LocalDateTime previousRun = LocalDateTime.of(2026, 11, 30, 13, 0);
        settingsService.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));
        settingsService.recordAutoSyncRun(previousRun);

        var providers = mock(DataProviderRepository.class);
        var adapters = mock(CinemaSyncAdapterFactory.class);
        var logs = mock(SyncLogService.class);
        var sync = mock(CinemaSyncService.class);
        when(adapters.supports("CGV")).thenReturn(true);
        when(logs.start(1L)).thenReturn(101L);
        when(sync.syncStarted(eq("CGV"), any(), eq(101L))).thenReturn(
                new SyncRunResult(101L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 4, 4, 0, 15, List.of()));

        // Lần đầu providers.findAll() lỗi DB, các lần sau phục hồi bình thường
        when(providers.findAll(Sort.by("providerId")))
                .thenThrow(new RuntimeException("Database connection lost"))
                .thenReturn(List.of(activeProvider(1L, "CGV")));

        var scheduledSync = new ScheduledSyncService(providers, adapters, logs, sync);
        ReflectionTestUtils.setField(scheduledSync, "systemSettingsService", settingsService);

        var autoScheduler = new AutoSyncScheduler(settingsService, scheduledSync);

        // 14:00: DB lỗi -> giữ nguyên mốc cũ 13:00, chưa chạy nhà cung cấp nào
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 0));
        assertEquals(previousRun.toString(), settingsService.getSettings().getLastAutoSyncAt());
        verify(logs, never()).start(anyLong());

        // 14:01: DB phục hồi -> chạy ngay lập tức và cập nhật mốc thành 14:01
        LocalDateTime recoveryTime = LocalDateTime.of(2026, 11, 30, 14, 1);
        autoScheduler.pollAndRunIfDue(recoveryTime);
        verify(logs, times(1)).start(1L);
        assertEquals(recoveryTime.toString(), settingsService.getSettings().getLastAutoSyncAt());

        // Sau đó phải chờ đúng chu kỳ 30 phút (trước 14:31 không chạy lại)
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 2));
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 30));
        verify(logs, times(1)).start(1L);

        // 14:31: đủ 30 phút -> chạy lượt tiếp theo
        autoScheduler.pollAndRunIfDue(LocalDateTime.of(2026, 11, 30, 14, 31));
        verify(logs, times(2)).start(1L);
    }
}
