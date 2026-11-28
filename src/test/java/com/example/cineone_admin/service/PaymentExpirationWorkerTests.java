package com.example.cineone_admin.service;

import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentExpirationWorkerTests {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentService paymentService;

    @InjectMocks
    private PaymentExpirationWorker worker;

    @Test
    void expireOverduePayments_DeduplicatesBookingsAndContinuesOnError() {
        Booking b1 = new Booking();
        b1.setBookingId(10L);
        b1.setStatus(BookingStatus.HELD);

        Booking b2 = new Booking();
        b2.setBookingId(20L);
        b2.setStatus(BookingStatus.PENDING);

        Payment p1Duplicate = new Payment();
        p1Duplicate.setBooking(b1); // Trùng với b1 từ danh sách booking
        Payment p2 = new Payment();
        p2.setBooking(b2);

        when(bookingRepository.findByStatusInAndHoldExpiresAtBefore(anyList(), any(LocalDateTime.class)))
                .thenReturn(List.of(b1));
        when(paymentRepository.findByStatusAndCreatedAtBefore(eq(PaymentStatus.PENDING), any(LocalDateTime.class)))
                .thenReturn(List.of(p1Duplicate, p2));

        // Giả lập đơn 10 bị lỗi, nhưng đơn 20 vẫn phải được xử lý
        doThrow(new RuntimeException("payOS timeout")).when(paymentService).processExpiredBooking(10L);

        worker.expireOverduePayments();

        verify(paymentService, times(1)).processExpiredBooking(10L);
        verify(paymentService, times(1)).processExpiredBooking(20L);
    }
}