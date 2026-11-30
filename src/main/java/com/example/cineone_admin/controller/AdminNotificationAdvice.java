package com.example.cineone_admin.controller;

import com.example.cineone_admin.dto.settings.SyncNotificationDTO;
import com.example.cineone_admin.service.SystemSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

/**
 * Chỉ nạp thông báo chuông đồng bộ khi request thực sự render một view HTML admin có header.
 * Các endpoint trả JSON (@RestController, @ResponseBody như GET /sync-logs/{id}), redirect/forward,
 * hay trang không có header (login, 403, 404) sẽ không đọc cấu hình thông báo.
 */
@Component
public class AdminNotificationAdvice implements HandlerInterceptor {

    @Autowired(required = false)
    private SystemSettingsService systemSettingsService;

    @Override
    public void postHandle(HttpServletRequest request,
                           HttpServletResponse response,
                           Object handler,
                           ModelAndView modelAndView) {
        if (systemSettingsService == null || modelAndView == null || !modelAndView.hasView()) {
            return;
        }
        String viewName = modelAndView.getViewName();
        if (!isAdminHeaderView(viewName)) {
            return;
        }
        SyncNotificationDTO notification = systemSettingsService.getVisibleSyncNotification();
        if (notification != null) {
            modelAndView.addObject("adminSyncNotification", notification);
        }
    }

    private boolean isAdminHeaderView(String viewName) {
        if (viewName == null || viewName.isBlank()) {
            return false;
        }
        if (viewName.startsWith("redirect:") || viewName.startsWith("forward:")) {
            return false;
        }
        if (viewName.startsWith("auth/") || viewName.startsWith("fragments/")) {
            return false;
        }
        return !"error/403".equals(viewName)
                && !"error/404".equals(viewName)
                && !"payments/detail".equals(viewName);
    }
}
