package com.example.cineone_admin.util;

import java.text.Normalizer;
import java.util.Locale;

public final class GenreNames {

    private GenreNames() {
    }

    public static String display(String name) {
        if (name == null || name.isBlank()) {
            return "";
        }

        String original = name.strip().replaceAll("\\s+", " ");
        String normalized = fold(original);

        // Chỉ gộp các tên thể loại đã xác định là tương đương.
        String candidate = normalized.startsWith("phim ")
                ? normalized.substring(5).strip()
                : normalized;

        return switch (candidate) {
            case "hanh dong" -> "Hành Động";
            case "hai" -> "Hài";
            case "gia dinh" -> "Gia Đình";
            case "hoat hinh" -> "Hoạt Hình";
            case "khoa hoc vien tuong" -> "Khoa Học Viễn Tưởng";
            case "kinh di" -> "Kinh Dị";
            case "phieu luu" -> "Phiêu Lưu";
            case "tam ly" -> "Tâm Lý";
            case "tinh cam" -> "Tình Cảm";
            case "lang man" -> "Lãng Mạn";
            case "hinh su" -> "Hình Sự";
            case "bi an" -> "Bí Ẩn";
            case "chien tranh" -> "Chiến Tranh";
            case "lich su" -> "Lịch Sử";
            case "tai lieu" -> "Tài Liệu";
            case "am nhac" -> "Âm Nhạc";
            case "gia tuong" -> "Giả Tưởng";
            case "mien tay" -> "Miền Tây";
            default -> original;
        };
    }

    public static String key(String name) {
        return fold(display(name));
    }

    private static String fold(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .strip()
                .replaceAll("\\s+", " ");
    }
}