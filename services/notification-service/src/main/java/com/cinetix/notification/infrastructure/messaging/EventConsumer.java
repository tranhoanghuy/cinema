package com.cinetix.notification.infrastructure.messaging;

import com.cinetix.notification.application.NotificationService;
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
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class EventConsumer {

    static final String CONSUMER_GROUP = "notification-service";

    private final NotificationService appService;
    private final ObjectMapper objectMapper;
    private final ProcessedEventStore processedEvents;
    private final TransactionTemplate tx;

    @RabbitListener(queues = "notification-svc.events")
    public void consume(Message message, Channel channel) throws Exception {
        long tag = message.getMessageProperties().getDeliveryTag();
        String messageId = message.getMessageProperties().getMessageId();
        if (messageId == null) {
            // Our outbox relay always sets messageId; without it we cannot de-duplicate.
            log.error("Event without messageId, dead-lettering");
            channel.basicNack(tag, false, false);
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            UUID eventId = UUID.fromString(messageId);

            // Dedupe mark + notification log commit or roll back together; ack only after commit.
            // Note: email is an external side effect, so a crash after sending but before commit
            // can still resend it (at-least-once). The inbox removes duplicates from redelivery.
            boolean handled = Boolean.TRUE.equals(tx.execute(status -> {
                if (!processedEvents.markIfFirst(eventId, CONSUMER_GROUP)) return false;
                dispatch(node);
                return true;
            }));
            if (!handled) log.info("Duplicate event {} skipped", messageId);

            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("Event processing failed {}: {}", messageId, e.getMessage(), e);
            channel.basicNack(tag, false, false);
        }
    }

    private void dispatch(JsonNode node) {
        String eventType = node.path("eventType").asText();

        // In a real scenario, customer email would be fetched from identity-service
        // For simplicity, we use placeholder email from the event if present
        String email = node.path("customerEmail").asText("user@example.com");
        UUID customerId = parseUUID(node, "customerId");

        switch (eventType) {
            case "booking.events.confirmed.v1" -> {
                String bookingId = node.path("aggregateId").path("value").asText();
                // Showtime details ride on the event since B-17; older events fall back to placeholders.
                appService.sendBookingConfirmation(customerId, email, bookingId,
                    textOr(node, "movieTitle", "Movie"), textOr(node, "cinemaName", "Cinema"), showtimeText(node));
            }
            case "booking.events.cancelled.v1" -> {
                String bookingId = node.path("aggregateId").path("value").asText();
                String reason = node.path("reason").asText("No reason provided");
                appService.sendBookingCancellation(customerId, email, bookingId, reason);
            }
            case "payment.events.failed.v1" -> {
                String bookingId = node.path("bookingId").asText();
                String reason = node.path("reason").asText("Payment failed");
                appService.sendPaymentFailed(customerId, email, bookingId, reason);
            }
            default -> log.debug("Ignoring event type: {}", eventType);
        }
    }

    private static final java.time.format.DateTimeFormatter SHOWTIME_FORMAT =
        java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));

    /** "19:30 24/12/2026 · Screen 3" in Vietnam time; "Showtime" when the event predates the snapshot. */
    private static String showtimeText(JsonNode node) {
        String start = node.path("showtimeStart").asText("");
        if (start.isBlank()) return "Showtime";
        String when = SHOWTIME_FORMAT.format(java.time.Instant.parse(start));
        String screen = node.path("screenName").asText("");
        return screen.isBlank() ? when : when + " · " + screen;
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        String v = node.path(field).asText("");
        return v.isBlank() ? fallback : v;
    }

    private UUID parseUUID(JsonNode node, String field) {
        try {
            String val = node.path(field).path("value").asText();
            if (val.isEmpty()) val = node.path(field).asText();
            return UUID.fromString(val);
        } catch (Exception e) {
            return UUID.randomUUID();
        }
    }
}
