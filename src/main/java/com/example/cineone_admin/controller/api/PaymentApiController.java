package com.example.cineone_admin.controller.api;

import com.example.cineone_admin.dto.common.ApiResponse;
import com.example.cineone_admin.dto.payment.PaymentLinkResponse;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.service.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.payos.type.Webhook;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@Slf4j
public class PaymentApiController {

    private final PaymentService paymentService;

    @PostMapping("/create-link/{bookingId}")
    public ResponseEntity<ApiResponse<PaymentLinkResponse>> createPaymentLink(
            @PathVariable Long bookingId, Authentication authentication) {
        try {
            PaymentLinkResponse response = paymentService.createPaymentLink(bookingId, authentication);
            return ResponseEntity.ok(ApiResponse.<PaymentLinkResponse>builder()
                    .status(200)
                    .message("Tạo link thanh toán payOS thành công")
                    .data(response)
                    .build());
        } catch (ResponseStatusException | ResourceNotFoundException e) {
            throw e;
        } catch (Exception e) {
            log.error("Lỗi tạo link thanh toán payOS cho booking #{}: {}", bookingId, e.getMessage(), e);
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Không thể tạo link thanh toán: " + e.getMessage()));
        }
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> handleWebhook(@RequestBody Webhook webhookBody) {
        try {
            paymentService.processWebhook(webhookBody);
            return ResponseEntity.ok(Map.of("code", "00", "message", "Webhook processed successfully"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("code", "01", "message", e.getMessage()));
        }
    }

    @GetMapping("/status/{bookingId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> checkPaymentStatus(
            @PathVariable Long bookingId, Authentication authentication) {
        Map<String, Object> status = paymentService.getPaymentStatusByBookingId(bookingId, authentication);
        return ResponseEntity.ok(ApiResponse.<Map<String, Object>>builder()
                .status(200)
                .message("Lấy trạng thái thanh toán thành công")
                .data(status)
                .build());
    }

    @PostMapping("/cancel/{bookingId}")
    public ResponseEntity<ApiResponse<Void>> cancelPayment(
            @PathVariable Long bookingId,
            @RequestParam(defaultValue = "false") boolean expired,
            Authentication authentication) {
        BookingStatus status = paymentService.cancelPaymentByBookingId(bookingId, expired, authentication);
        if (status.isConfirmed()) {
            ApiResponse<Void> response = ApiResponse.error(400, "Đơn đặt vé đã thanh toán thành công, không thể hủy.");
            response.setErrorCode("PAYMENT_ALREADY_PAID");
            return ResponseEntity.badRequest().body(response);
        }
        return ResponseEntity.ok(ApiResponse.success(null, status == BookingStatus.EXPIRED
                ? "Đã ghi nhận hết hạn thanh toán" : "Đã hủy giao dịch và giải phóng ghế"));
    }
}
