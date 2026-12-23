package com.example.cineone_admin.dto.ai;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.LocalTime;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SearchCriteriaResponse(
        String movieTitle,
        String genre,
        LocalDate date,
        TimeRangeResponse timeRange,
        LocationResponse location,
        String cinema,
        String brand,
        boolean requiresClarification,
        String clarificationQuestion,
        Double confidence,
        boolean usePreviousMovie,
        boolean anyDate,
        String intent
) {
    private static final String TIME_CLARIFICATION_PROMPT =
            "Bạn muốn xem khung giờ nào (sáng, chiều hay tối)?";

    public static SearchCriteriaResponse from(SearchCriteria criteria) {
        if (criteria == null) {
            return new SearchCriteriaResponse(null, null, null, null, null, null, null, false, null, null, false, false, null);
        }

        SearchCriteria.TimeRange tr = criteria.timeRange();
        TimeRangeResponse timeRangeResponse = tr == null
                ? null
                : new TimeRangeResponse(
                        tr.start(),
                        tr.end(),
                        tr.expression(),
                        tr.startDayOffset(),
                        tr.endDayOffset(),
                        tr.startInclusive(),
                        tr.endInclusive(),
                        tr.requiresClarification()
                );

        SearchCriteria.Location loc = criteria.location();
        LocationResponse locationResponse = loc == null
                ? null
                : new LocationResponse(
                        loc.type() != null ? loc.type().name() : null,
                        loc.text(),
                        null
                );

        String cinema = (loc != null && loc.type() == SearchCriteria.LocationType.CINEMA)
                ? loc.text()
                : null;
        String brand = (loc != null && loc.type() == SearchCriteria.LocationType.BRAND)
                ? loc.text()
                : null;

        boolean requiresClarification = tr != null && tr.requiresClarification();
        String clarificationQuestion = requiresClarification ? TIME_CLARIFICATION_PROMPT : null;

        return new SearchCriteriaResponse(
                criteria.movieTitle(),
                criteria.genre(),
                criteria.date(),
                timeRangeResponse,
                locationResponse,
                cinema,
                brand,
                requiresClarification,
                clarificationQuestion,
                null,
                criteria.usePreviousMovie(),
                criteria.anyDate(),
                criteria.intent() != null ? criteria.intent().name() : null
        );
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TimeRangeResponse(
            @JsonFormat(pattern = "HH:mm") LocalTime from,
            @JsonFormat(pattern = "HH:mm") LocalTime to,
            String expression,
            @JsonProperty("start_day_offset") Integer startDayOffset,
            @JsonProperty("end_day_offset") Integer endDayOffset,
            @JsonProperty("start_inclusive") Boolean startInclusive,
            @JsonProperty("end_inclusive") Boolean endInclusive,
            @JsonProperty("requires_clarification") boolean requiresClarification
    ) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LocationResponse(
            String mode,
            String value,
            Integer radiusKm
    ) {}
}
