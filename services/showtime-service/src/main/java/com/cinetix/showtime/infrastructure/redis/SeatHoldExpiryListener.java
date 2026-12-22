package com.cinetix.showtime.infrastructure.redis;

import com.cinetix.showtime.application.SeatReservationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Receives Redis "expired" keyspace events (requires {@code notify-keyspace-events Ex}).
 * Every replica receives each event and broadcasts to its own STOMP clients.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SeatHoldExpiryListener implements MessageListener {

    private final SeatReservationService reservations;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String key = new String(message.getBody(), StandardCharsets.UTF_8);
        RedisSeatHoldAdapter.parseSeatKey(key).ifPresent(seat -> {
            try {
                reservations.onHoldExpired(seat.showtimeId(), seat.seatId());
            } catch (Exception e) {
                log.warn("Could not handle expired hold {}: {}", key, e.getMessage());
            }
        });
    }
}
