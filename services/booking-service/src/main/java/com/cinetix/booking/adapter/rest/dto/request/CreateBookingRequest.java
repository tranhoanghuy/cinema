package com.cinetix.booking.adapter.rest.dto.request;

import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public record CreateBookingRequest(
    // cinema and movie are taken from showtime-service, not from the client.
    @NotNull UUID showtimeId,
    @NotEmpty @Size(min = 1, max = 8) List<SeatRequest> seats,
    @NotBlank String paymentMethod,
    String voucherCode,
    List<ComboItem> combos
) {
    public record SeatRequest(
        @NotNull UUID seatId,
        @NotBlank String seatCode,
        @NotBlank String category,
        @Min(0) long price
    ) {}

    /** name/unitPrice are display-only and ignored; the server prices combos from the catalog (A7). */
    public record ComboItem(
        @NotNull UUID comboId,
        String name,
        @Min(1) @Max(20) int quantity,
        Long unitPrice
    ) {}
}
