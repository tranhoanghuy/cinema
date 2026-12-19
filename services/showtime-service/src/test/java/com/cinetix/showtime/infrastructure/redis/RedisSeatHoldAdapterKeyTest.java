package com.cinetix.showtime.infrastructure.redis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RedisSeatHoldAdapterKeyTest {

    @Test
    void parsesSeatKey() {
        UUID showtime = UUID.randomUUID(), seat = UUID.randomUUID();

        assertThat(RedisSeatHoldAdapter.parseSeatKey("cinetix:seat:{" + showtime + "}:" + seat))
            .contains(new RedisSeatHoldAdapter.SeatKey(showtime, seat));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "cinetix:booking:6f1c2a52-8e2b-4c1e-9d0a-0c6a6f0b2f11:seats:{6f1c2a52-8e2b-4c1e-9d0a-0c6a6f0b2f11}",
        "cinetix:seat:{not-a-uuid}:6f1c2a52-8e2b-4c1e-9d0a-0c6a6f0b2f11",
        "cinetix:seat:6f1c2a52-8e2b-4c1e-9d0a-0c6a6f0b2f11:6f1c2a52-8e2b-4c1e-9d0a-0c6a6f0b2f11",
        "session:abc",
        ""
    })
    void ignoresOtherKeys(String key) {
        assertThat(RedisSeatHoldAdapter.parseSeatKey(key)).isEmpty();
    }
}
