package com.example.cineone_admin.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AuthController {

    @GetMapping("/login")
    public String loginPage(
            @RequestParam(value = "error", required = false) String error,
            @RequestParam(value = "locked", required = false) String locked,
            @RequestParam(value = "logout", required = false) String logout,
            CsrfToken csrfToken,
            Model model) {

        if (csrfToken != null) {
            // Khởi tạo trước token/session trước khi Thymeleaf flush buffer HTML
            csrfToken.getToken();
        }
        if (locked != null) {
            model.addAttribute("errorMessage", "Tài khoản đã bị khóa và không thể đăng nhập hệ thống.");
        } else if (error != null) {
            model.addAttribute("errorMessage", "Email hoặc mật khẩu không chính xác!");
        }
        if (logout != null) {
            model.addAttribute("logoutMessage", "Đã đăng xuất thành công khỏi hệ thống.");
        }
        return "auth/login";
    }

    @RequestMapping("/access-denied")
    public String accessDenied(HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        model.addAttribute("errorMessage", "Tài khoản của bạn không có quyền truy cập vào trang Quản trị CineOne.");
        return "error/403";
    }
}