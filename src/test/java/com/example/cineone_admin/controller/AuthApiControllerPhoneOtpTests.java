package com.example.cineone_admin.controller;

import com.example.cineone_admin.controller.api.AuthApiController;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.security.JwtTokenProvider;
import com.example.cineone_admin.service.AuthService;
import com.example.cineone_admin.service.OtpService;
import com.example.cineone_admin.service.TwilioVerifyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class AuthApiControllerPhoneOtpTests {

    @Mock private AuthService authService;
    @Mock private OtpService otpService;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TwilioVerifyService twilioVerifyService;
    @Mock private JwtTokenProvider jwtTokenProvider;

    @InjectMocks
    private AuthApiController authApiController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(authApiController).build();
    }

    @Test
    void sendPhoneOtp_Returns400_WhenPhoneIsBlank() throws Exception {
        mockMvc.perform(post("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        verifyNoInteractions(twilioVerifyService);
    }

    @Test
    void sendPhoneOtp_Returns200_WhenTwilioSucceeds() throws Exception {
        when(twilioVerifyService.sendSmsOtp("0911223344")).thenReturn(true);

        mockMvc.perform(post("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void sendPhoneOtp_Returns500_WhenTwilioFails() throws Exception {
        when(twilioVerifyService.sendSmsOtp("0911223344")).thenReturn(false);

        mockMvc.perform(post("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344"}
                                """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void verifyPhoneOtp_Returns400_WhenOtpIsInvalid() throws Exception {
        when(twilioVerifyService.checkSmsOtp("0911223344", "000000")).thenReturn(false);

        mockMvc.perform(post("/api/v1/auth/phone/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344", "otp": "000000", "email": "user@cineone.vn"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        verify(userRepository, never()).save(any());
    }

    @Test
    void verifyPhoneOtp_UpdatesUserPhoneVerified_WhenOtpIsValid() throws Exception {
        User user = new User();
        user.setUserId(1L);
        user.setEmail("user@cineone.vn");
        user.setPhoneVerified(false);

        when(twilioVerifyService.checkSmsOtp("0911223344", "123456")).thenReturn(true);
        when(userRepository.findByEmail("user@cineone.vn")).thenReturn(Optional.of(user));

        mockMvc.perform(post("/api/v1/auth/phone/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344", "otp": "123456", "email": "user@cineone.vn"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertEquals("0911223344", user.getPhone());
        assertTrue(Boolean.TRUE.equals(user.getPhoneVerified()));
        verify(userRepository, times(1)).save(user);
    }

    @Test
    void verifyEmailOtp_IssuesJwtToken_WhenTypeIsEmailVerify() throws Exception {
        User user = new User();
        user.setUserId(9L);
        user.setEmail("new@cineone.vn");
        user.setFullName("New User");
        user.setRole("USER");
        user.setPhoneVerified(false);

        when(otpService.verifyOtp("new@cineone.vn", "654321", "EMAIL_VERIFY")).thenReturn(true);
        when(userRepository.findByEmail("new@cineone.vn")).thenReturn(Optional.of(user));
        when(jwtTokenProvider.generateToken(9L, "new@cineone.vn", "USER")).thenReturn("jwt-mock-token");

        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "new@cineone.vn", "otp": "654321", "type": "EMAIL_VERIFY"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.token").value("jwt-mock-token"))
                .andExpect(jsonPath("$.data.emailVerified").value(true));

        assertTrue(Boolean.TRUE.equals(user.getEmailVerified()));
        verify(userRepository, times(1)).save(user);
    }
}