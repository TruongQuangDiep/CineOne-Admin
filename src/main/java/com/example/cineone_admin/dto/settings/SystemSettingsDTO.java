package com.example.cineone_admin.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SystemSettingsDTO {
    /**
     * Chế độ mặc định: đồng bộ 1 lần/ngày vào 02:00 sáng theo lịch cron của ScheduledSyncService.
     */
    public static final int DAILY_AT_2AM_MODE = 1440;

    private String contactEmail = "hotro@cineone.com";
    private boolean autoSyncEnabled = true;
    private int syncIntervalMinutes = DAILY_AT_2AM_MODE;
    private boolean notifyOnSync = true;
    /**
     * Thời điểm lần tự động đồng bộ toàn bộ gần nhất (ISO-8601), không bị ảnh hưởng bởi đồng bộ thủ công riêng lẻ.
     */
    private String lastAutoSyncAt;

    public SystemSettingsDTO(String contactEmail, boolean autoSyncEnabled, int syncIntervalMinutes, boolean notifyOnSync) {
        this.contactEmail = contactEmail;
        this.autoSyncEnabled = autoSyncEnabled;
        this.syncIntervalMinutes = syncIntervalMinutes;
        this.notifyOnSync = notifyOnSync;
    }
}
