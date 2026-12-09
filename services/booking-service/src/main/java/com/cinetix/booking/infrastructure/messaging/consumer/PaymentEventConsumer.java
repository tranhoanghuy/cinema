package com.cinetix.booking.infrastructure.messaging.consumer;

import com.cinetix.booking.application.saga.BookingSagaOrchestrator;
import com.cinetix.booking.config.RabbitMQConfig;
import com.cinetix.booking.infrastructure.messaging.ProcessedEventStore;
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
@Slf4j
@RequiredArgsConstructor
public class PaymentEventConsumer {

    static final String CONSUMER_GROUP = "booking-service";

    private final BookingSagaOrchestrator saga;
    private final ObjectMapper objectMapper;
    private final ProcessedEventStore processedEvents;
    private final TransactionTemplate tx;

    @RabbitListener(queues = RabbitMQConfig.PAYMENT_QUEUE)
    public void consume(Message message, Channel channel) throws Exception {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String messageId = message.getMessageProperties().getMessageId();
        if (messageId == null) {
            // Our outbox relay always sets messageId; without it we cannot de-duplicate.
            log.error("Payment event without messageId, dead-lettering");
            channel.basicNack(deliveryTag, false, false);
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            UUID eventId = UUID.fromString(messageId);

            // Dedupe mark + saga step commit or roll back together; ack only after commit.
            boolean handled = Boolean.TRUE.equals(tx.execute(status -> {
                if (!processedEvents.markIfFirst(eventId, CONSUMER_GROUP)) return false;
                dispatch(node);
                return true;
            }));
            if (!handled) log.info("Duplicate payment event {} skipped", messageId);

            channel.basicAck(deliveryTag, false);

        } catch (Exception e) {
            log.error("Failed to process payment event {}: {}", messageId, e.getMessage(), e);
            channel.basicNack(deliveryTag, false, false); // dead-letter
        }
    }

    private void dispatch(JsonNode node) {
        String eventType = node.path("eventType").asText();
        UUID bookingId = UUID.fromString(node.path("bookingId").asText());

        log.info("Received payment event: type={} bookingId={}", eventType, bookingId);

        switch (eventType) {
            case "payment.events.completed.v1" -> saga.onPaymentConfirmed(bookingId);
            case "payment.events.failed.v1", "payment.events.cancelled.v1" -> {
                String reason = node.path("reason").asText("Payment failed");
                saga.onPaymentFailed(bookingId, reason);
            }
            default -> log.warn("Unknown payment event type: {}", eventType);
        }
    }
}
