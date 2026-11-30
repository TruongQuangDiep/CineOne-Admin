package com.example.cineone_admin.controller;

import com.example.cineone_admin.dto.settings.SyncNotificationDTO;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.service.SystemSettingsService;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Controller;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminNotificationAdviceTests {

    private SystemSettingsService settingsService;
    private MockMvc mockMvc;

    @RestController
    static class DummyMobileApiController {
        @GetMapping("/api/v1/ping")
        public Map<String, String> ping() {
            return Map.of("status", "ok");
        }
    }

    @Controller
    static class DummyAdminController {
        @GetMapping("/dashboard")
        public String dashboard() {
            return "dashboard/index";
        }

        @GetMapping(value = "/sync-logs/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
        @ResponseBody
        public Map<String, Object> pollSyncLog(@PathVariable Long id) {
            return Map.of("id", id, "status", "PROCESSING");
        }

        @GetMapping("/payments/{id}")
        public String paymentDetail(@PathVariable Long id) {
            return "payments/detail";
        }
    }

    @BeforeEach
    void setUp() {
        settingsService = mock(SystemSettingsService.class);
        var advice = new AdminNotificationAdvice();
        ReflectionTestUtils.setField(advice, "systemSettingsService", settingsService);

        var settingsController = new SettingsController(settingsService);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new DummyMobileApiController(),
                        new DummyAdminController(),
                        settingsController)
                .addInterceptors(advice)
                .build();
    }

    @Test
    void jsonPollingEndpointAndMobileApiUnderContextPathDoNotReadSyncNotification() throws Exception {
        mockMvc.perform(get("/sync-logs/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42));

        mockMvc.perform(get("/cineone/api/v1/ping").contextPath("/cineone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mockMvc.perform(get("/payments/99"))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("adminSyncNotification"));

        verify(settingsService, never()).getVisibleSyncNotification();
    }

    @Test
    void adminDashboardAndSettingsPagesShowNotificationWhenEnabledAndHideWhenDisabled() throws Exception {
        var notification = new SyncNotificationDTO("notif-1", "Đồng bộ hoàn tất",
                "Đã xử lý 1 nhà cung cấp: 1 thành công, 0 thất bại, 0 bị bỏ qua.", "SUCCESS",
                LocalDateTime.of(2026, 11, 30, 15, 0));
        when(settingsService.getSettings()).thenReturn(new SystemSettingsDTO("hotro@cineone.com", true, 30, true));
        when(settingsService.getLatestSyncLog()).thenReturn(null);
        when(settingsService.getVisibleSyncNotification()).thenReturn(notification);

        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("adminSyncNotification", notification));

        var auth = new UsernamePasswordAuthenticationToken("admin@cineone.com", "N/A");
        mockMvc.perform(get("/settings").principal(auth))
                .andExpect(status().isOk())
                .andExpect(model().attribute("adminSyncNotification", notification))
                .andExpect(model().attribute("syncNotification", notification));

        // Khi tắt thông báo đồng bộ -> cả dashboard lẫn trang Cài đặt đều không hiển thị
        when(settingsService.getVisibleSyncNotification()).thenReturn(null);

        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("adminSyncNotification"));

        mockMvc.perform(get("/settings").principal(auth))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("adminSyncNotification"))
                .andExpect(model().attributeDoesNotExist("syncNotification"));
    }
}
