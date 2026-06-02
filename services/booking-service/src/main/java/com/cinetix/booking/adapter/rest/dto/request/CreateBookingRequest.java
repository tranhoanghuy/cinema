package com.cinetix.booking.adapter.rest.dto.request;

import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public record CreateBookingRequest(
    @NotNull UUID showtimeId,
    @NotNull UUID cinemaId,
    @NotNull UUID movieId,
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

    public record ComboItem(
        String comboId,
        @NotBlank String name,
        @Min(1) int quantity,
        @Min(0) long unitPrice
    ) {
        public long subtotal() { return unitPrice * quantity; }
    }
}
