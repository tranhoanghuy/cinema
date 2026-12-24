package com.cinetix.showtime.infrastructure.persistence;

import com.cinetix.showtime.domain.model.Showtime;
import com.cinetix.showtime.domain.model.valueobject.ShowtimeId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ShowtimeJpaRepository extends JpaRepository<Showtime, ShowtimeId> {

    @Query("SELECT s FROM Showtime s WHERE s.status = 'ON_SALE' AND s.startTime >= :from ORDER BY s.startTime ASC")
    List<Showtime> findOnSaleFrom(@Param("from") Instant from);

    @Query("SELECT s FROM Showtime s WHERE s.status = 'ON_SALE' AND s.startTime >= :from AND s.movieId = :movieId ORDER BY s.startTime ASC")
    List<Showtime> findOnSaleForMovieFrom(@Param("movieId") UUID movieId, @Param("from") Instant from);

    @Query("SELECT s FROM Showtime s WHERE s.status = 'ON_SALE' AND s.startTime >= :from AND s.cinemaId = :cinemaId ORDER BY s.startTime ASC")
    List<Showtime> findOnSaleAtCinemaFrom(@Param("cinemaId") UUID cinemaId, @Param("from") Instant from);

    @Query("SELECT s FROM Showtime s WHERE s.status = 'ON_SALE' AND s.startTime >= :from AND s.movieId = :movieId AND s.cinemaId = :cinemaId ORDER BY s.startTime ASC")
    List<Showtime> findOnSaleForMovieAtCinemaFrom(@Param("movieId") UUID movieId, @Param("cinemaId") UUID cinemaId,
                                                   @Param("from") Instant from);
}
