package com.example.cineone_admin.service;

import com.twilio.Twilio;
import com.twilio.rest.verify.v2.service.Verification;
import com.twilio.rest.verify.v2.service.VerificationCheck;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class TwilioVerifyService {

    @Value("${twilio.account-sid}")
    private String accountSid;

    @Value("${twilio.auth-token}")
    private String authToken;

    @Value("${twilio.verify-service-sid}")
    private String verifyServiceSid;

    @PostConstruct
    public void init() {
        if (accountSid != null && !accountSid.isBlank() && !accountSid.contains("DIEN_")) {
            Twilio.init(accountSid, authToken);
            log.info("Twilio SDK đã khởi tạo thành công với Account SID: {}", accountSid);
        } else {
            log.warn("Twilio chưa được cấu hình Account SID trong application.properties");
        }
    }

    /**
     * Chuyển đổi số điện thoại Việt Nam dạng 0912345678 sang chuẩn quốc tế E.164: +84912345678
     */
    public String formatToE164(String phone) {
        if (phone == null) return "";
        String clean = phone.replaceAll("[^0-9+]", "").trim();
        if (clean.startsWith("0")) {
            return "+84" + clean.substring(1);
        }
        if (!clean.startsWith("+")) {
            return "+84" + clean;
        }
        return clean;
    }

    /**
     * 1. Gửi mã OTP SMS qua Twilio Verify
     */
    public boolean sendSmsOtp(String rawPhone) {
        try {
            String toPhone = formatToE164(rawPhone);
            log.info("Đang gửi OTP SMS qua Twilio đến: {}", toPhone);

            Verification verification = Verification.creator(verifyServiceSid, toPhone, "sms").create();
            log.info("Trạng thái gửi Twilio: {}", verification.getStatus());
            return "pending".equalsIgnoreCase(verification.getStatus());
        } catch (Exception e) {
            log.error("Lỗi khi gửi Twilio OTP: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 2. Kiểm tra mã OTP người dùng nhập vào
     */
    public boolean checkSmsOtp(String rawPhone, String otpCode) {
        try {
            String toPhone = formatToE164(rawPhone);
            log.info("Đang kiểm tra OTP SMS cho: {}", toPhone);

            VerificationCheck check = VerificationCheck.creator(verifyServiceSid)
                    .setTo(toPhone)
                    .setCode(otpCode.trim())
                    .create();

            log.info("Kết quả kiểm tra OTP Twilio: {}", check.getStatus());
            return "approved".equalsIgnoreCase(check.getStatus());
        } catch (Exception e) {
            log.error("Lỗi khi kiểm tra Twilio OTP: {}", e.getMessage());
            return false;
        }
    }
}