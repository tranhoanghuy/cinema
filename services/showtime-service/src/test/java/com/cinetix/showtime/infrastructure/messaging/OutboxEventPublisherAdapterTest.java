package com.cinetix.showtime.infrastructure.messaging;

import com.cinetix.outbox.OutboxEvent;
import com.cinetix.outbox.OutboxJpaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Regression test for B-01: outbox payload must not be double JSON-encoded. */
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

    private final ObjectMapper objectMapper = new ObjectMapper();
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
    void relay_publishesPayloadAsJsonObject() throws Exception {
        UUID outboxId = UUID.randomUUID();
        String eventType = "showtime.events.seats-held.v1";
        ObjectNode payload = objectMapper.createObjectNode().put("eventType", eventType);

        OutboxEvent pending = OutboxEvent.builder()
            .id(outboxId)
            .aggregateType("Showtime")
            .aggregateId(UUID.randomUUID().toString())
            .eventType(eventType)
            .payload(payload)
            .build();
        when(outboxRepo.findPendingBatch(anyInt())).thenReturn(List.of(pending));

        adapter.relay();

        assertThat(rabbitTemplate.message).as("message sent to broker").isNotNull();
        JsonNode body = objectMapper.readTree(rabbitTemplate.message.getBody());
        assertThat(body.isObject())
            .as("body must be a JSON object, was: %s", new String(rabbitTemplate.message.getBody()))
            .isTrue();
        assertThat(body.path("eventType").asText()).isEqualTo(eventType);
        assertThat(rabbitTemplate.exchange).isEqualTo("cinetix.events");
        assertThat(rabbitTemplate.routingKey).isEqualTo(eventType);
        assertThat(rabbitTemplate.message.getMessageProperties().getMessageId()).isEqualTo(outboxId.toString());

        verify(outboxRepo).markProcessed(eq(outboxId), any());
    }
}
