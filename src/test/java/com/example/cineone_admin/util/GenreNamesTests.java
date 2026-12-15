package com.example.cineone_admin.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GenreNamesTests {

    @Test
    void groupsEquivalentVietnameseGenres() {
        assertEquals(
                GenreNames.key("Hài"),
                GenreNames.key("Phim Hài")
        );

        assertEquals(
                GenreNames.key("Hành Động"),
                GenreNames.key("  Phim   Hành Động  ")
        );

        assertEquals("Hài", GenreNames.display("Phim Hài"));
    }

    @Test
    void keepsDifferentGenresSeparate() {
        assertNotEquals(
                GenreNames.key("Hài"),
                GenreNames.key("Hành Động")
        );
    }
}