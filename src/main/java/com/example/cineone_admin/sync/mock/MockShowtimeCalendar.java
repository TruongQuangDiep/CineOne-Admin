package com.example.cineone_admin.sync.mock;

import com.example.cineone_admin.dto.sync.NormalizedCatalogDTO.ShowtimeDTO;
import com.example.cineone_admin.dto.sync.ProviderReferenceDTO;

import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Cung mot ngay lich luon chon cung mot nhom suat chieu.
 */
public final class MockShowtimeCalendar {

    public List<ShowtimeDTO> expand(
            List<ShowtimeDTO> templates,
            LocalDate referenceDate,
            LocalDate fromDate,
            LocalDate toDate) {

        Map<ProviderReferenceDTO, Map<Long, List<ShowtimeDTO>>> rooms =
                new LinkedHashMap<>();

        // Moi phong co cac nhom lich mau rieng.
        for (ShowtimeDTO template : templates) {
            long pattern = ChronoUnit.DAYS.between(
                    referenceDate,
                    template.startTime().toLocalDate()
            );

            rooms.computeIfAbsent(
                    template.room(),
                    ignored -> new TreeMap<>()
            ).computeIfAbsent(
                    pattern,
                    ignored -> new ArrayList<>()
            ).add(template);
        }

        List<ShowtimeDTO> result = new ArrayList<>();

        // Bay ngay, bao gom ngay dong bo.
        for (int ahead = 0; ahead < 7; ahead++) {
            LocalDate date = referenceDate.plusDays(ahead);

            if (fromDate != null
                    && (date.isBefore(fromDate) || date.isAfter(toDate))) {
                continue;
            }

            for (Map<Long, List<ShowtimeDTO>> patterns : rooms.values()) {
                List<List<ShowtimeDTO>> choices =
                        new ArrayList<>(patterns.values());

                // Chon theo ngay tuyet doi, khong theo ngay chay dong bo.
                int choice = (int) Math.floorMod(
                        date.toEpochDay(),
                        (long) choices.size()
                );

                for (ShowtimeDTO template : choices.get(choice)) {
                    String id = template.externalId();
                    int separator = id.lastIndexOf("::");

                    if (separator < 0) {
                        throw new IllegalArgumentException(
                                "Missing date in mock showtime ID"
                        );
                    }

                    var start = date.atTime(
                            template.startTime().toLocalTime()
                    );

                    var duration = Duration.between(
                            template.startTime(),
                            template.endTime()
                    );

                    result.add(new ShowtimeDTO(
                            id.substring(0, separator) + "::" + date,
                            template.movie(),
                            template.room(),
                            start,
                            start.plus(duration),
                            template.basePrice(),
                            template.status()
                    ));
                }
            }
        }

        return List.copyOf(result);
    }
}