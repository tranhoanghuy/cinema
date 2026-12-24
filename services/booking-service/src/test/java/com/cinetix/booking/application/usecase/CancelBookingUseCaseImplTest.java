package com.cinetix.booking.application.usecase;

import com.cinetix.booking.application.saga.BookingSagaOrchestrator;
import com.cinetix.booking.domain.model.Booking;
import com.cinetix.booking.domain.model.BookingStatus;
import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.CustomerId;
import com.cinetix.booking.domain.port.outbound.BookingRepository;
import com.cinetix.booking.domain.port.outbound.EventPublisherPort;
import com.cinetix.booking.domain.port.outbound.PromotionPort;
import com.cinetix.booking.domain.port.outbound.ShowtimePort;
import com.cinetix.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CancelBookingUseCaseImplTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final BookingRepository repo = mock(BookingRepository.class);
    private final BookingSagaOrchestrator saga = mock(BookingSagaOrchestrator.class);
    private final ShowtimePort showtimePort = mock(ShowtimePort.class);
    private final Booking booking = mock(Booking.class);
    private CancelBookingUseCaseImpl useCase;

    @BeforeEach
    void setUp() {
        when(repo.findById(BookingId.of(bookingId))).thenReturn(Optional.of(booking));
        when(booking.getCustomerId()).thenReturn(CustomerId.of(owner));
        useCase = new CancelBookingUseCaseImpl(repo, saga, Clock.systemUTC(), mock(EventPublisherPort.class),
            showtimePort, mock(PromotionPort.class));
    }

    @Test
    void paymentPending_goesThroughTheSagaThatClosesThePayment() {
        when(booking.getStatus()).thenReturn(BookingStatus.PAYMENT_PENDING);

        useCase.execute(bookingId, owner);

        verify(saga).onCustomerCancel(bookingId);
        verify(saga, never()).onPaymentFailed(any(), anyString());
    }

    @Test
    void confirming_isRefused_becauseThePaymentIsAlreadyTaken() {
        // Treating it as a payment failure released the seats and cancelled without a refund.
        when(booking.getStatus()).thenReturn(BookingStatus.CONFIRMING);

        assertThatThrownBy(() -> useCase.execute(bookingId, owner))
            .isInstanceOf(BusinessException.class)
            .satisfies(e -> assertThat(((BusinessException) e).getErrorCode()).isEqualTo("BOOKING_CONFIRMING"));
        verifyNoInteractions(saga, showtimePort);
    }
}
