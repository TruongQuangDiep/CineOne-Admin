package com.example.cineone_admin.service;

import com.example.cineone_admin.entity.Showtime;
import com.example.cineone_admin.exception.BusinessException;

import java.time.LocalDateTime;
import java.time.ZoneId;

public final class ShowtimeBookingRules {

    public static final ZoneId BOOKING_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final String MSG_SHOWTIME_CLOSED = "Suất chiếu hiện không còn mở bán vé.";
    public static final String MSG_SHOWTIME_STARTED = "Suất chiếu đã bắt đầu hoặc đã qua giờ chiếu, không thể đặt vé.";

    private ShowtimeBookingRules() {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(BOOKING_ZONE);
    }

    public static boolean isOpen(Showtime showtime) {
        return showtime != null
                && showtime.getStatus() != null
                && "OPEN".equalsIgnoreCase(showtime.getStatus().trim());
    }

    public static boolean isBookable(Showtime showtime, LocalDateTime now) {
        return isOpen(showtime)
                && showtime.getStartTime() != null
                && showtime.getStartTime().isAfter(now);
    }

    public static void assertBookable(Showtime showtime) {
        assertBookable(showtime, now());
    }

    public static void assertBookable(Showtime showtime, LocalDateTime now) {
        if (showtime == null) {
            throw new BusinessException("Không tìm thấy thông tin suất chiếu.");
        }
        if (!isOpen(showtime)) {
            throw new BusinessException(MSG_SHOWTIME_CLOSED);
        }
        if (showtime.getStartTime() == null || !showtime.getStartTime().isAfter(now)) {
            throw new BusinessException(MSG_SHOWTIME_STARTED);
        }
    }
}
