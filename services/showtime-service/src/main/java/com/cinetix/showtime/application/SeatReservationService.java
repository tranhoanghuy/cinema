package com.cinetix.showtime.application;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.domain.model.Showtime;
import com.cinetix.showtime.domain.model.valueobject.ShowtimeId;
import com.cinetix.showtime.infrastructure.persistence.SeatStatusJpaRepository;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.infrastructure.redis.RedisSeatHoldAdapter;
import com.cinetix.showtime.infrastructure.websocket.SeatStatusBroadcaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Seat hold / confirm / release. Database work runs in explicit transactions; Redis cleanup and
 * broadcasts happen only after commit, so callers never see success for uncommitted state.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SeatReservationService {

    static final int MAX_CONFIRM_ATTEMPTS = 3;

    private final ShowtimeJpaRepository showtimeRepo;
    private final SeatStatusJpaRepository seatStatusRepo;
    private final RedisSeatHoldAdapter seatHolds;
    private final SeatStatusBroadcaster broadcaster;
    private final TransactionTemplate tx;

    public sealed interface HoldOutcome {
        record Held(Instant expiresAt, List<SeatStatusEntry> seats, int remainingSeats) implements HoldOutcome {}
        record Rejected(String code, String message, List<String> unavailableSeats) implements HoldOutcome {}
    }

    public HoldOutcome hold(UUID showtimeId, List<UUID> seatIds, UUID bookingId, int ttlSeconds) {
        Showtime showtime = showtimeRepo.findById(ShowtimeId.of(showtimeId)).orElse(null);
        if (showtime == null)
            return new HoldOutcome.Rejected("SHOWTIME_NOT_FOUND", "Showtime not found", List.of());
        if (!showtime.getStatus().isSellable())
            return new HoldOutcome.Rejected("SHOWTIME_NOT_ON_SALE",
                "Showtime is not on sale: " + showtime.getStatus(), List.of());

        List<SeatStatusEntry> seats = seatStatusRepo.findByShowtimeIdAndSeatIdIn(showtimeId, seatIds);
        if (seats.size() != seatIds.size())
            return new HoldOutcome.Rejected("SEATS_NOT_FOUND", "Some seats not found", List.of());

        List<String> booked = seats.stream()
            .filter(s -> !s.isAvailableInDb())
            .map(s -> s.getSeatId().toString())
            .toList();
        if (!booked.isEmpty())
            return new HoldOutcome.Rejected("SEATS_ALREADY_BOOKED", "Seats are already booked", booked);

        RedisSeatHoldAdapter.HoldResult result = seatHolds.holdSeats(showtimeId, seatIds, bookingId, ttlSeconds);
        if (!result.success())
            return new HoldOutcome.Rejected("SEATS_HELD_BY_ANOTHER", "Seats held by another booking",
                result.unavailableSeats());

        broadcaster.broadcastSeatUpdate(showtimeId, toStrings(seatIds), "HELD", result.expiresAt());
        return new HoldOutcome.Held(result.expiresAt(), seats, showtime.getAvailableSeats() - seatIds.size());
    }

    /**
     * Books the seats for the booking. Idempotent: a repeated call for an already-confirmed booking
     * succeeds without booking or counting the seats again.
     *
     * @throws BusinessException if another booking holds or owns any of the seats
     */
    public Instant confirm(UUID showtimeId, List<UUID> seatIds, UUID bookingId) {
        List<UUID> heldByOthers = seatHolds.seatsHeldByOthers(showtimeId, seatIds, bookingId);
        if (!heldByOthers.isEmpty())
            throw new BusinessException("SEATS_HELD_BY_ANOTHER", "Seats held by another booking: " + heldByOthers);

        Instant confirmedAt = Instant.now();
        boolean newlyBooked = bookWithRetry(showtimeId, seatIds, bookingId, confirmedAt);

        releaseHoldsAfterCommit(showtimeId, seatIds, bookingId);
        if (newlyBooked) broadcaster.broadcastSeatUpdate(showtimeId, toStrings(seatIds), "BOOKED");
        log.info("Seats confirmed: showtimeId={} bookingId={} count={} newlyBooked={}",
            showtimeId, bookingId, seatIds.size(), newlyBooked);
        return confirmedAt;
    }

    public List<UUID> release(UUID showtimeId, List<UUID> seatIds, UUID bookingId) {
        List<UUID> released = seatHolds.releaseSeats(showtimeId, seatIds, bookingId);
        broadcastAvailable(showtimeId, released);
        return released;
    }

    public List<UUID> forceRelease(UUID bookingId, UUID showtimeId) {
        List<UUID> released = seatHolds.forceReleaseByBooking(bookingId, showtimeId);
        broadcastAvailable(showtimeId, released);
        return released;
    }

    /**
     * A hold expired in Redis. Expiry events can arrive late and a seat may have been re-held or sold
     * meanwhile, so only broadcast AVAILABLE if it is free in both Redis and the database.
     */
    public void onHoldExpired(UUID showtimeId, UUID seatId) {
        if (seatHolds.getHolder(showtimeId, seatId) != null) return;
        boolean available = seatStatusRepo.findByShowtimeIdAndSeatId(showtimeId, seatId)
            .map(SeatStatusEntry::isAvailableInDb)
            .orElse(false);
        if (!available) return;
        broadcaster.broadcastSeatUpdate(showtimeId, List.of(seatId.toString()), "AVAILABLE");
        log.debug("Hold expired, seat available again: showtimeId={} seatId={}", showtimeId, seatId);
    }

    // The showtime's available-seat counter is a hot row under @Version: concurrent confirms for the
    // same showtime collide on it, so retry the whole transaction instead of failing a paid booking.
    private boolean bookWithRetry(UUID showtimeId, List<UUID> seatIds, UUID bookingId, Instant at) {
        for (int attempt = 1; ; attempt++) {
            try {
                return Boolean.TRUE.equals(tx.execute(status -> book(showtimeId, seatIds, bookingId, at)));
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_CONFIRM_ATTEMPTS) throw e;
                log.warn("Optimistic lock confirming bookingId={} (attempt {}), retrying", bookingId, attempt);
            }
        }
    }

    /** Runs inside the transaction; throwing rolls back any rows already marked BOOKED. */
    private boolean book(UUID showtimeId, List<UUID> seatIds, UUID bookingId, Instant at) {
        int updated = seatStatusRepo.markBooked(showtimeId, seatIds, bookingId, at);
        if (updated == seatIds.size()) {
            Showtime showtime = showtimeRepo.findById(ShowtimeId.of(showtimeId))
                .orElseThrow(() -> new BusinessException("SHOWTIME_NOT_FOUND", "Showtime not found: " + showtimeId));
            showtime.decrementAvailableSeats(seatIds.size());
            showtimeRepo.save(showtime);
            return true;
        }
        if (updated == 0 && seatStatusRepo.countBookedBy(showtimeId, seatIds, bookingId) == seatIds.size())
            return false;
        throw new BusinessException("SEATS_NOT_AVAILABLE",
            "Only " + updated + " of " + seatIds.size() + " seats could be booked for booking " + bookingId);
    }

    private void releaseHoldsAfterCommit(UUID showtimeId, List<UUID> seatIds, UUID bookingId) {
        try {
            seatHolds.releaseSeats(showtimeId, seatIds, bookingId);
        } catch (Exception e) {
            // Seats are already BOOKED in the database (the source of truth); stale holds expire by TTL.
            log.warn("Could not release holds after confirming bookingId={}: {}", bookingId, e.getMessage());
        }
    }

    private void broadcastAvailable(UUID showtimeId, List<UUID> released) {
        if (!released.isEmpty()) broadcaster.broadcastSeatUpdate(showtimeId, toStrings(released), "AVAILABLE");
    }

    private static List<String> toStrings(List<UUID> ids) {
        return ids.stream().map(UUID::toString).toList();
    }
}
