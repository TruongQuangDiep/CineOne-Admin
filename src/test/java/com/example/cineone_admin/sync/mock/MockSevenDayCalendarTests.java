package com.example.cineone_admin.sync.mock;

import com.example.cineone_admin.dto.sync.NormalizedCatalogDTO.ShowtimeDTO;
import com.example.cineone_admin.dto.sync.ProviderReferenceDTO;
import com.example.cineone_admin.dto.sync.SyncRequestDTO;
import com.example.cineone_admin.enums.SyncMode;

import java.time.*;
import java.util.*;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.DefaultResourceLoader;

import static com.example.cineone_admin.enums.ProviderEntityType.SHOWTIME;
import static org.junit.jupiter.api.Assertions.*;

class MockSevenDayCalendarTests {

    private MockCinemaAdapter adapter(String code) {
        return new MockCinemaAdapter(
                code,
                code,
                Set.of("CGV", "BETA", "MEGAGS").contains(code),
                new MockSourceReader(
                        new DefaultResourceLoader(),
                        "classpath:mock/data_source/"
                ),
                Clock.fixed(
                        Instant.parse("2030-12-24T17:30:00Z"),
                        ZoneOffset.UTC
                )
        );
    }

    private List<ShowtimeDTO> shows(
            MockCinemaAdapter adapter,
            LocalDate day,
            LocalDate from,
            LocalDate to) {

        var result = adapter.sync(
                new SyncRequestDTO(
                        Set.of(SHOWTIME),
                        SyncMode.FULL,
                        from,
                        to,
                        null
                ),
                day
        );

        assertTrue(result.isSuccessful(), result.errors().toString());
        return result.data().showtimes();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CGV", "BETA", "MEGAGS", "GALAXY", "LOTTE", "CINESTAR"
    })
    void sameDateIsStableAcrossRepeatedRunsAndCalendarBoundaries(
            String code) {

        var adapter = adapter(code);
        LocalDate first = LocalDate.of(2030, 12, 25);

        Map<String, ShowtimeDTO> saved = new HashMap<>();
        Map<ProviderReferenceDTO, List<ShowtimeDTO>> rooms =
                new HashMap<>();

        for (int day = 0; day < 32; day++) {
            LocalDate reference = first.plusDays(day);
            var rows = shows(adapter, reference, null, null);

            // Chay lai cung ngay phai cho cung ket qua.
            assertEquals(
                    rows,
                    shows(adapter, reference, null, null)
            );

            Map<ProviderReferenceDTO, Set<LocalDate>> dates =
                    new HashMap<>();

            for (var show : rows) {
                dates.computeIfAbsent(
                        show.room(),
                        ignored -> new HashSet<>()
                ).add(show.startTime().toLocalDate());

                var previous = saved.get(show.externalId());

                if (previous != null) {
                    assertEquals(
                            previous,
                            show,
                            "Same date must preserve the full payload"
                    );
                    continue;
                }

                var existing = rooms.computeIfAbsent(
                        show.room(),
                        ignored -> new ArrayList<>()
                );

                assertFalse(
                        existing.stream().anyMatch(other ->
                                other.startTime().isBefore(show.endTime())
                                && other.endTime().isAfter(show.startTime())
                        ),
                        show.externalId()
                );

                existing.add(show);
                saved.put(show.externalId(), show);
            }

            assertFalse(dates.isEmpty());

            for (var roomDates : dates.values()) {
                assertEquals(7, roomDates.size());

                for (int i = 0; i < 7; i++) {
                    assertTrue(
                            roomDates.contains(reference.plusDays(i))
                    );
                }
            }
        }

        // Bo loc ngay chi loc ket qua, khong doi nhom lich.
        LocalDate from = first.plusDays(2);
        LocalDate to = first.plusDays(3);

        var expected = shows(adapter, first, null, null)
                .stream()
                .filter(show ->
                        !show.startTime().toLocalDate().isBefore(from)
                        && !show.startTime().toLocalDate().isAfter(to)
                )
                .toList();

        assertEquals(
                expected,
                shows(adapter, first, from, to)
        );

        // Kiem tra ngay nhuan.
        LocalDate leap = LocalDate.of(2028, 2, 29);

        var leapEarlier = shows(
                adapter, leap.minusDays(2), leap, leap
        );

        assertFalse(leapEarlier.isEmpty());

        assertEquals(
                leapEarlier,
                shows(adapter, leap, leap, leap)
        );

        // Dong ho test dang la ngay tiep theo tai Viet Nam.
        var vietnam = adapter.sync(new SyncRequestDTO(
                Set.of(SHOWTIME),
                SyncMode.FULL,
                null,
                null,
                null
        ));

        assertTrue(vietnam.isSuccessful());

        var calendarDates = new HashSet<>(
                vietnam.data().showtimes().stream()
                        .map(show -> show.startTime().toLocalDate())
                        .toList()
        );

        assertEquals(7, calendarDates.size());
        assertTrue(calendarDates.contains(first));
        assertTrue(calendarDates.contains(first.plusDays(6)));
    }
}