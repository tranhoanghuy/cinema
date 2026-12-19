package com.cinetix.showtime.infrastructure.grpc;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.grpc.showtime.v1.ConfirmSeatsRequest;
import com.cinetix.grpc.showtime.v1.ConfirmSeatsResponse;
import com.cinetix.grpc.showtime.v1.HoldSeatsRequest;
import com.cinetix.grpc.showtime.v1.HoldSeatsResponse;
import com.cinetix.grpc.showtime.v1.ReleaseSeatsRequest;
import com.cinetix.grpc.showtime.v1.ReleaseSeatsResponse;
import com.cinetix.showtime.application.SeatReservationService;
import com.cinetix.showtime.application.SeatReservationService.HoldOutcome;
import com.cinetix.showtime.domain.model.SeatCategory;
import com.cinetix.showtime.domain.model.SeatOccupancyStatus;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShowtimeGrpcServiceImplTest {

    private final UUID showtimeId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID seatId = UUID.randomUUID();

    private SeatReservationService reservations;
    private ShowtimeGrpcServiceImpl grpc;

    @BeforeEach
    void setUp() {
        reservations = mock(SeatReservationService.class);
        grpc = new ShowtimeGrpcServiceImpl(mock(ShowtimeJpaRepository.class), reservations);
    }

    @Test
    void confirmSeats_success_returnsConfirmedSeats() {
        Instant at = Instant.parse("2026-12-19T10:00:00Z");
        when(reservations.confirm(showtimeId, List.of(seatId), bookingId)).thenReturn(at);

        ConfirmSeatsResponse response = call(observer -> grpc.confirmSeats(confirmRequest(), observer));

        assertThat(response.hasSuccess()).isTrue();
        assertThat(response.getSuccess().getConfirmedSeatIdsList()).containsExactly(seatId.toString());
        assertThat(response.getSuccess().getConfirmedAt().getSeconds()).isEqualTo(at.getEpochSecond());
    }

    @Test
    void confirmSeats_businessRejection_returnsItsErrorCode() {
        when(reservations.confirm(any(), any(), any()))
            .thenThrow(new BusinessException("SEATS_NOT_AVAILABLE", "taken"));

        ConfirmSeatsResponse response = call(observer -> grpc.confirmSeats(confirmRequest(), observer));

        assertThat(response.getError().getCode()).isEqualTo("SEATS_NOT_AVAILABLE");
    }

    @Test
    void confirmSeats_unexpectedFailure_returnsConfirmFailed() {
        when(reservations.confirm(any(), any(), any())).thenThrow(new IllegalStateException("db down"));

        ConfirmSeatsResponse response = call(observer -> grpc.confirmSeats(confirmRequest(), observer));

        assertThat(response.getError().getCode()).isEqualTo("CONFIRM_FAILED");
        assertThat(response.getError().getMessage()).isEqualTo("db down");
    }

    @Test
    void holdSeats_held_mapsServerPricesAndExpiry() {
        Instant expiresAt = Instant.parse("2026-12-19T10:10:00Z");
        SeatStatusEntry seat = SeatStatusEntry.builder().showtimeId(showtimeId).seatId(seatId).seatCode("A1")
            .category(SeatCategory.VIP).status(SeatOccupancyStatus.AVAILABLE).unitPrice(150_000).build();
        when(reservations.hold(showtimeId, List.of(seatId), bookingId, 600))
            .thenReturn(new HoldOutcome.Held(expiresAt, List.of(seat), 41));

        HoldSeatsResponse response = call(observer -> grpc.holdSeats(holdRequest(0), observer));

        assertThat(response.hasSuccess()).isTrue();
        assertThat(response.getSuccess().getRemainingSeats()).isEqualTo(41);
        assertThat(response.getSuccess().getHeldSeats(0).getPrice().getAmountMinorUnits()).isEqualTo(150_000);
        assertThat(response.getSuccess().getHeldSeats(0).getCategory()).isEqualTo("VIP");
    }

    @Test
    void holdSeats_rejected_mapsCodeAndUnavailableSeats() {
        when(reservations.hold(any(), any(), any(), anyInt())).thenReturn(new HoldOutcome.Rejected(
            "SEATS_HELD_BY_ANOTHER", "Seats held by another booking", List.of(seatId.toString())));

        HoldSeatsResponse response = call(observer -> grpc.holdSeats(holdRequest(120), observer));

        assertThat(response.getFailure().getError().getCode()).isEqualTo("SEATS_HELD_BY_ANOTHER");
        assertThat(response.getFailure().getUnavailableSeatsList()).containsExactly(seatId.toString());
        verify(reservations).hold(showtimeId, List.of(seatId), bookingId, 120);
    }

    @Test
    void releaseSeats_reportsOnlyActuallyReleasedCount() {
        when(reservations.release(any(), any(), any())).thenReturn(List.of());

        ReleaseSeatsResponse response = call(observer -> grpc.releaseSeats(ReleaseSeatsRequest.newBuilder()
            .setShowtimeId(showtimeId.toString()).setBookingId(bookingId.toString())
            .addSeatIds(seatId.toString()).build(), observer));

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getReleasedCount()).isZero();
    }

    private ConfirmSeatsRequest confirmRequest() {
        return ConfirmSeatsRequest.newBuilder()
            .setShowtimeId(showtimeId.toString()).setBookingId(bookingId.toString())
            .addSeatIds(seatId.toString()).build();
    }

    private HoldSeatsRequest holdRequest(int ttlSeconds) {
        return HoldSeatsRequest.newBuilder()
            .setShowtimeId(showtimeId.toString()).setBookingId(bookingId.toString())
            .addSeatIds(seatId.toString()).setTtlSeconds(ttlSeconds).build();
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(java.util.function.Consumer<StreamObserver<T>> rpc) {
        StreamObserver<T> observer = mock(StreamObserver.class);
        rpc.accept(observer);
        ArgumentCaptor<T> captor = ArgumentCaptor.forClass((Class<T>) Object.class);
        verify(observer).onNext(captor.capture());
        verify(observer).onCompleted();
        verify(observer, never()).onError(any());
        return captor.getValue();
    }
}
