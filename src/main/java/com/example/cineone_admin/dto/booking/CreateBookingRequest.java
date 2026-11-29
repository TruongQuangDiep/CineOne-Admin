package com.example.cineone_admin.dto.booking;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.List;

@JsonIgnoreProperties("totalAmount")
public record CreateBookingRequest(
        @NotNull @Positive Long showtimeId,
        @NotEmpty List<@NotNull @Positive Long> seatIds,
        List<@NotNull @Valid FnbLine> fnbItems,
        BigDecimal subtotal,
        BigDecimal discountAmount,
        String voucherCode) {

    public record FnbLine(@NotNull @Positive Long fnbId, @NotNull @Positive Integer quantity) {}
}
