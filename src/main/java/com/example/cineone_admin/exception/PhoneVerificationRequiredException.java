package com.example.cineone_admin.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class PhoneVerificationRequiredException extends ResponseStatusException {
    public PhoneVerificationRequiredException() {
        super(HttpStatus.FORBIDDEN, "Vui lòng xác thực số điện thoại trước khi thanh toán.");
    }
}
