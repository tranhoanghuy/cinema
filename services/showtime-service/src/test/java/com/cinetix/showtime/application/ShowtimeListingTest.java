package com.cinetix.showtime.application;

import com.cinetix.showtime.infrastructure.persistence.SeatStatusJpaRepository;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.infrastructure.redis.RedisSeatHoldAdapter;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.*;

/** F-18: the list honours movieId and cinemaId instead of returning every cinema's showtimes. */
class ShowtimeListingTest {

    private final ShowtimeJpaRepository repo = mock(ShowtimeJpaRepository.class);
    private final ShowtimeApplicationService service = new ShowtimeApplicationService(
        repo, mock(SeatStatusJpaRepository.class), mock(RedisSeatHoldAdapter.class));
    private final Instant now = Instant.parse("2026-12-24T10:00:00Z");
    private final UUID movie = UUID.randomUUID();
    private final UUID cinema = UUID.randomUUID();

    @Test
    void noFilter_listsAllOnSale() {
        service.listOnSale(null, null, now);
        verify(repo).findOnSaleFrom(now);
        verifyNoMoreInteractions(repo);
    }

    @Test
    void cinemaFilter_listsOnlyThatCinema() {
        service.listOnSale(null, cinema, now);
        verify(repo).findOnSaleAtCinemaFrom(cinema, now);
        verifyNoMoreInteractions(repo);
    }

    @Test
    void movieFilter_listsOnlyThatMovie() {
        service.listOnSale(movie, null, now);
        verify(repo).findOnSaleForMovieFrom(movie, now);
        verifyNoMoreInteractions(repo);
    }

    @Test
    void bothFilters_combine() {
        service.listOnSale(movie, cinema, now);
        verify(repo).findOnSaleForMovieAtCinemaFrom(movie, cinema, now);
        verifyNoMoreInteractions(repo);
    }
}
