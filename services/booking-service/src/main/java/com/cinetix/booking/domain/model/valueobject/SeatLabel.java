package com.cinetix.booking.domain.model.valueobject;

/** How showtime-service names a held seat. Replaces the client-sent code and category. */
public record SeatLabel(String seatCode, String category) {}
