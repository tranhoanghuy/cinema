package com.cinetix.showtime.application;

import com.cinetix.showtime.application.ShowtimeApplicationService.SeatView;
import com.cinetix.showtime.domain.model.SeatCategory;
import com.cinetix.showtime.domain.model.SeatOccupancyStatus;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.infrastructure.persistence.SeatStatusJpaRepository;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.infrastructure.redis.RedisSeatHoldAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShowtimeApplicationServiceTest {

    private final UUID showtimeId = UUID.randomUUID();
    private final UUID free = UUID.randomUUID();
    private final UUID held = UUID.randomUUID();
    private final UUID booked = UUID.randomUUID();

    private SeatStatusJpaRepository seatRepo;
    private RedisSeatHoldAdapter seatHolds;
    private ShowtimeApplicationService service;

    @BeforeEach
    void setUp() {
        seatRepo = mock(SeatStatusJpaRepository.class);
        seatHolds = mock(RedisSeatHoldAdapter.class);
        service = new ShowtimeApplicationService(mock(ShowtimeJpaRepository.class), seatRepo, seatHolds);
        when(seatRepo.findByShowtimeId(showtimeId)).thenReturn(List.of(
            seat(free, "A1", SeatOccupancyStatus.AVAILABLE),
            seat(held, "A2", SeatOccupancyStatus.AVAILABLE),
            seat(booked, "A3", SeatOccupancyStatus.BOOKED)));
    }

    @Test
    void seatHeldInRedis_isReportedAsHeld() {
        when(seatHolds.heldSeats(eq(showtimeId), any())).thenReturn(Set.of(held));

        Map<UUID, String> status = statusById(service.getSeatStatus(showtimeId));

        assertThat(status).containsEntry(free, "AVAILABLE").containsEntry(held, "HELD").containsEntry(booked, "BOOKED");
    }

    @Test
    void bookedSeat_staysBooked_evenWithAStaleHoldKey() {
        when(seatHolds.heldSeats(eq(showtimeId), any())).thenReturn(Set.of(booked));

        assertThat(statusById(service.getSeatStatus(showtimeId))).containsEntry(booked, "BOOKED");
    }

    @Test
    void onlyAvailableSeatsAreLookedUpInRedis() {
        when(seatHolds.heldSeats(showtimeId, List.of(free, held))).thenReturn(Set.of(held));

        assertThat(statusById(service.getSeatStatus(showtimeId))).containsEntry(held, "HELD");
    }

    @Test
    void redisDown_fallsBackToDatabaseStatus() {
        when(seatHolds.heldSeats(eq(showtimeId), any()))
            .thenThrow(new RedisConnectionFailureException("redis down"));

        Map<UUID, String> status = statusById(service.getSeatStatus(showtimeId));

        assertThat(status).containsEntry(held, "AVAILABLE").containsEntry(booked, "BOOKED");
    }

    @Test
    void viewCarriesSeatDetails() {
        when(seatHolds.heldSeats(eq(showtimeId), any())).thenReturn(Set.of());

        SeatView view = service.getSeatStatus(showtimeId).get(0);

        assertThat(view.seatId()).isEqualTo(free);
        assertThat(view.seatCode()).isEqualTo("A1");
        assertThat(view.category()).isEqualTo(SeatCategory.STANDARD);
        assertThat(view.unitPrice()).isEqualTo(100_000);
    }

    private static Map<UUID, String> statusById(List<SeatView> views) {
        return views.stream().collect(Collectors.toMap(SeatView::seatId, SeatView::status));
    }

    private SeatStatusEntry seat(UUID seatId, String code, SeatOccupancyStatus status) {
        return SeatStatusEntry.builder().showtimeId(showtimeId).seatId(seatId).seatCode(code)
            .category(SeatCategory.STANDARD).status(status).unitPrice(100_000).build();
    }
}
