package com.cinetix.booking.domain.event;

import com.cinetix.booking.domain.model.valueobject.*;
import com.cinetix.common.domain.valueobject.Money;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract with ticket-service's BookingEventConsumer: the JSON paths it reads must exist.
 * Configured like Spring Boot's auto-configured ObjectMapper (ISO dates), which the outbox serializes with.
 */
class BookingConfirmedEventJsonTest {

    @Test
    void serializesTheFieldsTicketServiceReads() {
        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
        UUID seat = UUID.randomUUID();
        var event = new BookingConfirmedEvent(UUID.randomUUID(), BookingId.generate(),
            CustomerId.of(UUID.randomUUID()), ShowtimeId.of(UUID.randomUUID()),
            List.of(SeatId.of(seat)), Money.ofVnd(150_000), null, "VNPAY", Instant.parse("2026-12-24T10:00:00Z"),
            "Dune", "CGV Vincom", "Screen 3", Instant.parse("2026-12-24T12:30:00Z"),
            List.of(new BookingConfirmedEvent.ConfirmedSeat(SeatId.of(seat), "C4", "VIP", Money.ofVnd(150_000))));

        JsonNode json = mapper.valueToTree(event);

        assertThat(json.path("movieTitle").asText()).isEqualTo("Dune");
        assertThat(json.path("cinemaName").asText()).isEqualTo("CGV Vincom");
        assertThat(json.path("screenName").asText()).isEqualTo("Screen 3");
        assertThat(Instant.parse(json.path("showtimeStart").asText())).isEqualTo(Instant.parse("2026-12-24T12:30:00Z"));
        JsonNode s = json.path("seats").get(0);
        assertThat(s.path("seatId").path("value").asText()).isEqualTo(seat.toString());
        assertThat(s.path("seatCode").asText()).isEqualTo("C4");
        assertThat(s.path("price").path("amount").asLong()).isEqualTo(150_000);
    }
}
