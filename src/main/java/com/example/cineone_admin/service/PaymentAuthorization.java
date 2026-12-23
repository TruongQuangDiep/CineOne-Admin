package com.example.cineone_admin.service;

import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.exception.PhoneVerificationRequiredException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

final class PaymentAuthorization {
    private PaymentAuthorization() {}

    static Long requireUserId(Authentication authentication) {
        // JwtAuthenticationFilter đặt userId dạng chuỗi làm principal của API mobile.
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof String principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập để thanh toán.");
        }
        try {
            return Long.valueOf(principal);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Định danh người dùng không hợp lệ.");
        }
    }

    static void requireVerifiedPhone(User user) {
        if (!Boolean.TRUE.equals(user.getPhoneVerified()) || user.getPhone() == null || user.getPhone().isBlank()) {
            throw new PhoneVerificationRequiredException();
        }
    }
}
