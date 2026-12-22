package com.cinetix.showtime.infrastructure.redis;

import com.cinetix.showtime.application.SeatReservationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class SeatHoldExpiryListenerTest {

    private SeatReservationService reservations;
    private SeatHoldExpiryListener listener;

    @BeforeEach
    void setUp() {
        reservations = mock(SeatReservationService.class);
        listener = new SeatHoldExpiryListener(reservations);
    }

    @Test
    void expiredSeatHold_isHandedToTheReservationService() {
        UUID showtime = UUID.randomUUID(), seat = UUID.randomUUID();

        listener.onMessage(expired("cinetix:seat:{" + showtime + "}:" + seat), null);

        verify(reservations).onHoldExpired(showtime, seat);
    }

    @Test
    void otherExpiredKeys_areIgnored() {
        listener.onMessage(expired("cinetix:booking:x:seats:{y}"), null);

        verifyNoInteractions(reservations);
    }

    @Test
    void handlerFailure_doesNotEscapeTheListener() {
        doThrow(new IllegalStateException("db down")).when(reservations).onHoldExpired(any(), any());

        assertThatCode(() -> listener.onMessage(
            expired("cinetix:seat:{" + UUID.randomUUID() + "}:" + UUID.randomUUID()), null))
            .doesNotThrowAnyException();
    }

    private static DefaultMessage expired(String key) {
        return new DefaultMessage("__keyevent@0__:expired".getBytes(StandardCharsets.UTF_8),
            key.getBytes(StandardCharsets.UTF_8));
    }
}
