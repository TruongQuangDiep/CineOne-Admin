package com.example.cineone_admin.controller.api;

import com.example.cineone_admin.dto.auth.LoginRequest;
import com.example.cineone_admin.dto.auth.RegisterRequest;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.service.AuthService;
import com.example.cineone_admin.service.OtpService;
import com.example.cineone_admin.service.TwilioVerifyService;
import com.example.cineone_admin.util.VietnamPhoneUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.example.cineone_admin.security.JwtTokenProvider;
import java.util.HashMap;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthApiController {

    private final AuthService authService;
    private final OtpService otpService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TwilioVerifyService twilioVerifyService;
    private final JwtTokenProvider jwtTokenProvider; 

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody RegisterRequest request) {
        Map<String, Object> body = authService.registerMobile(request);
        return ResponseEntity.status((int) body.getOrDefault("status", 200)).body(body);
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest request) {
        Map<String, Object> body = authService.loginMobile(request);
        return ResponseEntity.status((int) body.getOrDefault("status", 200)).body(body);
    }

    // Gửi OTP đặt lại mật khẩu (type = RESET_PASS)
    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, Object>> forgotPassword(@RequestBody Map<String, String> request) {
        String email = request.get("email");
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", 400,
                    "message", "Email không được để trống"
            ));
        }

        Optional<User> userOptional = userRepository.findByEmail(email.trim());
        if (userOptional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "status", 404,
                    "message", "Email chưa được đăng ký trong hệ thống"
            ));
        }

        otpService.generateAndSendOtp(userOptional.get(), "RESET_PASS");

        return ResponseEntity.ok(Map.of(
                "status", 200,
                "message", "Mã OTP đặt lại mật khẩu đã được gửi đến email"
        ));
    }

    // Xác thực OTP (nhận type: EMAIL_VERIFY hoặc RESET_PASS)
    @PostMapping("/verify-otp")
    public ResponseEntity<Map<String, Object>> verifyOtp(@RequestBody Map<String, String> request) {
        String email = request.get("email");
        String otp = request.get("otp");
        String type = request.getOrDefault("type", "EMAIL_VERIFY");

        if (email == null || email.isBlank() || otp == null || otp.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", 400,
                    "message", "Vui lòng nhập đầy đủ email và mã OTP"
            ));
        }

        boolean isValid = otpService.verifyOtp(email.trim(), otp.trim(), type);
        if (!isValid) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "status", 400,
                    "message", "Mã OTP không chính xác hoặc đã hết hạn"
            ));
        }

        if ("EMAIL_VERIFY".equalsIgnoreCase(type)) {
            Optional<User> userOptional = userRepository.findByEmail(email.trim());
            if (userOptional.isPresent()) {
                User user = userOptional.get();
                user.setEmailVerified(true);
                userRepository.save(user);
                // Tự động cấp Token đăng nhập
                String token = jwtTokenProvider.generateToken(user.getUserId(), user.getEmail(), user.getRole());
                Map<String, Object> authData = new HashMap<>();
                authData.put("token", token);
                authData.put("tokenType", "Bearer");
                authData.put("userId", user.getUserId());
                authData.put("email", user.getEmail());
                authData.put("fullName", user.getFullName());
                authData.put("phone", user.getPhone());
                authData.put("role", user.getRole());
                authData.put("emailVerified", true);
                authData.put("phoneVerified", Boolean.TRUE.equals(user.getPhoneVerified()));
                return ResponseEntity.ok(Map.of(
                        "status", 200,
                        "success", true,
                        "message", "Xác thực OTP thành công",
                        "data", authData
                ));
            }
        }
        return ResponseEntity.ok(Map.of(
                "status", 200,
                "success", true,
                "message", "Xác thực OTP thành công"
        ));
    }

    // Đặt lại mật khẩu mới
    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, Object>> resetPassword(@RequestBody Map<String, String> request) {
        String email = request.get("email");
        String newPassword = request.get("newPassword");

        if (email == null || email.isBlank() || newPassword == null || newPassword.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", 400,
                    "message", "Vui lòng cung cấp email và mật khẩu mới"
            ));
        }

        Optional<User> userOptional = userRepository.findByEmail(email.trim());
        if (userOptional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "status", 404,
                    "message", "Không tìm thấy thông tin tài khoản"
            ));
        }

        User user = userOptional.get();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        return ResponseEntity.ok(Map.of(
                "status", 200,
                "message", "Đặt lại mật khẩu thành công. Bạn có thể đăng nhập lại"
        ));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout() {
        // Nếu có triển khai token blacklist hoặc FCM token, hủy tại đây
        return ResponseEntity.ok(Map.of(
                "status", 200,
                "success", true,
                "message", "Đăng xuất thành công."
        ));
    }

    @PostMapping("/phone/send-otp")
    public ResponseEntity<Map<String, Object>> sendPhoneOtp(
            @RequestBody Map<String, String> request,
            Authentication authentication) {

        User user = requirePhoneOtpUser(authentication);
        String phone = normalizeVietnamPhone(request.get("phone"));

        rejectPhoneOwnedByAnotherUser(phone, user.getUserId());

        boolean sent = twilioVerifyService.sendSmsOtp(phone);

        if (!sent) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Không thể gửi SMS OTP. Vui lòng thử lại sau."
            );
        }

        return ResponseEntity.ok(Map.of(
                "status", 200,
                "success", true,
                "message", "Mã OTP đã được gửi đến số điện thoại của bạn."
        ));
    }

    @PostMapping("/phone/verify-otp")
    public ResponseEntity<Map<String, Object>> verifyPhoneOtp(
            @RequestBody Map<String, String> request,
            Authentication authentication) {

        User user = requirePhoneOtpUser(authentication);
        String phone = normalizeVietnamPhone(request.get("phone"));
        String otp = request.get("otp");

        if (otp == null || !otp.trim().matches("\\d{6}")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Vui lòng nhập mã OTP gồm 6 chữ số."
            );
        }

        rejectPhoneOwnedByAnotherUser(phone, user.getUserId());

        boolean valid = twilioVerifyService.checkSmsOtp(phone, otp.trim());

        if (!valid) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Không xác thực được mã OTP. Vui lòng kiểm tra mã hoặc thử lại."
            );
        }

        user.setPhone(phone);
        user.setPhoneVerified(true);

        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (userRepository.existsByPhoneInAndUserIdNot(
                    phoneVariants(phone), user.getUserId())) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Số điện thoại đã được sử dụng bởi tài khoản khác."
                );
            }

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Không thể lưu kết quả xác thực. Vui lòng thử lại."
            );
        }

        return ResponseEntity.ok(Map.of(
                "status", 200,
                "success", true,
                "message", "Xác thực số điện thoại thành công!"
        ));
    }

    private User requirePhoneOtpUser(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Vui lòng đăng nhập để xác thực số điện thoại."
            );
        }

        String principal = authentication.getName();
        Optional<User> user;

        try {
            user = userRepository.findById(Long.parseLong(principal));
        } catch (NumberFormatException ex) {
            user = userRepository.findByEmail(principal);
        }

        User currentUser = user.orElseThrow(() ->
                new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Không tìm thấy tài khoản đang đăng nhập."
                )
        );

        if (!"ACTIVE".equalsIgnoreCase(currentUser.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Tài khoản hiện không được phép thực hiện thao tác này."
            );
        }

        return currentUser;
    }

    private String normalizeVietnamPhone(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Vui lòng nhập số điện thoại."
            );
        }

        try {
            return VietnamPhoneUtil.normalize(rawPhone);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    private List<String> phoneVariants(String localPhone) {
        return VietnamPhoneUtil.variants(localPhone);
    }

    private void rejectPhoneOwnedByAnotherUser(String phone, Long userId) {
        if (userRepository.existsByPhoneInAndUserIdNot(
                phoneVariants(phone), userId)) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Số điện thoại đã được sử dụng bởi tài khoản khác."
            );
        }
    }
}