package com.example.cineone_admin.controller;

import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.entity.ProviderSyncLog;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.service.SystemSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final SystemSettingsService systemSettingsService;

    @Value("${cineone.cloud-sync.enabled:false}")
    private boolean cloudSyncMode;

    @GetMapping
    public String settingsPage(Authentication authentication, Model model) {
        SystemSettingsDTO settings = systemSettingsService.getSettings();
        ProviderSyncLog latestSyncLog = systemSettingsService.getLatestSyncLog();

        User adminUser = null;
        String currentEmail = authentication != null ? authentication.getName() : null;
        if (currentEmail != null && !currentEmail.isBlank()) {
            try {
                adminUser = systemSettingsService.getAdminByEmail(currentEmail);
            } catch (ResourceNotFoundException ignored) {
                // Giữ null nếu tài khoản không có trong bảng users (ví dụ phiên test mock)
            }
        }

        model.addAttribute("cloudSyncMode", cloudSyncMode);
        model.addAttribute("settings", settings);
        model.addAttribute("latestSyncLog", latestSyncLog);
        model.addAttribute("syncNotification", systemSettingsService.getVisibleSyncNotification());
        model.addAttribute("adminUser", adminUser);
        model.addAttribute("adminEmail", currentEmail != null ? currentEmail : "");
        return "settings/index";
    }

    @PostMapping("/save")
    public String saveSettings(@ModelAttribute SystemSettingsDTO settings,
                               RedirectAttributes redirectAttributes) {
        try {
            systemSettingsService.saveSettings(settings);
            redirectAttributes.addFlashAttribute("successMessage", "Đã lưu cài đặt hệ thống thành công!");
        } catch (BusinessException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/settings";
    }

    @PostMapping("/notifications/dismiss")
    public String dismissSyncNotification(@RequestParam(value = "notificationId", required = false) String notificationId) {
        systemSettingsService.dismissSyncNotification(notificationId);
        return "redirect:/settings";
    }

    @PostMapping("/profile")
    public String updateProfile(Authentication authentication,
                                @RequestParam("fullName") String fullName,
                                RedirectAttributes redirectAttributes) {
        try {
            String email = authentication != null ? authentication.getName() : null;
            systemSettingsService.updateAdminProfile(email, fullName);
            redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật thông tin tài khoản Admin!");
        } catch (BusinessException | ResourceNotFoundException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/settings";
    }

    @PostMapping("/password")
    public String changePassword(Authentication authentication,
                                 @RequestParam("currentPassword") String currentPassword,
                                 @RequestParam("newPassword") String newPassword,
                                 @RequestParam("confirmPassword") String confirmPassword,
                                 RedirectAttributes redirectAttributes) {
        try {
            String email = authentication != null ? authentication.getName() : null;
            systemSettingsService.changeAdminPassword(email, currentPassword, newPassword, confirmPassword);
            redirectAttributes.addFlashAttribute("successMessage", "Đổi mật khẩu quản trị viên thành công!");
        } catch (BusinessException | ResourceNotFoundException ex) {
            redirectAttributes.addFlashAttribute("passwordErrorMessage", ex.getMessage());
        }
        return "redirect:/settings";
    }
}
