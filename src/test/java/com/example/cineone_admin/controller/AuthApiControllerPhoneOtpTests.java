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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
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
        when(userRepository.findById(1L)).thenReturn(Optional.of(activeUser()));

        mockMvc.perform(authenticatedPost("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "   "}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(twilioVerifyService);
    }

    @Test
    void sendPhoneOtp_Returns200_WhenTwilioSucceeds() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(activeUser()));
        when(twilioVerifyService.sendSmsOtp("0911223344")).thenReturn(true);

        mockMvc.perform(authenticatedPost("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "+84 911 223 344"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void sendPhoneOtp_Returns502_WhenTwilioFails() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(activeUser()));
        when(twilioVerifyService.sendSmsOtp("0911223344")).thenReturn(false);

        mockMvc.perform(authenticatedPost("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344"}
                                """))
                .andExpect(status().isBadGateway());
    }

    @Test
    void verifyPhoneOtp_Returns400_WhenOtpIsInvalid() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(activeUser()));
        when(twilioVerifyService.checkSmsOtp("0911223344", "000000")).thenReturn(false);

        mockMvc.perform(authenticatedPost("/api/v1/auth/phone/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344", "otp": "000000", "email": "user@cineone.vn"}
                                """))
                .andExpect(status().isBadRequest());

        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void verifyPhoneOtp_UpdatesUserPhoneVerified_WhenOtpIsValid() throws Exception {
        User user = activeUser();

        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(twilioVerifyService.checkSmsOtp("0911223344", "123456")).thenReturn(true);

        mockMvc.perform(authenticatedPost("/api/v1/auth/phone/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344", "otp": "123456", "email": "another@cineone.vn"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertEquals("0911223344", user.getPhone());
        assertTrue(Boolean.TRUE.equals(user.getPhoneVerified()));
        verify(userRepository, times(1)).saveAndFlush(user);
        verify(userRepository, never()).findByEmail(any());
    }

    @Test
    void sendPhoneOtp_Returns401_WhenUnauthenticated() throws Exception {
        mockMvc.perform(post("/api/v1/auth/phone/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"phone": "0911223344"}
                                """))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(twilioVerifyService);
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

    private MockHttpServletRequestBuilder authenticatedPost(String path) {
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken("1", null, List.of());
        return post(path).principal(authentication);
    }

    private User activeUser() {
        User user = new User();
        user.setUserId(1L);
        user.setEmail("user@cineone.vn");
        user.setStatus("ACTIVE");
        user.setPhoneVerified(false);
        return user;
    }
}