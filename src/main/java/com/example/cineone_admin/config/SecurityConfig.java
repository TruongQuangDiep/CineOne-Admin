package com.example.cineone_admin.config;

import com.example.cineone_admin.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @org.springframework.core.annotation.Order(1)
    public SecurityFilterChain internalSyncChain(
            HttpSecurity http,
            @org.springframework.beans.factory.annotation.Value(
                    "${cineone.cloud-sync.secret:}") String secret,
            @org.springframework.beans.factory.annotation.Value(
                    "${cineone.cloud-sync.enabled:false}") boolean enabled)
            throws Exception {

        return http
                .securityMatcher("/api/internal/sync/**")
                .csrf(csrf -> csrf.disable())
                .requestCache(cache -> cache.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                org.springframework.security.config.http
                                        .SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth ->
                        auth.anyRequest()
                                .hasAuthority("SYNC_INTERNAL"))
                .addFilterBefore(
                        new com.example.cineone_admin.security
                                .InternalSyncFilter(secret, enabled),
                        UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // 1. Tắt CSRF cho toàn bộ REST API
            .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
            
            // 2. Phân quyền endpoint
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/auth/phone/**").authenticated()
                // Endpoint REST API công khai (payOS Webhook gọi từ ngoài vào bắt buộc phải mở permitAll)
                .requestMatchers("/api/v1/auth/**", "/api/v1/ai/**", "/error").permitAll()
                .requestMatchers("/api/v1/payments/webhook").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/seats/held").permitAll()
                .requestMatchers(HttpMethod.GET,
                        "/api/v1/movies", "/api/v1/movies/**",
                        "/api/v1/cinemas", "/api/v1/cinemas/**",
                        "/api/v1/showtimes", "/api/v1/showtimes/**",
                        "/api/v1/reviews/movie/**",
                        "/api/v1/reviews/featured",
                        "/api/v1/faq", "/api/v1/faq/**").permitAll()

                // Endpoint REST API bắt buộc xác thực qua Token
                .requestMatchers(HttpMethod.POST, "/api/v1/seats/hold", "/api/v1/seats/release").authenticated()
                .requestMatchers("/api/v1/bookings/**", "/api/v1/vouchers/**", "/api/v1/tickets/**", "/api/v1/users/**", "/api/v1/payments/**", "/api/v1/memberships/**", "/api/v1/reviews/**", "/api/v1/support", "/api/v1/support/**", "/api/v1/notifications", "/api/v1/notifications/**").authenticated()

                // Giao diện Web Admin và tài nguyên tĩnh
                .requestMatchers("/login", "/access-denied", "/css/**", "/js/**", "/images/**", "/favicon.ico", "/webjars/**").permitAll()
                .anyRequest().hasRole("ADMIN")
            )
            
            // 3. Xử lý lỗi xác thực & phân quyền: Trả về JSON cho API, trang HTML tiếng Việt cho Web Admin
            .exceptionHandling(ex -> ex
                .defaultAuthenticationEntryPointFor(
                    (request, response, authException) -> {
                        response.setContentType("application/json;charset=UTF-8");
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        response.getWriter().write("{\"status\":401,\"message\":\"Yêu cầu xác thực tài khoản hoặc token không hợp lệ.\",\"data\":null}");
                    },
                    request -> request.getRequestURI() != null && request.getRequestURI().startsWith("/api/")
                )
                .defaultAuthenticationEntryPointFor(
                    new LoginUrlAuthenticationEntryPoint("/login"),
                    request -> request.getRequestURI() == null || !request.getRequestURI().startsWith("/api/")
                )
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    if (request.getRequestURI() != null && request.getRequestURI().startsWith("/api/")) {
                        response.setContentType("application/json;charset=UTF-8");
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        response.getWriter().write("{\"status\":403,\"message\":\"Bạn không có quyền truy cập tài nguyên này.\",\"data\":null}");
                    } else {
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        request.getRequestDispatcher("/access-denied").forward(request, response);
                    }
                })
            )
            
            // 4. Gắn Filter xử lý JWT trước bộ lọc mặc định của Spring
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            
            // 5. Luồng đăng nhập Form Login cho trang Web Admin
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("email")
                .passwordParameter("password")
                .defaultSuccessUrl("/dashboard", true)
                .failureHandler((request, response, exception) -> {
                    if (exception instanceof LockedException) {
                        response.sendRedirect("/login?locked=true");
                    } else {
                        response.sendRedirect("/login?error=true");
                    }
                })
                .permitAll()
            )
            
            // 6. Luồng đăng xuất Web Admin
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout=true")
                .invalidateHttpSession(true)
                .deleteCookies("JSESSIONID")
                .permitAll()
            );

        return http.build();
    }
}
