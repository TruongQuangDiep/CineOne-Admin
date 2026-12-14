package com.example.cineone_admin.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VietnamPhoneUtilTests {

    @Test
    void normalizesVietnamesePhonePrefixesAndFormatting() {
        assertEquals("0911223344", VietnamPhoneUtil.normalize("0911 223-344"));
        assertEquals("0911223344", VietnamPhoneUtil.normalize("+84 (911) 223 344"));
        assertEquals("0911223344", VietnamPhoneUtil.normalize("84.911.223.344"));
    }

    @Test
    void returnsNullForMissingPhoneAndRejectsInvalidPhone() {
        assertNull(VietnamPhoneUtil.normalize("  "));
        assertThrows(IllegalArgumentException.class, () -> VietnamPhoneUtil.normalize("0123456789"));
    }
}
