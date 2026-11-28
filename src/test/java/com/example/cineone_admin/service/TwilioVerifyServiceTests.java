package com.example.cineone_admin.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TwilioVerifyServiceTests {

    private final TwilioVerifyService service = new TwilioVerifyService();

    @Test
    void formatToE164_ConvertsVietnamesePhoneFormatsCorrectly() {
        assertEquals("+84911223344", service.formatToE164("0911223344"));
        assertEquals("+84911223344", service.formatToE164("0911 223 344"));
        assertEquals("+84911223344", service.formatToE164("+84911223344"));
        assertEquals("+84911223344", service.formatToE164("911223344"));
        assertEquals("", service.formatToE164(null));
    }

    @Test
    void sendAndCheckSmsOtp_ReturnFalseSafelyWhenTwilioNotInitialized() {
        // Khi chạy unit test offline / chưa init Twilio SDK -> bắt exception và trả false, không làm sập luồng
        assertFalse(service.sendSmsOtp("0911223344"));
        assertFalse(service.checkSmsOtp("0911223344", "123456"));
    }
}