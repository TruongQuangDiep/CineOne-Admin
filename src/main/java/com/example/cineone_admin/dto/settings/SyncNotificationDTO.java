package com.example.cineone_admin.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SyncNotificationDTO {
    private String id;
    private String title;
    private String summary;
    private String status;
    private LocalDateTime completedAt;
}
