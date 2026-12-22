package com.cinetix.showtime.infrastructure.persistence;

import com.cinetix.showtime.domain.model.SeatStatusEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SeatStatusJpaRepository extends JpaRepository<SeatStatusEntry, UUID> {

    List<SeatStatusEntry> findByShowtimeId(UUID showtimeId);

    @Query("SELECT s FROM SeatStatusEntry s WHERE s.showtimeId = :sid AND s.seatId IN :seatIds")
    List<SeatStatusEntry> findByShowtimeIdAndSeatIdIn(@Param("sid") UUID showtimeId,
                                                        @Param("seatIds") List<UUID> seatIds);

    Optional<SeatStatusEntry> findByShowtimeIdAndSeatId(UUID showtimeId, UUID seatId);

    /** Books only seats that are still AVAILABLE; the caller compares the row count with the request. */
    @Modifying(clearAutomatically = true)
    @Query("""
        UPDATE SeatStatusEntry s
        SET s.status = com.cinetix.showtime.domain.model.SeatOccupancyStatus.BOOKED,
            s.bookingId = :bookingId, s.confirmedAt = :at
        WHERE s.showtimeId = :sid AND s.seatId IN :seatIds
          AND s.status = com.cinetix.showtime.domain.model.SeatOccupancyStatus.AVAILABLE
        """)
    int markBooked(@Param("sid") UUID showtimeId, @Param("seatIds") List<UUID> seatIds,
                   @Param("bookingId") UUID bookingId, @Param("at") Instant at);

    @Query("""
        SELECT COUNT(s) FROM SeatStatusEntry s
        WHERE s.showtimeId = :sid AND s.seatId IN :seatIds AND s.bookingId = :bookingId
          AND s.status = com.cinetix.showtime.domain.model.SeatOccupancyStatus.BOOKED
        """)
    long countBookedBy(@Param("sid") UUID showtimeId, @Param("seatIds") List<UUID> seatIds,
                      @Param("bookingId") UUID bookingId);

    @Query("SELECT COUNT(s) FROM SeatStatusEntry s WHERE s.showtimeId = :sid AND s.status = 'AVAILABLE'")
    int countAvailableSeats(@Param("sid") UUID showtimeId);
}
