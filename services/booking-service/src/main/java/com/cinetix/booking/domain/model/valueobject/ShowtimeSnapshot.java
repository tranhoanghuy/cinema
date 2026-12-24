package com.cinetix.booking.domain.model.valueobject;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.Instant;
import java.util.UUID;

/**
 * What the customer bought, copied from showtime-service when the booking is created. Booking history,
 * tickets and notifications read it from here (event-carried state) instead of calling back.
 * The text fields are null for bookings created before this snapshot existed.
 */
@Embeddable
public record ShowtimeSnapshot(
    @Column(name = "movie_id", nullable = false) UUID movieId,
    @Column(name = "movie_title", length = 500) String movieTitle,
    @Column(name = "cinema_id", nullable = false) UUID cinemaId,
    @Column(name = "cinema_name", length = 300) String cinemaName,
    @Column(name = "screen_name", length = 100) String screenName,
    @Column(name = "showtime_start") Instant startTime
) {}
