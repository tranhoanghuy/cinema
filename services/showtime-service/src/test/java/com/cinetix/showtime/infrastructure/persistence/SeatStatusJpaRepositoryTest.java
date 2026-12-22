package com.cinetix.showtime.infrastructure.persistence;

import com.cinetix.showtime.domain.model.SeatCategory;
import com.cinetix.showtime.domain.model.SeatOccupancyStatus;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.domain.model.Showtime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real PostgreSQL + the service's Flyway migrations. Skipped without Docker. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class SeatStatusJpaRepositoryTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired ShowtimeJpaRepository showtimeRepo;
    @Autowired SeatStatusJpaRepository seatRepo;

    UUID showtimeId;
    UUID free;
    UUID takenByOther;
    UUID otherBooking = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        Instant start = Instant.now().plus(1, ChronoUnit.DAYS);
        Showtime showtime = Showtime.create(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "Movie", "Cinema", "Screen 1", "2D", "SUB", start, start.plus(2, ChronoUnit.HOURS),
            100_000, 150_000, 250_000, 2);
        showtimeRepo.saveAndFlush(showtime);
        showtimeId = showtime.getId().value();

        free = UUID.randomUUID();
        takenByOther = UUID.randomUUID();
        seatRepo.saveAll(List.of(seat(free, "A1", SeatOccupancyStatus.AVAILABLE, null),
            seat(takenByOther, "A2", SeatOccupancyStatus.BOOKED, otherBooking)));
        seatRepo.flush();
    }

    @Test
    void markBooked_onlyBooksSeatsThatAreStillAvailable() {
        UUID booking = UUID.randomUUID();

        int updated = seatRepo.markBooked(showtimeId, List.of(free, takenByOther), booking, Instant.now());

        assertThat(updated).isEqualTo(1);
        seatRepo.flush();
        assertThat(seatRepo.findByShowtimeIdAndSeatId(showtimeId, takenByOther).orElseThrow().getBookingId())
            .as("seat sold to another booking must not be overwritten").isEqualTo(otherBooking);
    }

    @Test
    void countBookedBy_countsOnlySeatsBookedByThatBooking() {
        UUID booking = UUID.randomUUID();
        seatRepo.markBooked(showtimeId, List.of(free), booking, Instant.now());

        assertThat(seatRepo.countBookedBy(showtimeId, List.of(free, takenByOther), booking)).isEqualTo(1);
        assertThat(seatRepo.countBookedBy(showtimeId, List.of(free, takenByOther), otherBooking)).isEqualTo(1);
    }

    private SeatStatusEntry seat(UUID seatId, String code, SeatOccupancyStatus status, UUID bookingId) {
        return SeatStatusEntry.builder()
            .showtimeId(showtimeId).seatId(seatId).seatCode(code)
            .category(SeatCategory.STANDARD).status(status).bookingId(bookingId).unitPrice(100_000)
            .build();
    }
}
