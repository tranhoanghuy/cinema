package com.cinetix.booking.application.scheduler;

import com.cinetix.booking.application.saga.BookingSagaOrchestrator;
import com.cinetix.booking.domain.model.Booking;
import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.port.outbound.BookingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookingExpiryJobTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    private BookingRepository bookingRepository;
    private BookingSagaOrchestrator saga;
    private BookingExpiryJob job;

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        saga = mock(BookingSagaOrchestrator.class);
        job = new BookingExpiryJob(bookingRepository, saga, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void timesOutEveryExpiredBooking_usingTheInjectedClock() {
        Booking first = bookingWithId(UUID.randomUUID());
        Booking second = bookingWithId(UUID.randomUUID());
        when(bookingRepository.findExpiredPendingBookings(eq(NOW), anyInt())).thenReturn(List.of(first, second));

        job.checkExpiredBookings();

        verify(saga).onPaymentTimeout(first.getId().value());
        verify(saga).onPaymentTimeout(second.getId().value());
    }

    @Test
    void oneFailingBooking_doesNotBlockTheRest() {
        UUID brokenId = UUID.randomUUID();
        UUID healthyId = UUID.randomUUID();
        Booking broken = bookingWithId(brokenId);
        Booking healthy = bookingWithId(healthyId);
        when(bookingRepository.findExpiredPendingBookings(eq(NOW), anyInt())).thenReturn(List.of(broken, healthy));
        doThrow(new IllegalStateException("showtime down")).when(saga).onPaymentTimeout(brokenId);

        job.checkExpiredBookings();

        verify(saga).onPaymentTimeout(healthyId);
    }

    @Test
    void doesNothing_whenNoBookingHasExpired() {
        when(bookingRepository.findExpiredPendingBookings(eq(NOW), anyInt())).thenReturn(List.of());

        job.checkExpiredBookings();

        verify(saga, never()).onPaymentTimeout(org.mockito.ArgumentMatchers.any());
    }

    private static Booking bookingWithId(UUID id) {
        Booking booking = mock(Booking.class);
        when(booking.getId()).thenReturn(BookingId.of(id));
        return booking;
    }
}
