package com.example.cineone_admin.util;

import java.util.List;

public final class VietnamPhoneUtil {

    private VietnamPhoneUtil() {
    }

    public static String normalize(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            return null;
        }

        String phone = rawPhone.trim().replaceAll("[\\s().-]", "");

        if (phone.startsWith("+84")) {
            phone = "0" + phone.substring(3);
        } else if (phone.startsWith("84")) {
            phone = "0" + phone.substring(2);
        }

        if (!phone.matches("0[35789]\\d{8}")) {
            throw new IllegalArgumentException("Số điện thoại di động Việt Nam không hợp lệ.");
        }

        return phone;
    }

    public static List<String> variants(String localPhone) {
        String nationalNumber = localPhone.substring(1);
        return List.of(localPhone, "+84" + nationalNumber, "84" + nationalNumber);
    }
}
