package com.example.cineone_admin.controller;

import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.repository.UserRepository;
import com.google.cloud.firestore.Firestore;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.logout;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:securityAdmin;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"})
class SecurityControllerTests {

    @MockitoBean
    private Firestore firestore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private UserRepository userRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("Truy cập trang login tự do không bị chặn")
    void shouldPermitLoginView() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/login"))
                .andExpect(content().string(containsString("id=\"loginForm\"")))
                .andExpect(content().string(containsString("name=\"email\"")))
                .andExpect(content().string(containsString("name=\"password\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        mockMvc.perform(get("/css/login.css"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Chưa đăng nhập truy cập /dashboard bị chuyển hướng về /login")
    void shouldRedirectAnonymousUserToLogin() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    @DisplayName("Đăng nhập sai thông tin chuyển hướng về /login?error=true")
    void shouldFailLoginWithBadCredentials() throws Exception {
        mockMvc.perform(formLogin().userParameter("email").user("wrong@gmail.com").password("wrongpass"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error=true"));
    }

    @Test
    void lockedAdminCannotLogin() throws Exception {
        mockUser("locked@example.test", "ADMIN", "LOCKED");
        mockMvc.perform(formLogin().userParameter("email").user("locked@example.test").password("test-password"))
                .andExpect(redirectedUrl("/login?locked=true"));
        mockMvc.perform(get("/login").param("locked", "true"))
                .andExpect(content().string(containsString("Tài khoản đã bị khóa")));
    }

    @Test
    void customerLoginDoesNotGrantDashboardAccess() throws Exception {
        mockUser("customer@example.test", "USER", "ACTIVE");
        var login = mockMvc.perform(formLogin().userParameter("email").user("customer@example.test").password("test-password"))
                .andExpect(redirectedUrl("/dashboard")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mockMvc.perform(get("/dashboard").session(session))
                .andExpect(status().isForbidden()).andExpect(forwardedUrl("/access-denied"));
    }

    private void mockUser(String email, String role, String status) {
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode("test-password"));
        user.setRole(role);
        user.setStatus(status);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("Tài khoản không có quyền ADMIN bị chặn truy cập (403 Forbidden) và chuyển đến trang /access-denied")
    @WithMockUser(username = "member@gmail.com", roles = {"USER"})
    void shouldForbidNonAdminAccess() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl("/access-denied"));
    }

    @Test
    @DisplayName("Trang /access-denied hiển thị giao diện 403 tiếng Việt")
    @WithMockUser(username = "member@gmail.com", roles = {"USER"})
    void shouldRenderCustom403Page() throws Exception {
        mockMvc.perform(get("/access-denied"))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/403"));
    }

    @Test
    @DisplayName("Đăng xuất thành công chuyển hướng về /login?logout=true")
    @WithMockUser(username = "admin@cineone.vn", roles = {"ADMIN"})
    void shouldLogoutSuccessfully() throws Exception {
        mockMvc.perform(logout())
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout=true"));
    }
}
