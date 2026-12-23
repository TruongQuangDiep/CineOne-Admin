package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.payment.PaymentResponse;
import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.entity.Showtime;
import com.example.cineone_admin.entity.Ticket;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.BookingSeatRepository;
import com.example.cineone_admin.repository.VoucherUsageRepository;
import vn.payos.PayOS;
import vn.payos.type.PaymentLinkData;
import vn.payos.type.Webhook;
import java.util.Collections;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTests {

    @Mock private PaymentRepository paymentRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private PayOS payOS;
    @Mock private TicketService ticketService;
    @Mock private BookingSeatRepository bookingSeatRepository;
    @Mock private SeatHoldService seatHoldService;
    @Mock private VoucherUsageRepository voucherUsageRepository;

    @InjectMocks
    private PaymentService paymentService;

    private Payment mockPayment;
    private final Authentication owner = new UsernamePasswordAuthenticationToken("10", null, List.of());

    private Booking ownedBooking(Long id) {
        User user = new User();
        user.setUserId(10L);
        user.setPhone("0901234567");
        user.setPhoneVerified(true);
        Booking booking = new Booking();
        booking.setBookingId(id);
        booking.setUser(user);
        return booking;
    }

    @BeforeEach
    void setUp() {
        mockPayment = new Payment();
        mockPayment.setPaymentId(100L);
        mockPayment.setProvider("payOS");
        mockPayment.setOrderCode("PAYOS-998877");
        mockPayment.setAmount(BigDecimal.valueOf(150000));
        mockPayment.setStatus(PaymentStatus.PAID);
        mockPayment.setPaymentUrl("https://pay.payos.vn/web/test");
        mockPayment.setCreatedAt(LocalDateTime.now());
        mockPayment.setPaidAt(LocalDateTime.now());

        mockPayment.setBooking(ownedBooking(55L));
    }

    @Test
    void getPayments_ReturnsCorrectPage() {
        var pageable = PageRequest.of(0, 10);
        when(paymentRepository.searchPayments(eq("PAYOS"), eq(PaymentStatus.PAID), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(mockPayment)));

                Page<PaymentResponse> result = paymentService.getPayments("PAYOS", PaymentStatus.PAID.name(), pageable);

        assertNotNull(result);
        assertEquals(1, result.getTotalElements());
        PaymentResponse res = result.getContent().get(0);
        assertEquals("PAYOS-998877", res.getOrderCode());
        assertEquals(55L, res.getBookingId());
        assertEquals(PaymentStatus.PAID, res.getStatus());
    }

    @Test
    void getPaymentById_ThrowsExceptionWhenNotFound() {
        when(paymentRepository.findById(404L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> paymentService.getPaymentById(404L));
    }

    @Test
    void updatePaymentStatus_UpdatesSupportedDbStatuses() {
        mockPayment.setStatus(PaymentStatus.PENDING);
        mockPayment.setPaidAt(null);
        when(paymentRepository.findById(100L)).thenReturn(Optional.of(mockPayment));

        paymentService.updatePaymentStatus(100L, PaymentStatus.SUCCESS);

        assertEquals(PaymentStatus.SUCCESS, mockPayment.getStatus());
        assertNotNull(mockPayment.getPaidAt());
        verify(paymentRepository).save(mockPayment);
    }

    @Test
    void updatePaymentStatus_RejectsUnsupportedStatus() {
        mockPayment.setStatus(PaymentStatus.PENDING);
        when(paymentRepository.findById(100L)).thenReturn(Optional.of(mockPayment));

        assertThrows(BusinessException.class, () -> paymentService.updatePaymentStatus(100L, PaymentStatus.PROCESSING));
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void createPaymentLink_ThrowsWhenHoldExpired() {
        Booking booking = ownedBooking(55L);
        booking.setStatus(BookingStatus.HELD);
        booking.setHoldExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(bookingRepository.findForPaymentUpdate(55L)).thenReturn(Optional.of(booking));
        assertThrows(IllegalStateException.class, () -> paymentService.createPaymentLink(55L, owner));
    }

    @Test
    void createPaymentLink_ReusesExistingLinkWhileAdminIsReconciling() throws Exception {
        Booking booking = mockPayment.getBooking();
        booking.setHoldExpiresAt(LocalDateTime.now().plusMinutes(5));
        mockPayment.setStatus(PaymentStatus.PROCESSING);
        mockPayment.setOrderCode("123456");
        when(bookingRepository.findForPaymentUpdate(55L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.of(mockPayment));
        PaymentLinkData info = mock(PaymentLinkData.class);
        when(info.getStatus()).thenReturn("PENDING");
        when(payOS.getPaymentLinkInformation(123456L)).thenReturn(info);

        assertEquals(123456L, paymentService.createPaymentLink(55L, owner).getOrderCode());
        assertEquals(PaymentStatus.PROCESSING, mockPayment.getStatus());
        verify(paymentRepository, never()).save(any());
    }
    @Test
    void cancelPaymentByBookingId_WhenNotExpired_MarksCancelledAndDeletesVoucher() throws Exception {
        Booking booking = ownedBooking(55L);
        booking.setStatus(BookingStatus.HELD);
        Payment payment = new Payment();
        payment.setPaymentId(100L);
        payment.setBooking(booking);
        payment.setOrderCode("123456");
        payment.setStatus(PaymentStatus.PENDING);
        when(bookingRepository.findForPaymentUpdate(55L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.of(payment));
        PaymentLinkData info = mock(PaymentLinkData.class);
        when(info.getStatus()).thenReturn("PENDING");
        when(payOS.getPaymentLinkInformation(123456L)).thenReturn(info);
        when(bookingSeatRepository.findByBooking_BookingId(55L)).thenReturn(Collections.emptyList());
        paymentService.cancelPaymentByBookingId(55L, false, owner);
        assertEquals(BookingStatus.CANCELLED, booking.getStatus());
        assertEquals(PaymentStatus.CANCELLED, payment.getStatus());
        verify(payOS).cancelPaymentLink(eq(123456L), eq("Người dùng hủy thanh toán"));
        verify(voucherUsageRepository).deleteByBooking_BookingId(55L);
        verify(bookingRepository).save(booking);
        verify(paymentRepository).save(payment);
    }
    @Test
    void cancelPaymentByBookingId_WhenExpiredTrue_MarksExpired() throws Exception {
        Booking booking = ownedBooking(56L);
        booking.setStatus(BookingStatus.PENDING);
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setOrderCode("654321");
        payment.setStatus(PaymentStatus.PENDING);
        when(bookingRepository.findForPaymentUpdate(56L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.of(payment));
        PaymentLinkData info = mock(PaymentLinkData.class);
        when(info.getStatus()).thenReturn("PENDING");
        when(payOS.getPaymentLinkInformation(654321L)).thenReturn(info);
        when(bookingSeatRepository.findByBooking_BookingId(56L)).thenReturn(Collections.emptyList());
        paymentService.cancelPaymentByBookingId(56L, true, owner);
        assertEquals(BookingStatus.EXPIRED, booking.getStatus());
        assertEquals(PaymentStatus.EXPIRED, payment.getStatus());
        verify(payOS).cancelPaymentLink(eq(654321L), eq("Hết thời gian giữ ghế 10 phút"));
    }
    @Test
    void cancellationDoesNotReleaseSeatsOrIssueTicketWhenGatewayCannotConfirmPayment() throws Exception {
        Booking booking = mockPayment.getBooking();
        booking.setTotalAmount(mockPayment.getAmount());
        mockPayment.setOrderCode("123456");
        mockPayment.setStatus(PaymentStatus.PENDING);
        mockPayment.setPaidAt(null);
        when(bookingRepository.findForPaymentUpdate(55L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.of(mockPayment));
        PaymentLinkData mismatch = mock(PaymentLinkData.class);
        when(mismatch.getStatus()).thenReturn("PAID");
        when(mismatch.getOrderCode()).thenReturn(123456L);
        when(mismatch.getAmountPaid()).thenReturn(1);
        when(payOS.getPaymentLinkInformation(123456L))
                .thenReturn(mismatch).thenReturn(null).thenThrow(new RuntimeException("timeout"));

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(BusinessException.class, () -> paymentService.cancelPaymentByBookingId(55L, false, owner));
        }
        assertEquals(BookingStatus.HELD, booking.getStatus());
        assertEquals(PaymentStatus.PENDING, mockPayment.getStatus());
        verify(payOS, never()).cancelPaymentLink(anyLong(), anyString());
        verifyNoInteractions(bookingSeatRepository, seatHoldService, voucherUsageRepository, ticketService);
    }

    @Test
    void webhookRequiresPayosVerificationBeforeAccessingBookings() throws Exception {
        Webhook webhook = mock(Webhook.class);
        assertThrows(IllegalArgumentException.class, () -> paymentService.processWebhook(webhook));
        verify(payOS).verifyPaymentWebhookData(webhook);
        verifyNoInteractions(bookingRepository, paymentRepository, ticketService);
    }

    @Test
    void processExpiredBooking_SkipsWhenAlreadyConfirmed() {
        Booking confirmed = new Booking();
        confirmed.setBookingId(77L);
        confirmed.setStatus(BookingStatus.CONFIRMED);
        when(bookingRepository.findForPaymentUpdate(77L)).thenReturn(Optional.of(confirmed));
        paymentService.processExpiredBooking(77L);
        verifyNoInteractions(payOS, voucherUsageRepository, ticketService);
    }

    @Test
    void createPaymentLink_ThrowsWhenShowtimeAlreadyStarted() {
        Showtime pastShowtime = new Showtime();
        pastShowtime.setShowtimeId(20L);
        pastShowtime.setStatus("OPEN");
        pastShowtime.setStartTime(ShowtimeBookingRules.now().minusMinutes(5));

        Booking booking = ownedBooking(58L);
        booking.setStatus(BookingStatus.HELD);
        booking.setHoldExpiresAt(LocalDateTime.now().plusMinutes(5));
        booking.setShowtime(pastShowtime);

        when(bookingRepository.findForPaymentUpdate(58L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.empty());

        BusinessException ex = assertThrows(BusinessException.class, () -> paymentService.createPaymentLink(58L, owner));
        assertEquals(ShowtimeBookingRules.MSG_SHOWTIME_STARTED, ex.getMessage());
        verifyNoInteractions(payOS);
    }

    @Test
    void getPaymentStatusByBookingId_PopulatesRealTicketDetailsWhenConfirmed() {
        Booking booking = ownedBooking(88L);
        booking.setBookingCode("CNE88");
        booking.setStatus(BookingStatus.CONFIRMED);

        Ticket ticket = new Ticket();
        ticket.setTicketCode("CNE88");
        ticket.setMovieTitle("Deadpool và Wolverine");
        ticket.setCinemaName("Beta Quang Trung");
        ticket.setRoomName("Room 01");
        ticket.setSeatInfo("F6");
        ticket.setShowtimeStart(LocalDateTime.of(2026, 12, 11, 19, 0));

        when(bookingRepository.findForPaymentUpdate(88L)).thenReturn(Optional.of(booking));
        when(paymentRepository.findByBookingForUpdate(booking)).thenReturn(Optional.empty());
        when(ticketService.createTicketForBooking(booking)).thenReturn(ticket);

        var status = paymentService.getPaymentStatusByBookingId(88L, owner);

        assertEquals(true, status.get("isPaid"));
        assertEquals("Deadpool và Wolverine", status.get("movieTitle"));
        assertEquals("Beta Quang Trung", status.get("cinemaName"));
        assertEquals("Room 01", status.get("roomName"));
        assertEquals("F6", status.get("seatCodes"));
        assertEquals("19:00 - 11/12/2026", status.get("showtimeStart"));
    }
}
