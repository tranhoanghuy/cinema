package com.cinetix.showtime.application;

import com.cinetix.showtime.domain.model.*;
import com.cinetix.showtime.domain.model.valueobject.ShowtimeId;
import com.cinetix.showtime.infrastructure.persistence.SeatStatusJpaRepository;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.infrastructure.redis.RedisSeatHoldAdapter;
import com.cinetix.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class ShowtimeApplicationService {

    private static final String HELD = "HELD";

    private final ShowtimeJpaRepository   showtimeRepo;
    private final SeatStatusJpaRepository seatStatusRepo;
    private final RedisSeatHoldAdapter    seatHolds;

    public Showtime createShowtime(UUID movieId, UUID cinemaId, UUID screenId,
                                    String movieTitle, String cinemaName, String screenName,
                                    String format, String audioType,
                                    Instant startTime, Instant endTime,
                                    long basePrice, long vipPrice, long couplePrice,
                                    List<SeatDefinition> seats) {
        Showtime showtime = Showtime.create(movieId, cinemaId, screenId, movieTitle, cinemaName,
            screenName, format, audioType, startTime, endTime,
            basePrice, vipPrice, couplePrice, seats.size());
        showtimeRepo.save(showtime);

        List<SeatStatusEntry> entries = new ArrayList<>();
        for (SeatDefinition seat : seats) {
            long price = showtime.priceForCategory(seat.category());
            entries.add(SeatStatusEntry.builder()
                .showtimeId(showtime.getId().value())
                .seatId(seat.seatId())
                .seatCode(seat.seatCode())
                .category(seat.category())
                .status(SeatOccupancyStatus.AVAILABLE)
                .unitPrice(price)
                .build());
        }
        seatStatusRepo.saveAll(entries);
        return showtime;
    }

    public void openForSale(UUID showtimeId) {
        Showtime s = showtimeRepo.findById(ShowtimeId.of(showtimeId))
            .orElseThrow(() -> new ResourceNotFoundException("Showtime not found: " + showtimeId));
        s.openForSale();
        showtimeRepo.save(s);
    }

    /**
     * Upcoming on-sale showtimes, optionally narrowed to one movie and/or one cinema (F-18).
     * Separate queries rather than "(:p IS NULL OR ...)" so Postgres never sees an untyped null parameter.
     */
    @Transactional(readOnly = true)
    public List<Showtime> listOnSale(UUID movieId, UUID cinemaId, Instant from) {
        if (movieId != null && cinemaId != null) return showtimeRepo.findOnSaleForMovieAtCinemaFrom(movieId, cinemaId, from);
        if (movieId != null) return showtimeRepo.findOnSaleForMovieFrom(movieId, from);
        if (cinemaId != null) return showtimeRepo.findOnSaleAtCinemaFrom(cinemaId, from);
        return showtimeRepo.findOnSaleFrom(from);
    }

    @Transactional(readOnly = true)
    public Showtime getById(UUID showtimeId) {
        return showtimeRepo.findById(ShowtimeId.of(showtimeId))
            .orElseThrow(() -> new ResourceNotFoundException("Showtime not found: " + showtimeId));
    }

    /** DB status overlaid with live Redis holds: an AVAILABLE seat with a hold is reported as HELD. */
    @Transactional(readOnly = true)
    public List<SeatView> getSeatStatus(UUID showtimeId) {
        List<SeatStatusEntry> seats = seatStatusRepo.findByShowtimeId(showtimeId);
        Set<UUID> held = liveHolds(showtimeId, seats);
        return seats.stream().map(s -> new SeatView(s.getSeatId(), s.getSeatCode(), s.getCategory(),
            s.isAvailableInDb() && held.contains(s.getSeatId()) ? HELD : s.getStatus().name(),
            s.getUnitPrice())).toList();
    }

    private Set<UUID> liveHolds(UUID showtimeId, List<SeatStatusEntry> seats) {
        List<UUID> available = seats.stream().filter(SeatStatusEntry::isAvailableInDb)
            .map(SeatStatusEntry::getSeatId).toList();
        try {
            return seatHolds.heldSeats(showtimeId, available);
        } catch (DataAccessException e) {
            // The seat map stays usable without Redis; holds are still enforced when booking.
            log.warn("Could not read seat holds for showtime {}, serving DB status only: {}", showtimeId, e.getMessage());
            return Set.of();
        }
    }

    public record SeatDefinition(UUID seatId, String seatCode, SeatCategory category) {}

    public record SeatView(UUID seatId, String seatCode, SeatCategory category, String status, long unitPrice) {}
}
