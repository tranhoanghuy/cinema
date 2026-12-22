package com.cinetix.showtime.application;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.showtime.application.SeatReservationService.HoldOutcome;
import com.cinetix.showtime.domain.model.SeatCategory;
import com.cinetix.showtime.domain.model.SeatOccupancyStatus;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.domain.model.Showtime;
import com.cinetix.showtime.domain.model.ShowtimeStatus;
import com.cinetix.showtime.infrastructure.persistence.SeatStatusJpaRepository;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.infrastructure.redis.RedisSeatHoldAdapter;
import com.cinetix.showtime.infrastructure.websocket.SeatStatusBroadcaster;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SeatReservationServiceTest {

    private final UUID showtimeId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID s1 = UUID.randomUUID();
    private final UUID s2 = UUID.randomUUID();
    private final List<UUID> seats = List.of(s1, s2);

    private ShowtimeJpaRepository showtimeRepo;
    private SeatStatusJpaRepository seatRepo;
    private RedisSeatHoldAdapter seatHolds;
    private SeatStatusBroadcaster broadcaster;
    private PlatformTransactionManager txManager;
    private Showtime showtime;
    private SeatReservationService service;

    @BeforeEach
    void setUp() {
        showtimeRepo = mock(ShowtimeJpaRepository.class);
        seatRepo = mock(SeatStatusJpaRepository.class);
        seatHolds = mock(RedisSeatHoldAdapter.class);
        broadcaster = mock(SeatStatusBroadcaster.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        showtime = mock(Showtime.class);
        when(showtime.getStatus()).thenReturn(ShowtimeStatus.ON_SALE);
        when(showtime.getAvailableSeats()).thenReturn(100);
        when(showtimeRepo.findById(any())).thenReturn(Optional.of(showtime));

        service = new SeatReservationService(showtimeRepo, seatRepo, seatHolds, broadcaster,
            new TransactionTemplate(txManager));
    }

    @Nested
    class Confirm {

        @BeforeEach
        void noForeignHolds() {
            when(seatHolds.seatsHeldByOthers(showtimeId, seats, bookingId)).thenReturn(List.of());
        }

        @Test
        void booksSeats_commitsBeforeReleasingHolds_thenBroadcasts() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(2);

            service.confirm(showtimeId, seats, bookingId);

            InOrder order = inOrder(seatRepo, showtime, txManager, seatHolds, broadcaster);
            order.verify(seatRepo).markBooked(eq(showtimeId), eq(seats), eq(bookingId), any());
            order.verify(showtime).decrementAvailableSeats(2);
            order.verify(txManager).commit(any());
            order.verify(seatHolds).releaseSeats(showtimeId, seats, bookingId);
            order.verify(broadcaster).broadcastSeatUpdate(showtimeId, List.of(s1.toString(), s2.toString()), "BOOKED");
        }

        @Test
        void seatHeldByAnotherBooking_isRejected_withoutTouchingTheDatabase() {
            when(seatHolds.seatsHeldByOthers(showtimeId, seats, bookingId)).thenReturn(List.of(s2));

            assertThatThrownBy(() -> service.confirm(showtimeId, seats, bookingId))
                .isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo("SEATS_HELD_BY_ANOTHER"));

            verifyNoInteractions(seatRepo, txManager, broadcaster);
            verify(seatHolds, never()).releaseSeats(any(), any(), any());
        }

        @Test
        void fewerRowsBookedThanRequested_rollsBack_andKeepsHolds() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(1);
            when(seatRepo.countBookedBy(showtimeId, seats, bookingId)).thenReturn(0L);

            assertThatThrownBy(() -> service.confirm(showtimeId, seats, bookingId))
                .isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo("SEATS_NOT_AVAILABLE"));

            verify(txManager).rollback(any());
            verify(txManager, never()).commit(any());
            verify(showtime, never()).decrementAvailableSeats(anyInt());
            verify(seatHolds, never()).releaseSeats(any(), any(), any());
            verifyNoInteractions(broadcaster);
        }

        @Test
        void retriedAfterSuccess_isIdempotent_andDoesNotDecrementAgain() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(0);
            when(seatRepo.countBookedBy(showtimeId, seats, bookingId)).thenReturn(2L);

            Instant confirmedAt = service.confirm(showtimeId, seats, bookingId);

            assertThat(confirmedAt).isNotNull();
            verify(showtime, never()).decrementAvailableSeats(anyInt());
            verify(txManager).commit(any());
            verify(seatHolds).releaseSeats(showtimeId, seats, bookingId);
            verifyNoInteractions(broadcaster);
        }

        @Test
        void optimisticLockOnShowtimeCounter_retriesTheWholeTransaction() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(2);
            doThrow(new ObjectOptimisticLockingFailureException(Showtime.class, showtimeId))
                .doNothing()
                .when(txManager).commit(any());

            service.confirm(showtimeId, seats, bookingId);

            verify(seatRepo, times(2)).markBooked(eq(showtimeId), eq(seats), eq(bookingId), any());
            verify(seatHolds).releaseSeats(showtimeId, seats, bookingId);
        }

        @Test
        void optimisticLock_givesUpAfterThreeAttempts() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(2);
            doThrow(new ObjectOptimisticLockingFailureException(Showtime.class, showtimeId))
                .when(txManager).commit(any());

            assertThatThrownBy(() -> service.confirm(showtimeId, seats, bookingId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

            verify(seatRepo, times(3)).markBooked(eq(showtimeId), eq(seats), eq(bookingId), any());
            verify(seatHolds, never()).releaseSeats(any(), any(), any());
        }

        @Test
        void redisCleanupFailureAfterCommit_stillConfirms() {
            when(seatRepo.markBooked(eq(showtimeId), eq(seats), eq(bookingId), any())).thenReturn(2);
            doThrow(new IllegalStateException("redis down")).when(seatHolds).releaseSeats(any(), any(), any());

            Instant confirmedAt = service.confirm(showtimeId, seats, bookingId);

            assertThat(confirmedAt).isNotNull();
            verify(broadcaster).broadcastSeatUpdate(eq(showtimeId), anyList(), eq("BOOKED"));
        }
    }

    @Nested
    class Hold {

        @Test
        void heldSeats_areBroadcast_andReturnedWithServerPrices() {
            when(seatRepo.findByShowtimeIdAndSeatIdIn(showtimeId, seats))
                .thenReturn(List.of(seat(s1, SeatOccupancyStatus.AVAILABLE), seat(s2, SeatOccupancyStatus.AVAILABLE)));
            Instant expiresAt = Instant.now().plusSeconds(600);
            when(seatHolds.holdSeats(showtimeId, seats, bookingId, 600))
                .thenReturn(RedisSeatHoldAdapter.HoldResult.success(expiresAt));

            HoldOutcome outcome = service.hold(showtimeId, seats, bookingId, 600);

            assertThat(outcome).isInstanceOfSatisfying(HoldOutcome.Held.class, held -> {
                assertThat(held.expiresAt()).isEqualTo(expiresAt);
                assertThat(held.seats()).hasSize(2);
                assertThat(held.remainingSeats()).isEqualTo(98);
            });
            verify(broadcaster).broadcastSeatUpdate(showtimeId, List.of(s1.toString(), s2.toString()), "HELD", expiresAt);
        }

        @Test
        void seatAlreadyBooked_isRejected_beforeTouchingRedis() {
            when(seatRepo.findByShowtimeIdAndSeatIdIn(showtimeId, seats))
                .thenReturn(List.of(seat(s1, SeatOccupancyStatus.AVAILABLE), seat(s2, SeatOccupancyStatus.BOOKED)));

            HoldOutcome outcome = service.hold(showtimeId, seats, bookingId, 600);

            assertThat(outcome).isEqualTo(new HoldOutcome.Rejected(
                "SEATS_ALREADY_BOOKED", "Seats are already booked", List.of(s2.toString())));
            verifyNoInteractions(seatHolds, broadcaster);
        }

        @Test
        void seatHeldByAnotherBooking_isRejected_withoutBroadcast() {
            when(seatRepo.findByShowtimeIdAndSeatIdIn(showtimeId, seats))
                .thenReturn(List.of(seat(s1, SeatOccupancyStatus.AVAILABLE), seat(s2, SeatOccupancyStatus.AVAILABLE)));
            when(seatHolds.holdSeats(showtimeId, seats, bookingId, 600))
                .thenReturn(RedisSeatHoldAdapter.HoldResult.failure(List.of(s1.toString())));

            HoldOutcome outcome = service.hold(showtimeId, seats, bookingId, 600);

            assertThat(outcome).isInstanceOfSatisfying(HoldOutcome.Rejected.class, r -> {
                assertThat(r.code()).isEqualTo("SEATS_HELD_BY_ANOTHER");
                assertThat(r.unavailableSeats()).containsExactly(s1.toString());
            });
            verifyNoInteractions(broadcaster);
        }

        @Test
        void unknownSeat_isRejected() {
            when(seatRepo.findByShowtimeIdAndSeatIdIn(showtimeId, seats))
                .thenReturn(List.of(seat(s1, SeatOccupancyStatus.AVAILABLE)));

            assertThat(service.hold(showtimeId, seats, bookingId, 600))
                .isInstanceOfSatisfying(HoldOutcome.Rejected.class, r -> assertThat(r.code()).isEqualTo("SEATS_NOT_FOUND"));
        }

        @Test
        void showtimeNotOnSale_isRejected() {
            when(showtime.getStatus()).thenReturn(ShowtimeStatus.SCHEDULED);

            assertThat(service.hold(showtimeId, seats, bookingId, 600))
                .isInstanceOfSatisfying(HoldOutcome.Rejected.class, r -> assertThat(r.code()).isEqualTo("SHOWTIME_NOT_ON_SALE"));
            verifyNoInteractions(seatHolds);
        }

        @Test
        void unknownShowtime_isRejected() {
            when(showtimeRepo.findById(any())).thenReturn(Optional.empty());

            assertThat(service.hold(showtimeId, seats, bookingId, 600))
                .isInstanceOfSatisfying(HoldOutcome.Rejected.class, r -> assertThat(r.code()).isEqualTo("SHOWTIME_NOT_FOUND"));
        }
    }

    @Nested
    class Release {

        @Test
        void broadcastsOnlySeatsThatWereActuallyReleased() {
            when(seatHolds.releaseSeats(showtimeId, seats, bookingId)).thenReturn(List.of(s1));

            List<UUID> released = service.release(showtimeId, seats, bookingId);

            assertThat(released).containsExactly(s1);
            verify(broadcaster).broadcastSeatUpdate(showtimeId, List.of(s1.toString()), "AVAILABLE");
        }

        @Test
        void nothingReleased_noBroadcast() {
            when(seatHolds.releaseSeats(showtimeId, seats, bookingId)).thenReturn(List.of());

            service.release(showtimeId, seats, bookingId);

            verify(broadcaster, never()).broadcastSeatUpdate(any(), anyList(), anyString());
        }

        @Test
        void forceRelease_broadcastsReleasedSeats() {
            when(seatHolds.forceReleaseByBooking(bookingId, showtimeId)).thenReturn(List.of(s2));

            assertThat(service.forceRelease(bookingId, showtimeId)).containsExactly(s2);
            verify(broadcaster).broadcastSeatUpdate(showtimeId, List.of(s2.toString()), "AVAILABLE");
        }
    }

    @Nested
    class HoldExpired {

        @Test
        void freeSeat_isBroadcastAsAvailable() {
            when(seatHolds.getHolder(showtimeId, s1)).thenReturn(null);
            when(seatRepo.findByShowtimeIdAndSeatId(showtimeId, s1))
                .thenReturn(Optional.of(seat(s1, SeatOccupancyStatus.AVAILABLE)));

            service.onHoldExpired(showtimeId, s1);

            verify(broadcaster).broadcastSeatUpdate(showtimeId, List.of(s1.toString()), "AVAILABLE");
        }

        @Test
        void seatHeldAgainBeforeTheEventArrived_isNotBroadcast() {
            when(seatHolds.getHolder(showtimeId, s1)).thenReturn(UUID.randomUUID().toString());

            service.onHoldExpired(showtimeId, s1);

            verifyNoInteractions(broadcaster);
        }

        @Test
        void seatAlreadyBooked_isNotBroadcastAsAvailable() {
            when(seatRepo.findByShowtimeIdAndSeatId(showtimeId, s1))
                .thenReturn(Optional.of(seat(s1, SeatOccupancyStatus.BOOKED)));

            service.onHoldExpired(showtimeId, s1);

            verifyNoInteractions(broadcaster);
        }

        @Test
        void unknownSeat_isIgnored() {
            when(seatRepo.findByShowtimeIdAndSeatId(showtimeId, s1)).thenReturn(Optional.empty());

            service.onHoldExpired(showtimeId, s1);

            verifyNoInteractions(broadcaster);
        }
    }

    private SeatStatusEntry seat(UUID seatId, SeatOccupancyStatus status) {
        return SeatStatusEntry.builder()
            .showtimeId(showtimeId).seatId(seatId).seatCode("A" + seatId.toString().charAt(0))
            .category(SeatCategory.STANDARD).status(status).unitPrice(100_000)
            .build();
    }
}
