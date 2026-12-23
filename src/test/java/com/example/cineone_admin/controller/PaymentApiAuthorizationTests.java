package com.example.cineone_admin.controller;

import com.example.cineone_admin.config.SecurityConfig;
import com.example.cineone_admin.controller.api.PaymentApiController;
import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.BookingSeatRepository;
import com.example.cineone_admin.repository.PaymentRepository;
import com.example.cineone_admin.repository.VoucherUsageRepository;
import com.example.cineone_admin.security.JwtAuthenticationFilter;
import com.example.cineone_admin.security.JwtTokenProvider;
import com.example.cineone_admin.service.PaymentService;
import com.example.cineone_admin.service.SeatHoldService;
import com.example.cineone_admin.service.TicketService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.payos.PayOS;
import vn.payos.type.PaymentLinkData;

import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = PaymentApiController.class, properties = {
        "jwt.secret=local-payment-authorization-test-key-only", "jwt.expiration-ms=60000",
        "payos.client-id=test", "payos.api-key=test", "payos.checksum-key=test",
        "payos.return-url=https://example.test/return", "payos.cancel-url=https://example.test/cancel"
})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenProvider.class, PaymentService.class})
class PaymentApiAuthorizationTests {
    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @MockitoBean BookingRepository bookings;
    @MockitoBean PaymentRepository payments;
    @MockitoBean PayOS payOS;
    @MockitoBean TicketService tickets;
    @MockitoBean BookingSeatRepository seats;
    @MockitoBean SeatHoldService holds;
    @MockitoBean VoucherUsageRepository vouchers;

    private static Stream<MockHttpServletRequestBuilder> paymentRequests() {
        return Stream.of(get("/api/v1/payments/status/55"),
                post("/api/v1/payments/create-link/55"),
                post("/api/v1/payments/cancel/55"),
                post("/api/v1/payments/cancel/55").param("expired", "true"));
    }

    private String bearer(long id) {
        return "Bearer " + tokens.generateToken(id, "user" + id + "@example.test", "USER");
    }

    private Booking booking() {
        User owner = new User();
        owner.setUserId(10L);
        owner.setPhone("0901234567");
        owner.setPhoneVerified(true);
        Booking booking = new Booking();
        booking.setBookingId(55L);
        booking.setUser(owner);
        when(bookings.findForPaymentUpdate(55L)).thenReturn(Optional.of(booking));
        return booking;
    }

    @ParameterizedTest
    @MethodSource("paymentRequests")
    void missingTokenIsUnauthorized(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.status").value(401));
        verifyNoInteractions(bookings, payments, payOS);
    }

    @ParameterizedTest
    @MethodSource("paymentRequests")
    void anotherUserCannotAccessBookingEvenWithOwnerIdInRequest(MockHttpServletRequestBuilder request) throws Exception {
        Booking booking = booking();
        mvc.perform(request.header("Authorization", bearer(11)).param("userId", "10"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").doesNotExist())
                .andExpect(jsonPath("$.data").doesNotExist());
        assertEquals(BookingStatus.HELD, booking.getStatus());
        verify(bookings, never()).save(any());
        verifyNoInteractions(payments, payOS, tickets, seats, holds, vouchers);
    }

    @ParameterizedTest
    @MethodSource("paymentRequests")
    void unknownBookingReturnsNotFound(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request.header("Authorization", bearer(10)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.status").value(404));
        verifyNoInteractions(payments, payOS, tickets, seats, holds, vouchers);
    }

    @Test
    void invalidTokenCannotReadBooking() throws Exception {
        mvc.perform(get("/api/v1/payments/status/55").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(bookings, payments, payOS);
    }

    @ParameterizedTest
    @CsvSource({"false,0901234567", ",0901234567", "true,", "true,'  '"})
    void linkRequiresVerifiedPhoneFromDatabase(Boolean verified, String phone) throws Exception {
        Booking booking = booking();
        booking.getUser().setPhoneVerified(verified);
        booking.getUser().setPhone(phone);
        mvc.perform(post("/api/v1/payments/create-link/55").header("Authorization", bearer(10))
                        .param("phoneVerified", "true"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("PHONE_VERIFICATION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Vui lòng xác thực số điện thoại trước khi thanh toán."));
        verifyNoInteractions(payments, payOS, tickets, seats, holds, vouchers);
        verify(bookings, never()).save(any());
    }

    @Test
    void missingOwnerNeverGrantsAccess() throws Exception {
        booking().setUser(null);
        mvc.perform(get("/api/v1/payments/status/55").header("Authorization", bearer(10)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(payments, payOS, tickets, seats, holds, vouchers);
    }

    @Test
    void webSessionIsNotAMobileJwt() throws Exception {
        mvc.perform(get("/api/v1/payments/status/55").with(user("10").roles("ADMIN")))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(bookings, payments, payOS);
    }

    @Test
    void webhookWithoutJwtReachesRequestBodyValidation() throws Exception {
        mvc.perform(post("/api/v1/payments/webhook").contentType("application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        verifyNoInteractions(payOS, bookings, payments, tickets);
    }

    @Test
    void verifiedOwnerCanReusePendingPaymentLink() throws Exception {
        Booking booking = booking();
        Payment payment = new Payment();
        payment.setStatus(PaymentStatus.PENDING);
        payment.setOrderCode("123456");
        payment.setPaymentUrl("https://example.test/pay");
        when(payments.findByBookingForUpdate(booking)).thenReturn(Optional.of(payment));
        PaymentLinkData link = mock(PaymentLinkData.class);
        when(link.getStatus()).thenReturn("PENDING");
        when(payOS.getPaymentLinkInformation(123456L)).thenReturn(link);

        mvc.perform(post("/api/v1/payments/create-link/55").header("Authorization", bearer(10)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkoutUrl").value("https://example.test/pay"));
        verify(payments, never()).save(any());
    }

    @Test
    void ownerCanReadPendingStatus() throws Exception {
        booking();
        mvc.perform(get("/api/v1/payments/status/55").header("Authorization", bearer(10)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.bookingId").value(55))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void changingPhoneBlocksNewLinkButOwnerCanStillCheckAndCancel() throws Exception {
        Booking booking = booking();
        String token = bearer(10);
        booking.getUser().setPhoneVerified(false);
        mvc.perform(post("/api/v1/payments/create-link/55").header("Authorization", token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/payments/status/55").header("Authorization", token))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/payments/cancel/55").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        assertEquals(BookingStatus.CANCELLED, booking.getStatus());
        verify(vouchers).deleteByBooking_BookingId(55L);
    }
}
