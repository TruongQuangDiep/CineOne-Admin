package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.payment.PaymentLinkResponse;
import com.example.cineone_admin.dto.payment.PaymentResponse;
import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.BookingSeat;
import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.entity.Ticket;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.BookingSeatRepository;
import com.example.cineone_admin.repository.PaymentRepository;
import com.example.cineone_admin.repository.VoucherUsageRepository;
import org.springframework.transaction.annotation.Propagation;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.ObjectMapper;
import vn.payos.PayOS;
import vn.payos.type.Webhook;
import vn.payos.type.PaymentLinkData;
import vn.payos.type.WebhookData;
import org.springframework.web.client.HttpStatusCodeException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final PayOS payOS;
    private final TicketService ticketService;
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatHoldService seatHoldService;
    private final VoucherUsageRepository voucherUsageRepository;

    @Value("${payos.client-id}")
    private String clientId;

    @Value("${payos.api-key}")
    private String apiKey;

    @Value("${payos.checksum-key}")
    private String checksumKey;

    @Value("${payos.return-url}")
    private String returnUrl;

    @Value("${payos.cancel-url}")
    private String cancelUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    @Transactional(readOnly = true)
    public Page<PaymentResponse> getPayments(String keyword, String status, Pageable pageable) {
        PaymentStatus parsedStatus = parseStatus(status);
        return paymentRepository.searchPayments(keyword, parsedStatus, pageable).map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public Payment getPaymentEntity(Long id) {
        return paymentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch thanh toán ID: " + id));
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPaymentById(Long id) {
        return mapToResponse(getPaymentEntity(id));
    }

    public List<PaymentStatus> allowedStatusChanges(Payment payment) {
        return List.of(
                PaymentStatus.PENDING,
                PaymentStatus.SUCCESS,
                PaymentStatus.FAILED,
                PaymentStatus.CANCELLED,
                PaymentStatus.EXPIRED
        );
    }

    @Transactional
    public void updatePaymentStatus(Long id, PaymentStatus status) {
        Payment payment = getPaymentEntity(id);
        if (status == null || !allowedStatusChanges(payment).contains(status)) {
            throw new BusinessException("Không thể chuyển giao dịch sang trạng thái đã chọn.");
        }
        payment.setStatus(status);
        if (status == PaymentStatus.SUCCESS && payment.getPaidAt() == null) {
            payment.setPaidAt(LocalDateTime.now());
        }
        paymentRepository.save(payment);
    }

    private boolean isVerifiedPaid(Payment payment, long orderCode, PaymentLinkData info) {
        return info != null && Long.valueOf(orderCode).equals(info.getOrderCode())
                && "PAID".equalsIgnoreCase(info.getStatus()) && info.getAmountPaid() != null
                && payment.getAmount().compareTo(BigDecimal.valueOf(info.getAmountPaid())) == 0
                && payment.getAmount().compareTo(payment.getBooking().getTotalAmount()) == 0;
    }

    public PaymentResponse mapToResponse(Payment payment) {
        PaymentResponse res = new PaymentResponse();
        res.setPaymentId(payment.getPaymentId());
        if (payment.getBooking() != null) {
            res.setBookingId(payment.getBooking().getBookingId());
        }
        res.setProvider(payment.getProvider());
        res.setOrderCode(payment.getOrderCode());
        res.setAmount(payment.getAmount());
        if (payment.getStatus() != null) {
            res.setStatus(payment.getStatus());
        }
        res.setPaymentUrl(payment.getPaymentUrl());
        res.setPaidAt(payment.getPaidAt());
        res.setCreatedAt(payment.getCreatedAt());
        return res;
    }

    private PaymentStatus parseStatus(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return null;
        }
        try {
            return PaymentStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Transactional
    public PaymentLinkResponse createPaymentLink(Long bookingId, Authentication authentication) throws Exception {
        Booking booking = lockOwnedBooking(bookingId, authentication);
        PaymentAuthorization.requireVerifiedPhone(booking.getUser());

        if (booking.getStatus() == BookingStatus.CANCELLED || booking.getStatus() == BookingStatus.EXPIRED) {
            throw new IllegalStateException("Đơn đặt vé đã bị hủy hoặc hết thời gian giữ ghế.");
        }
        if (booking.getStatus().isConfirmed()) {
            throw new IllegalStateException("Đơn đặt vé đã được thanh toán.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = booking.getHoldExpiresAt() != null
                ? booking.getHoldExpiresAt()
                : now.plusMinutes(10);
        long remainingSeconds = Math.max(0L, Duration.between(now, expiresAt).getSeconds());
        if (remainingSeconds <= 0) {
            throw new IllegalStateException("Đơn đặt vé đã hết thời gian giữ ghế (10 phút).");
        }
        long expiredAtEpoch = expiresAt.atZone(ZoneId.systemDefault()).toEpochSecond();

        // Giữ link đang mở và đối soát trước khi thay mã giao dịch hiện có.
        Payment existingPayment = paymentRepository.findByBookingForUpdate(booking).orElse(null);
        if (existingPayment != null && (existingPayment.getStatus() == PaymentStatus.PENDING
                || existingPayment.getStatus() == PaymentStatus.PROCESSING)
                && existingPayment.getOrderCode() != null) {
            long existingOrderCode = Long.parseLong(existingPayment.getOrderCode());
            PaymentLinkData info = payOS.getPaymentLinkInformation(existingOrderCode);
            String gatewayStatus = info == null ? null : info.getStatus();
            if ("PAID".equalsIgnoreCase(gatewayStatus)) {
                if (!isVerifiedPaid(existingPayment, existingOrderCode, info)) {
                    throw new BusinessException("Số tiền giao dịch trên payOS chưa khớp với đơn vé.");
                }
                confirmBookingPaid(booking, existingPayment);
                return PaymentLinkResponse.builder()
                        .orderCode(existingOrderCode)
                        .checkoutUrl(existingPayment.getPaymentUrl())
                        .qrCode("")
                        .status(gatewayStatus)
                        .expiredAt(expiredAtEpoch)
                        .remainingSeconds(remainingSeconds)
                        .build();
            }
            if ("PENDING".equalsIgnoreCase(gatewayStatus)) {
                if (booking.getShowtime() != null) {
                    ShowtimeBookingRules.assertBookable(booking.getShowtime());
                }
                return PaymentLinkResponse.builder()
                        .orderCode(existingOrderCode)
                        .checkoutUrl(existingPayment.getPaymentUrl())
                        .qrCode("")
                        .status(gatewayStatus)
                        .expiredAt(expiredAtEpoch)
                        .remainingSeconds(remainingSeconds)
                        .build();
            }
            if (!"CANCELLED".equalsIgnoreCase(gatewayStatus) && !"EXPIRED".equalsIgnoreCase(gatewayStatus)) {
                throw new BusinessException("Chưa xác định được trạng thái link thanh toán hiện tại. Vui lòng thử lại.");
            }
        }

        if (booking.getShowtime() != null) {
            ShowtimeBookingRules.assertBookable(booking.getShowtime());
        }

        long orderCode = System.currentTimeMillis() % 1000000000L;
        int amount = booking.getTotalAmount().intValue();

        String description = booking.getBookingCode() != null ? booking.getBookingCode() : ("CNE" + bookingId);
        if (description.length() > 25) {
            description = description.substring(0, 25);
        }

        // Chữ ký payOS v2 chỉ ký trên 5 trường chuẩn theo thứ tự alphabet
        String rawData = "amount=" + amount +
                "&cancelUrl=" + cancelUrl +
                "&description=" + description +
                "&orderCode=" + orderCode +
                "&returnUrl=" + returnUrl;

        String signature = generateHmacSha256(rawData, checksumKey.trim());

        // 2. Chuẩn bị request body (gửi kèm expiredAt sang payOS)
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("orderCode", orderCode);
        requestBody.put("amount", amount);
        requestBody.put("description", description);
        requestBody.put("cancelUrl", cancelUrl);
        requestBody.put("returnUrl", returnUrl);
        requestBody.put("expiredAt", expiredAtEpoch);
        requestBody.put("signature", signature);

        // 3. Chuẩn bị Header xác thực
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-client-id", clientId.trim());
        headers.set("x-api-key", apiKey.trim());

        var entity = new HttpEntity<>(requestBody, headers);

        // 4. Gọi trực tiếp API payOS bằng RestTemplate
        ResponseEntity<String> response = callPayosCreateLink(requestBody, headers, remainingSeconds);

        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode responseBody = objectMapper.readTree(response.getBody());

        if (responseBody == null || !"00".equals(responseBody.path("code").asText())) {
            String errorDesc = responseBody != null ? responseBody.path("desc").asText() : "Lỗi không xác định từ payOS";
            throw new RuntimeException("Lỗi payOS: " + errorDesc);
        }

        JsonNode data = responseBody.path("data");
        String checkoutUrl = data.path("checkoutUrl").asText();
        String qrCode = data.path("qrCode").asText();
        String status = data.path("status").asText();

        // 5. Lưu hoặc cập nhật bản ghi Payment ở trạng thái PENDING
        Payment payment = existingPayment != null ? existingPayment : new Payment();
        payment.setBooking(booking);
        payment.setProvider("payOS");
        payment.setOrderCode(String.valueOf(orderCode));
        payment.setAmount(booking.getTotalAmount());
        payment.setStatus(PaymentStatus.PENDING);
        payment.setPaymentUrl(checkoutUrl);
        paymentRepository.save(payment);

        return PaymentLinkResponse.builder()
                .orderCode(orderCode)
                .checkoutUrl(checkoutUrl)
                .qrCode(qrCode)
                .status(status)
                .expiredAt(expiredAtEpoch)
                .remainingSeconds(remainingSeconds)
                .build();
    }

    private ResponseEntity<String> callPayosCreateLink(Map<String, Object> requestBody, HttpHeaders headers, long remainingSeconds) {
        String url = "https://api-merchant.payos.vn/v2/payment-requests";
        try {
            return restTemplate.postForEntity(url, new HttpEntity<>(requestBody, headers), String.class);
        } catch (HttpStatusCodeException ex) {
            log.warn("payOS lần 1 trả về HTTP {}: {}", ex.getStatusCode(), ex.getResponseBodyAsString());
            // Lấy giờ chuẩn từ header 'Date' của chính server payOS trả về để tránh lệch đồng hồ máy tính
            HttpHeaders respHeaders = ex.getResponseHeaders();
            if (respHeaders != null && respHeaders.getDate() > 0) {
                long payosServerEpoch = respHeaders.getDate() / 1000L;
                requestBody.put("expiredAt", payosServerEpoch + remainingSeconds);
                try {
                    return restTemplate.postForEntity(url, new HttpEntity<>(requestBody, headers), String.class);
                } catch (HttpStatusCodeException ex2) {
                    log.warn("payOS lần 2 (đồng bộ Date header) trả về HTTP {}: {}", ex2.getStatusCode(), ex2.getResponseBodyAsString());
                }
            }
            // Fallback: gửi lại không kèm expiredAt (Backend Worker vẫn sẽ tự động hủy sau 10 phút)
            requestBody.remove("expiredAt");
            return restTemplate.postForEntity(url, new HttpEntity<>(requestBody, headers), String.class);
        }
    }

    private String generateHmacSha256(String data, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKeySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKeySpec);
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("Lỗi khi tạo chữ ký HMAC-SHA256: " + e.getMessage(), e);
        }
    }

    @Transactional
    public void processWebhook(Webhook webhookBody) throws Exception {
        // SDK vẫn dùng rất tốt và an toàn cho việc xác thực webhook
        WebhookData webhookData = payOS.verifyPaymentWebhookData(webhookBody);
        if (webhookData == null) {
            throw new IllegalArgumentException("Dữ liệu webhook không hợp lệ");
        }

        String orderCode = String.valueOf(webhookData.getOrderCode());

        Long bookingId = paymentRepository.findBookingIdByOrderCode(orderCode)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch: " + orderCode));
        Booking booking = lockBooking(bookingId);
        Payment payment = paymentRepository.findByBookingForUpdate(booking)
                .filter(candidate -> orderCode.equals(candidate.getOrderCode()))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch: " + orderCode));

        if (payment.getStatus() == PaymentStatus.SUCCESS) {
            return;
        }

        if ("00".equals(webhookBody.getCode())) {
            confirmBookingPaid(booking, payment);
        }
    }

    @Transactional
    public Map<String, Object> getPaymentStatusByBookingId(Long bookingId, Authentication authentication) {
        Booking booking = lockOwnedBooking(bookingId, authentication);

        Payment payment = paymentRepository.findByBookingForUpdate(booking).orElse(null);

        if (booking.getStatus() == BookingStatus.HELD || booking.getStatus() == BookingStatus.PENDING) {
            if (payment != null && payment.getOrderCode() != null) {
                try {
                    long orderCode = Long.parseLong(payment.getOrderCode());
                    vn.payos.type.PaymentLinkData paymentLinkData = payOS.getPaymentLinkInformation(orderCode);
                    String payosStatus = paymentLinkData != null ? paymentLinkData.getStatus() : null;

                    if ("PAID".equalsIgnoreCase(payosStatus)) {
                        confirmBookingPaid(booking, payment);
                    } else if ("CANCELLED".equalsIgnoreCase(payosStatus) || "EXPIRED".equalsIgnoreCase(payosStatus)) {
                        boolean isExp = "EXPIRED".equalsIgnoreCase(payosStatus);
                        finalizeUnpaidBooking(
                                booking, payment,
                                isExp ? BookingStatus.EXPIRED : BookingStatus.CANCELLED,
                                isExp ? PaymentStatus.EXPIRED : PaymentStatus.CANCELLED,
                                null // Đã đóng trên payOS rồi nên không cần gọi cancel nữa
                        );
                    } else if (booking.getHoldExpiresAt() != null && !booking.getHoldExpiresAt().isAfter(LocalDateTime.now())) {
                        // Quá hạn 10 phút mà payOS chưa PAID -> chủ động đóng giao dịch luôn
                        finalizeUnpaidBooking(booking, payment, BookingStatus.EXPIRED, PaymentStatus.EXPIRED, "Quá hạn thanh toán 10 phút");
                    }
                } catch (Exception e) {
                    log.warn("Chưa ghi nhận thanh toán từ payOS cho order {}: {}", payment.getOrderCode(), e.getMessage());
                }
            } else if (booking.getHoldExpiresAt() != null && !booking.getHoldExpiresAt().isAfter(LocalDateTime.now())) {
                finalizeUnpaidBooking(booking, null, BookingStatus.EXPIRED, PaymentStatus.EXPIRED, null);
            }
        }

        Map<String, Object> statusMap = new HashMap<>();
        statusMap.put("bookingId", booking.getBookingId());
        statusMap.put("bookingCode", booking.getBookingCode());
        statusMap.put("bookingStatus", booking.getStatus() != null ? booking.getStatus().name() : "HELD");

        boolean isConfirmed = booking.getStatus().isConfirmed();
        String currentStatus;
        if (isConfirmed) {
            currentStatus = "SUCCESS";
        } else if (booking.getStatus() == BookingStatus.EXPIRED) {
            currentStatus = "EXPIRED";
        } else if (booking.getStatus() == BookingStatus.CANCELLED) {
            currentStatus = "CANCELLED";
        } else {
            currentStatus = (payment != null && payment.getStatus() != null) ? payment.getStatus().name() : "PENDING";
        }

        statusMap.put("isPaid", isConfirmed);
        statusMap.put("status", currentStatus);
        if (isConfirmed) {
            Ticket ticket = ticketService.createTicketForBooking(booking);
            if (ticket != null) {
                if (ticket.getMovieTitle() != null) {
                    statusMap.put("movieTitle", ticket.getMovieTitle());
                }
                if (ticket.getCinemaName() != null) {
                    statusMap.put("cinemaName", ticket.getCinemaName());
                }
                if (ticket.getRoomName() != null) {
                    statusMap.put("roomName", ticket.getRoomName());
                }
                if (ticket.getSeatInfo() != null) {
                    statusMap.put("seatCodes", ticket.getSeatInfo());
                }
                if (ticket.getShowtimeStart() != null) {
                    statusMap.put("showtimeStart", ticket.getShowtimeStart().format(DateTimeFormatter.ofPattern("HH:mm - dd/MM/yyyy")));
                }
            }
        }
        return statusMap;
    }

    @Transactional
    public BookingStatus cancelPaymentByBookingId(Long bookingId, boolean isExpired, Authentication authentication) {
        Booking booking = lockOwnedBooking(bookingId, authentication);

        if (booking.getStatus().isConfirmed() || booking.getStatus() == BookingStatus.CANCELLED
                || booking.getStatus() == BookingStatus.EXPIRED) {
            return booking.getStatus();
        }

        Payment payment = paymentRepository.findByBookingForUpdate(booking).orElse(null);
        // Kiểm tra lần cuối với payOS đề phòng khách vừa thanh toán xong trước khi bấm hủy
        if (payment != null && payment.getOrderCode() != null) {
            long orderCode;
            PaymentLinkData info;
            try {
                orderCode = Long.parseLong(payment.getOrderCode());
                info = payOS.getPaymentLinkInformation(orderCode);
            } catch (Exception e) {
                log.warn("Không thể kiểm tra payOS trước khi hủy đơn #{}", bookingId, e);
                throw new BusinessException("Chưa kiểm tra được trạng thái thanh toán. Vui lòng thử lại.");
            }
            if (info == null || info.getStatus() == null || info.getStatus().isBlank()) {
                throw new BusinessException("Chưa kiểm tra được trạng thái thanh toán. Vui lòng thử lại.");
            }
            if ("PAID".equalsIgnoreCase(info.getStatus())) {
                if (!isVerifiedPaid(payment, orderCode, info)) {
                    throw new BusinessException("Thông tin giao dịch trên payOS chưa khớp với đơn vé.");
                }
                confirmBookingPaid(booking, payment);
                return booking.getStatus();
            }
        }

        BookingStatus targetBooking = isExpired ? BookingStatus.EXPIRED : BookingStatus.CANCELLED;
        PaymentStatus targetPayment = isExpired ? PaymentStatus.EXPIRED : PaymentStatus.CANCELLED;
        String reason = isExpired ? "Hết thời gian giữ ghế 10 phút" : "Người dùng hủy thanh toán";
        finalizeUnpaidBooking(booking, payment, targetBooking, targetPayment, reason);
        return booking.getStatus();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void processExpiredBooking(Long bookingId) {
        Booking booking = bookingRepository.findForPaymentUpdate(bookingId).orElse(null);
        if (booking == null) return;
        if (booking.getStatus() != BookingStatus.HELD && booking.getStatus() != BookingStatus.PENDING) return;

        Payment payment = paymentRepository.findByBookingForUpdate(booking).orElse(null);
        if (payment != null && payment.getOrderCode() != null) {
            try {
                long orderCode = Long.parseLong(payment.getOrderCode());
                vn.payos.type.PaymentLinkData info = payOS.getPaymentLinkInformation(orderCode);
                if (info != null && "PAID".equalsIgnoreCase(info.getStatus())) {
                    confirmBookingPaid(booking, payment);
                    log.info("[PaymentExpirationWorker] Đơn #{} đã được thanh toán ở phút cuối, đã tự động xác nhận vé.", bookingId);
                    return;
                }
            } catch (Exception e) {
                log.warn("[PaymentExpirationWorker] Không kiểm tra được payOS cho đơn #{}: {}", bookingId, e.getMessage());
            }
        }

        finalizeUnpaidBooking(booking, payment, BookingStatus.EXPIRED, PaymentStatus.EXPIRED, "Quá hạn thanh toán 10 phút");
        log.info("[PaymentExpirationWorker] Đã tự động hết hạn đơn #{} (Cập nhật DB + Đóng link payOS + Nhả ghế/voucher).", bookingId);
    }

    private Booking lockOwnedBooking(Long bookingId, Authentication authentication) {
        Long userId = PaymentAuthorization.requireUserId(authentication);
        Booking booking = lockBooking(bookingId);
        if (booking.getUser() == null || !userId.equals(booking.getUser().getUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền truy cập đơn đặt vé này.");
        }
        return booking;
    }

    private Booking lockBooking(Long bookingId) {
        return bookingRepository.findForPaymentUpdate(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đặt vé #" + bookingId));
    }

    private void confirmBookingPaid(Booking booking, Payment payment) {
        if (payment != null && payment.getStatus() != PaymentStatus.SUCCESS) {
            payment.setStatus(PaymentStatus.SUCCESS);
            payment.setPaidAt(LocalDateTime.now());
            paymentRepository.save(payment);
        }
        if (!booking.getStatus().isConfirmed()) {
            booking.setStatus(BookingStatus.CONFIRMED);
            bookingRepository.save(booking);
        }
        ticketService.createTicketForBooking(booking);
        List<BookingSeat> bSeats = bookingSeatRepository.findByBooking_BookingId(booking.getBookingId());
        List<Long> seatIds = bSeats.stream().map(bs -> bs.getSeat().getSeatId()).toList();
        if (!seatIds.isEmpty() && booking.getShowtime() != null) {
            Long userId = booking.getUser() != null ? booking.getUser().getUserId() : null;
            seatHoldService.markSeatsAsBooked(booking.getShowtime().getShowtimeId(), seatIds, userId);
        }
    }

    private void finalizeUnpaidBooking(Booking booking, Payment payment,
                                       BookingStatus targetBookingStatus,
                                       PaymentStatus targetPaymentStatus,
                                       String cancelReason) {
        if (cancelReason != null && payment != null && payment.getOrderCode() != null) {
            try {
                long orderCode = Long.parseLong(payment.getOrderCode());
                payOS.cancelPaymentLink(orderCode, cancelReason);
            } catch (Exception e) {
                log.warn("Không thể hủy link payOS cho order {} (có thể đã hủy/hết hạn trước): {}", payment.getOrderCode(), e.getMessage());
            }
        }
        if (payment != null && payment.getStatus() != PaymentStatus.SUCCESS) {
            payment.setStatus(targetPaymentStatus);
            paymentRepository.save(payment);
        }
        if (!booking.getStatus().isConfirmed()) {
            booking.setStatus(targetBookingStatus);
            bookingRepository.save(booking);
        }
        // Hoàn lại lượt dùng voucher nếu có
        voucherUsageRepository.deleteByBooking_BookingId(booking.getBookingId());

        // Nhả ghế đang giữ trên Firestore (bọc try-catch để tránh fail nếu ghế đã hết hạn và người khác đặt lại)
        try {
            List<BookingSeat> bSeats = bookingSeatRepository.findByBooking_BookingId(booking.getBookingId());
            List<Long> seatIds = bSeats.stream().map(bs -> bs.getSeat().getSeatId()).toList();
            Long userId = booking.getUser() != null ? booking.getUser().getUserId() : null;
            if (!seatIds.isEmpty() && booking.getShowtime() != null && userId != null) {
                seatHoldService.releaseSeats(booking.getShowtime().getShowtimeId(), userId, seatIds);
            }
        } catch (Exception e) {
            log.warn("Bỏ qua nhả ghế Firestore cho booking #{}: {}", booking.getBookingId(), e.getMessage());
        }
    }
}
