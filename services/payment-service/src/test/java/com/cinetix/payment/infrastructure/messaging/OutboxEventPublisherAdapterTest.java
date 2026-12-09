package com.cinetix.payment.infrastructure.messaging;

import com.cinetix.outbox.OutboxEvent;
import com.cinetix.outbox.OutboxJpaRepository;
import com.cinetix.payment.domain.event.PaymentCompletedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression test for B-01. Also pins the contract consumed by booking-service's
 * PaymentEventConsumer, which reads {@code eventType} and {@code bookingId} from the body.
 */
class OutboxEventPublisherAdapterTest {

    static class CapturingRabbitTemplate extends RabbitTemplate {
        String exchange;
        String routingKey;
        Message message;

        @Override
        public void send(String exchange, String routingKey, Message message, CorrelationData correlationData) {
            this.exchange = exchange;
            this.routingKey = routingKey;
            this.message = message;
        }
    }

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private OutboxJpaRepository outboxRepo;
    private CapturingRabbitTemplate rabbitTemplate;
    private OutboxEventPublisherAdapter adapter;

    @BeforeEach
    void setUp() {
        outboxRepo = mock(OutboxJpaRepository.class);
        rabbitTemplate = new CapturingRabbitTemplate();
        rabbitTemplate.setMessageConverter(new Jackson2JsonMessageConverter()); // as in RabbitMQConfig
        adapter = new OutboxEventPublisherAdapter(outboxRepo, rabbitTemplate, objectMapper);
    }

    @Test
    void relay_publishesPaymentCompletedAsJsonObject_readableByBookingConsumer() throws Exception {
        UUID outboxId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        var event = new PaymentCompletedEvent(UUID.randomUUID(), paymentId, bookingId,
            UUID.randomUUID(), 150_000L, "VND", "VNPAY", Instant.now());

        OutboxEvent pending = OutboxEvent.builder()
            .id(outboxId)
            .aggregateType(event.getAggregateType())
            .aggregateId(paymentId.toString())
            .eventType(event.getEventType())
            .payload(objectMapper.valueToTree(event)) // same as publishAll()
            .build();
        when(outboxRepo.findPendingBatch(anyInt())).thenReturn(List.of(pending));

        adapter.relay();

        assertThat(rabbitTemplate.message).as("message sent to broker").isNotNull();
        JsonNode body = objectMapper.readTree(rabbitTemplate.message.getBody());
        assertThat(body.isObject())
            .as("body must be a JSON object, was: %s", new String(rabbitTemplate.message.getBody()))
            .isTrue();
        // Fields read by booking-service PaymentEventConsumer
        assertThat(body.path("eventType").asText()).isEqualTo("payment.events.completed.v1");
        assertThat(body.path("bookingId").asText()).isEqualTo(bookingId.toString());

        assertThat(rabbitTemplate.exchange).isEqualTo("cinetix.events");
        assertThat(rabbitTemplate.routingKey).isEqualTo("payment.events.completed.v1");
        var props = rabbitTemplate.message.getMessageProperties();
        assertThat(props.getMessageId()).isEqualTo(outboxId.toString());
        assertThat(props.getContentType()).isEqualTo("application/json");

        verify(outboxRepo).markProcessed(eq(outboxId), any());
    }
}
