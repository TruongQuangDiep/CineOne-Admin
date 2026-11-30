package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.settings.SyncNotificationDTO;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.repository.ProviderSyncLogRepository;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.sync.SyncRunResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SystemSettingsServiceTests {

    @TempDir
    Path tempDir;

    @Mock
    private ProviderSyncLogRepository providerSyncLogRepository;

    @Mock
    private UserRepository userRepository;

    private PasswordEncoder passwordEncoder;
    private SystemSettingsService service;
    private Path settingsFile;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        service = new SystemSettingsService(
                providerSyncLogRepository,
                userRepository,
                passwordEncoder
        );
        settingsFile = tempDir.resolve("system-settings.json");
        ReflectionTestUtils.setField(service, "settingsFilePath", settingsFile.toString());
    }

    @Test
    void getSettingsReturnsDefaultsWhenFileDoesNotExist() {
        SystemSettingsDTO dto = service.getSettings();
        assertEquals("hotro@cineone.com", dto.getContactEmail());
        assertTrue(dto.isAutoSyncEnabled());
        assertEquals(SystemSettingsDTO.DAILY_AT_2AM_MODE, dto.getSyncIntervalMinutes());
        assertTrue(dto.isNotifyOnSync());
    }

    @Test
    void saveSettingsPersistsAtomicallyWithoutLeavingTempFiles() throws IOException {
        SystemSettingsDTO input = new SystemSettingsDTO(
                "support@cineone.vn",
                false,
                60,
                false
        );

        service.saveSettings(input);
        SystemSettingsDTO reloaded = service.getSettings();

        assertEquals("support@cineone.vn", reloaded.getContactEmail());
        assertFalse(reloaded.isAutoSyncEnabled());
        assertEquals(60, reloaded.getSyncIntervalMinutes());
        assertFalse(reloaded.isNotifyOnSync());

        try (Stream<Path> files = Files.list(tempDir)) {
            List<String> names = files.map(p -> p.getFileName().toString()).toList();
            assertEquals(List.of("system-settings.json"), names);
        }
    }

    @Test
    void corruptedSettingsFileDoesNotReEnableAutoSync() throws IOException {
        Files.writeString(settingsFile, "{ invalid json !!!", StandardCharsets.UTF_8);

        SystemSettingsDTO dto = service.getSettings();

        assertFalse(dto.isAutoSyncEnabled());
    }

    @Test
    void saveSettingsRejectsInvalidEmail() {
        SystemSettingsDTO input = new SystemSettingsDTO();
        input.setContactEmail("not-an-email");
        assertThrows(BusinessException.class, () -> service.saveSettings(input));
    }

    @Test
    void syncNotificationShownOnlyWhenNotifyOnSyncIsEnabled() {
        var run = new SyncRunResult(10L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 5, 5, 0, 78487, List.of());
        service.recordSyncResult(run);

        SyncNotificationDTO visible = service.getVisibleSyncNotification();
        assertNotNull(visible);
        assertEquals("SUCCESS", visible.getStatus());
        assertTrue(visible.getTitle().contains("CGV"));
        assertTrue(visible.getSummary().contains("1 phút 18 giây"));

        service.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 30, false));
        assertNull(service.getVisibleSyncNotification());

        service.saveSettings(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));
        assertNotNull(service.getVisibleSyncNotification());
    }

    @Test
    void dismissSyncNotificationOnlyDismissesMatchingNotificationId() {
        var runA = new SyncRunResult(10L, "CGV", "SUCCESS", LocalDate.of(2026, 11, 30), 5, 5, 0, 100, List.of());
        service.recordSyncResult(runA);
        SyncNotificationDTO notificationA = service.getVisibleSyncNotification();
        assertNotNull(notificationA);
        assertNotNull(notificationA.getId());

        // Hệ thống phát thông báo B trong lúc admin vẫn đang xem thông báo A
        var runB = new SyncRunResult(11L, "BETA", "SUCCESS", LocalDate.of(2026, 11, 30), 8, 8, 0, 120, List.of());
        service.recordSyncResult(runB);
        SyncNotificationDTO notificationB = service.getVisibleSyncNotification();
        assertNotNull(notificationB);
        assertNotEquals(notificationA.getId(), notificationB.getId());

        // Admin bấm ẩn thông báo A -> thông báo B vẫn phải hiển thị
        assertFalse(service.dismissSyncNotification(notificationA.getId()));
        SyncNotificationDTO stillVisible = service.getVisibleSyncNotification();
        assertNotNull(stillVisible);
        assertEquals(notificationB.getId(), stillVisible.getId());
        assertTrue(stillVisible.getTitle().contains("BETA"));

        // Admin bấm ẩn đúng thông báo B -> thông báo B mới bị ẩn
        assertTrue(service.dismissSyncNotification(notificationB.getId()));
        assertNull(service.getVisibleSyncNotification());
    }

    @Test
    void changeAdminPasswordValidatesCurrentAndUpdatesHash() {
        User admin = new User();
        admin.setEmail("admin@cineone.com");
        admin.setFullName("Admin");
        admin.setPasswordHash(passwordEncoder.encode("oldPass123"));

        when(userRepository.findByEmail("admin@cineone.com")).thenReturn(Optional.of(admin));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThrows(BusinessException.class, () ->
                service.changeAdminPassword("admin@cineone.com", "wrongPass", "newPass123", "newPass123"));

        service.changeAdminPassword("admin@cineone.com", "oldPass123", "newPass123", "newPass123");

        assertTrue(passwordEncoder.matches("newPass123", admin.getPasswordHash()));
        verify(userRepository).save(admin);
    }

    @Test
    void changeAdminPasswordRejectsVietnamesePasswordExceeding72Utf8Bytes() {
        String vietnamesePassword = "ệ".repeat(25); // 25 ký tự nhưng 75 byte UTF-8
        assertEquals(75, vietnamesePassword.getBytes(StandardCharsets.UTF_8).length);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                service.changeAdminPassword("admin@cineone.com", "oldPass123", vietnamesePassword, vietnamesePassword));

        assertTrue(ex.getMessage().contains("72 byte UTF-8"));
    }
}
