package com.example.cineone_admin.controller;

import com.example.cineone_admin.dto.settings.SyncNotificationDTO;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.service.SystemSettingsService;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SettingsControllerTests {

    private SystemSettingsService settingsService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        settingsService = mock(SystemSettingsService.class);
        var controller = new SettingsController(settingsService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void getSettingsExposesSyncNotificationWhenEnabledAndHidesWhenDisabled() throws Exception {
        var auth = new UsernamePasswordAuthenticationToken("admin@cineone.com", "N/A");
        when(settingsService.getSettings()).thenReturn(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));
        when(settingsService.getLatestSyncLog()).thenReturn(null);
        var notification = new SyncNotificationDTO("notif-1", "Đồng bộ tự động hoàn tất thành công",
                "Đã xử lý 2 nhà cung cấp: 2 thành công, 0 thất bại, 0 bị bỏ qua.", "SUCCESS",
                LocalDateTime.of(2026, 11, 30, 15, 0));
        when(settingsService.getVisibleSyncNotification()).thenReturn(notification);

        mockMvc.perform(get("/settings").principal(auth))
                .andExpect(status().isOk())
                .andExpect(view().name("settings/index"))
                .andExpect(model().attribute("syncNotification", notification));

        when(settingsService.getVisibleSyncNotification()).thenReturn(null);

        mockMvc.perform(get("/settings").principal(auth))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("syncNotification"));
    }

    @Test
    void dismissSyncNotificationPassesNotificationIdToService() throws Exception {
        mockMvc.perform(post("/settings/notifications/dismiss")
                        .param("notificationId", "notif-A"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/settings"));

        verify(settingsService).dismissSyncNotification("notif-A");
    }

    @Test
    void changePasswordRedirectsWithPasswordErrorMessageWhenUtf8LimitExceeded() throws Exception {
        var auth = new UsernamePasswordAuthenticationToken("admin@cineone.com", "N/A");
        doThrow(new BusinessException("Mật khẩu mới không được vượt quá 72 byte UTF-8 (hiện tại 75 byte)."))
                .when(settingsService).changeAdminPassword(anyString(), anyString(), anyString(), anyString());

        String longVietnamese = "ệ".repeat(25);
        mockMvc.perform(post("/settings/password")
                        .principal(auth)
                        .param("currentPassword", "oldPass123")
                        .param("newPassword", longVietnamese)
                        .param("confirmPassword", longVietnamese))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/settings"))
                .andExpect(flash().attribute("passwordErrorMessage", containsString("72 byte UTF-8")));
    }
}
