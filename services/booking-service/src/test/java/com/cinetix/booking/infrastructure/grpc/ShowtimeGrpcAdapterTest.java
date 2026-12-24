package com.cinetix.booking.infrastructure.grpc;

import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.SeatId;
import com.cinetix.booking.domain.model.valueobject.ShowtimeId;
import com.cinetix.booking.domain.port.outbound.ShowtimePort.HoldResult;
import com.cinetix.grpc.common.v1.Money;
import com.cinetix.booking.domain.model.valueobject.ShowtimeSnapshot;
import com.cinetix.common.exception.BusinessException;
import com.cinetix.grpc.common.v1.Error;
import com.cinetix.grpc.showtime.v1.GetShowtimeResponse;
import com.cinetix.grpc.showtime.v1.HoldSeatsResponse;
import com.cinetix.grpc.showtime.v1.ShowtimeDetail;
import io.grpc.Status;
import com.cinetix.grpc.showtime.v1.HoldSeatsSuccess;
import com.cinetix.grpc.showtime.v1.SeatHoldDetail;
import com.cinetix.grpc.showtime.v1.ShowtimeServiceGrpc;
import com.google.protobuf.Timestamp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A7: the hold response carries the authoritative seat price; it must reach the domain. */
class ShowtimeGrpcAdapterTest {

    private ShowtimeServiceGrpc.ShowtimeServiceBlockingStub stub;
    private ShowtimeGrpcAdapter adapter;

    @BeforeEach
    void setUp() {
        stub = mock(ShowtimeServiceGrpc.ShowtimeServiceBlockingStub.class);
        when(stub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(stub);
        adapter = new ShowtimeGrpcAdapter();
        ReflectionTestUtils.setField(adapter, "stub", stub);
    }

    @Test
    void getShowtime_mapsSnapshot() {
        UUID movie = UUID.randomUUID(), cinema = UUID.randomUUID();
        when(stub.getShowtime(any())).thenReturn(GetShowtimeResponse.newBuilder()
            .setShowtime(ShowtimeDetail.newBuilder()
                .setShowtimeId(UUID.randomUUID().toString())
                .setMovieId(movie.toString()).setMovieTitle("Dune")
                .setCinemaId(cinema.toString()).setCinemaName("CGV Vincom")
                .setScreenId(UUID.randomUUID().toString()).setScreenName("Screen 3")
                .setStartTime(Timestamp.newBuilder().setSeconds(1_800_000_000L)))
            .build());

        ShowtimeSnapshot s = adapter.getShowtime(ShowtimeId.of(UUID.randomUUID()));

        assertThat(s).isEqualTo(new ShowtimeSnapshot(movie, "Dune", cinema, "CGV Vincom", "Screen 3",
            java.time.Instant.ofEpochSecond(1_800_000_000L)));
    }

    @Test
    void getShowtime_errorResponse_isNotFound() {
        when(stub.getShowtime(any())).thenReturn(GetShowtimeResponse.newBuilder()
            .setError(Error.newBuilder().setCode("NOT_FOUND").setMessage("x")).build());
        assertThatThrownBy(() -> adapter.getShowtime(ShowtimeId.of(UUID.randomUUID())))
            .isInstanceOf(BusinessException.class).hasFieldOrPropertyWithValue("errorCode", "SHOWTIME_NOT_FOUND");
    }

    @Test
    void getShowtime_transportFailure_isUnavailable() {
        when(stub.getShowtime(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        assertThatThrownBy(() -> adapter.getShowtime(ShowtimeId.of(UUID.randomUUID())))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("errorCode", "SHOWTIME_SERVICE_UNAVAILABLE");
    }

    @Test
    void holdSeats_mapsServerPriceOfEachHeldSeat() {
        String seatId = UUID.randomUUID().toString();
        when(stub.holdSeats(any())).thenReturn(HoldSeatsResponse.newBuilder()
            .setSuccess(HoldSeatsSuccess.newBuilder()
                .setExpiresAt(Timestamp.newBuilder().setSeconds(1_800_000_000L))
                .addHeldSeats(SeatHoldDetail.newBuilder()
                    .setSeatId(seatId).setSeatCode("B5").setCategory("VIP")
                    .setPrice(Money.newBuilder().setAmountMinorUnits(120_000).setCurrency("VND"))))
            .build());

        HoldResult result = adapter.holdSeats(ShowtimeId.of(UUID.randomUUID()),
            List.of(SeatId.of(UUID.fromString(seatId))), BookingId.generate(), 600);

        assertThat(result).isInstanceOfSatisfying(HoldResult.Success.class, s ->
            assertThat(s.heldSeats().get(0).price().toLong()).isEqualTo(120_000));
    }
}
