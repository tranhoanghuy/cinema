package com.cinetix.ticket.infrastructure.messaging;

import com.cinetix.ticket.application.TicketApplicationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class BookingEventConsumer {

    static final String CONSUMER_GROUP = "ticket-service";

    private final TicketApplicationService appService;
    private final ObjectMapper objectMapper;
    private final ProcessedEventStore processedEvents;
    private final TransactionTemplate tx;

    @RabbitListener(queues = "ticket-svc.booking.events")
    public void consume(Message message, Channel channel) throws Exception {
        long tag = message.getMessageProperties().getDeliveryTag();
        String messageId = message.getMessageProperties().getMessageId();
        if (messageId == null) {
            // Our outbox relay always sets messageId; without it we cannot de-duplicate.
            log.error("Booking event without messageId, dead-lettering");
            channel.basicNack(tag, false, false);
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            UUID eventId = UUID.fromString(messageId);

            // Dedupe mark + ticket changes commit or roll back together; ack only after commit.
            boolean handled = Boolean.TRUE.equals(tx.execute(status -> {
                if (!processedEvents.markIfFirst(eventId, CONSUMER_GROUP)) return false;
                dispatch(node);
                return true;
            }));
            if (!handled) log.info("Duplicate booking event {} skipped", messageId);

            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("Failed to process booking event {}: {}", messageId, e.getMessage(), e);
            channel.basicNack(tag, false, false);
        }
    }

    private void dispatch(JsonNode node) {
        String eventType = node.path("eventType").asText();
        if ("booking.events.confirmed.v1".equals(eventType)) {
            handleBookingConfirmed(node);
        } else if ("booking.events.cancelled.v1".equals(eventType)) {
            UUID bookingId = UUID.fromString(node.path("aggregateId").path("value").asText());
            appService.cancelTicketsByBooking(bookingId);
        }
    }

    /**
     * Issues one ticket per seat from the event's own data (event-carried state, B-17). Events published
     * before booking carried the showtime snapshot fall back to the old placeholders.
     */
    private void handleBookingConfirmed(JsonNode node) {
        UUID bookingId  = UUID.fromString(node.path("aggregateId").path("value").asText());
        UUID customerId = UUID.fromString(node.path("customerId").path("value").asText());
        UUID showtimeId = UUID.fromString(node.path("showtimeId").path("value").asText());
        String movie    = textOr(node, "movieTitle", "Movie");
        String cinema   = textOr(node, "cinemaName", "Cinema");
        String screen   = textOr(node, "screenName", "Screen");
        Instant start   = instantOr(node.path("showtimeStart"), Instant.now());

        List<TicketApplicationService.TicketIssueCommand> commands = new ArrayList<>();
        JsonNode seats = node.path("seats");
        if (seats.isArray() && !seats.isEmpty()) {
            seats.forEach(seat -> commands.add(new TicketApplicationService.TicketIssueCommand(
                bookingId, customerId, UUID.fromString(seat.path("seatId").path("value").asText()),
                textOr(seat, "seatCode", "N/A"), showtimeId, movie, cinema, screen, start,
                seat.path("price").path("amount").asLong(0))));
        } else {
            JsonNode seatIds = node.path("seatIds");
            long amount = node.path("finalAmount").path("amount").asLong(0);
            seatIds.forEach(seatNode -> commands.add(new TicketApplicationService.TicketIssueCommand(
                bookingId, customerId, UUID.fromString(seatNode.path("value").asText()), "N/A",
                showtimeId, movie, cinema, screen, start, amount / Math.max(1, seatIds.size()))));
        }

        if (!commands.isEmpty()) appService.issueTickets(commands);
    }

    /** ISO-8601 text (Spring Boot's default) or epoch seconds (Jackson's default when timestamps are on). */
    private static Instant instantOr(JsonNode v, Instant fallback) {
        if (v.isNumber()) {
            java.math.BigDecimal secs = v.decimalValue();
            return Instant.ofEpochSecond(secs.longValue(), secs.remainder(java.math.BigDecimal.ONE).movePointRight(9).longValue());
        }
        return v.isTextual() && !v.asText().isBlank() ? Instant.parse(v.asText()) : fallback;
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        String v = node.path(field).asText(null);
        return v == null || v.isBlank() ? fallback : v;
    }
}
