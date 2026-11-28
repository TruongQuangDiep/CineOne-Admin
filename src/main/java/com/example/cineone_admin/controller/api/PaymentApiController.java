package com.example.cineone_admin.controller.api;

import com.example.cineone_admin.dto.common.ApiResponse;
import com.example.cineone_admin.dto.payment.PaymentLinkResponse;
import com.example.cineone_admin.service.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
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
    public ResponseEntity<ApiResponse<PaymentLinkResponse>> createPaymentLink(@PathVariable Long bookingId) {
        try {
            PaymentLinkResponse response = paymentService.createPaymentLink(bookingId);
            return ResponseEntity.ok(ApiResponse.<PaymentLinkResponse>builder()
                    .status(200)
                    .message("Tạo link thanh toán payOS thành công")
                    .data(response)
                    .build());
        } catch (Exception e) {
            log.error("Lỗi tạo link thanh toán payOS cho booking #{}: {}", bookingId, e.getMessage(), e);
            return ResponseEntity.badRequest().body(ApiResponse.<PaymentLinkResponse>builder()
                    .status(400)
                    .message("Không thể tạo link thanh toán: " + e.getMessage())
                    .data(null)
                    .build());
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
    public ResponseEntity<ApiResponse<Map<String, Object>>> checkPaymentStatus(@PathVariable Long bookingId) {
        Map<String, Object> status = paymentService.getPaymentStatusByBookingId(bookingId);
        return ResponseEntity.ok(ApiResponse.<Map<String, Object>>builder()
                .status(200)
                .message("Lấy trạng thái thanh toán thành công")
                .data(status)
                .build());
    }

    @PostMapping("/cancel/{bookingId}")
    public ResponseEntity<ApiResponse<Void>> cancelPayment(
            @PathVariable Long bookingId,
            @RequestParam(defaultValue = "false") boolean expired) {
        try {
            paymentService.cancelPaymentByBookingId(bookingId, expired);
            return ResponseEntity.ok(ApiResponse.<Void>builder()
                    .status(200)
                    .message(expired ? "Đã ghi nhận hết hạn thanh toán" : "Đã hủy giao dịch và giải phóng ghế")
                    .build());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(ApiResponse.<Void>builder()
                    .status(400)
                    .message(e.getMessage())
                    .build());
        }
    }
}