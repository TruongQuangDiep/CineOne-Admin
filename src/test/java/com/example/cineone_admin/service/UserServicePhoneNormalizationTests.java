package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.user.UserProfileRequest;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.repository.MembershipTierRepository;
import com.example.cineone_admin.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServicePhoneNormalizationTests {

    @Mock
    private UserRepository users;

    @Mock
    private MembershipTierRepository tiers;

    @InjectMocks
    private UserService userService;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setUserId(7L);
        user.setPhone("0911223344");
        user.setPhoneVerified(true);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("7", null, List.of()));
        when(users.findById(7L)).thenReturn(Optional.of(user));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void changingPhoneNormalizesAndClearsPreviousVerification() {
        UserProfileRequest request = requestWithPhone("+84 912 345 678");
        when(users.existsByPhoneInAndUserIdNot(
                List.of("0912345678", "+84912345678", "84912345678"), 7L)).thenReturn(false);

        userService.updateProfileMobile(request);

        assertEquals("0912345678", user.getPhone());
        assertFalse(user.getPhoneVerified());
    }

    @Test
    void keepingSamePhonePreservesVerification() {
        UserProfileRequest request = requestWithPhone("0 911 223 344");

        userService.updateProfileMobile(request);

        assertEquals("0911223344", user.getPhone());
        assertTrue(user.getPhoneVerified());
        verify(users).save(user);
    }

    @Test
    void clearingPhoneSetsNullAndClearsVerification() {
        userService.updateProfileMobile(requestWithPhone("  "));

        assertNull(user.getPhone());
        assertFalse(user.getPhoneVerified());
    }

    @Test
    void rejectsPhoneAlreadyOwnedByAnotherUser() {
        when(users.existsByPhoneInAndUserIdNot(
                List.of("0912345678", "+84912345678", "84912345678"), 7L)).thenReturn(true);

        assertThrows(ResponseStatusException.class,
                () -> userService.updateProfileMobile(requestWithPhone("0912345678")));

        verify(users, never()).save(any(User.class));
    }

    private UserProfileRequest requestWithPhone(String phone) {
        UserProfileRequest request = new UserProfileRequest();
        request.setPhone(phone);
        return request;
    }
}
