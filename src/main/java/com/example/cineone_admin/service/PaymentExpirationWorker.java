package com.example.cineone_admin.service;

import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentExpirationWorker {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;

    /**
     * Quét mỗi 30 giây: tự động đóng link payOS, chuyển Payment & Booking quá 10 phút sang EXPIRED
     */
    @Scheduled(fixedRate = 30000)
    public void expireOverduePayments() {
        LocalDateTime now = LocalDateTime.now();
        Set<Long> expiredBookingIds = new LinkedHashSet<>();

        List<Booking> expiredBookings = bookingRepository.findByStatusInAndHoldExpiresAtBefore(
                List.of(BookingStatus.HELD, BookingStatus.PENDING), now);
        for (Booking b : expiredBookings) {
            expiredBookingIds.add(b.getBookingId());
        }

        // Phòng hờ những giao dịch Payment PENDING không có holdExpiresAt nhưng đã tạo quá 10 phút
        List<Payment> overduePayments = paymentRepository.findByStatusAndCreatedAtBefore(
                PaymentStatus.PENDING, now.minusMinutes(10));
        for (Payment p : overduePayments) {
            if (p.getBooking() != null) {
                expiredBookingIds.add(p.getBooking().getBookingId());
            }
        }

        for (Long bookingId : expiredBookingIds) {
            try {
                paymentService.processExpiredBooking(bookingId);
            } catch (Exception e) {
                log.error("[PaymentExpirationWorker] Lỗi khi hết hạn đơn #{}: {}", bookingId, e.getMessage());
            }
        }
    }
}