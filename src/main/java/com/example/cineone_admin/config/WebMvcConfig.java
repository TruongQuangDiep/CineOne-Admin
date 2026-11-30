package com.example.cineone_admin.config;

import com.example.cineone_admin.controller.AdminNotificationAdvice;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Autowired(required = false)
    private AdminNotificationAdvice adminNotificationAdvice;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (adminNotificationAdvice != null) {
            registry.addInterceptor(adminNotificationAdvice);
        }
    }
}
