package com.cinetix.outbox;

import com.cinetix.common.domain.DomainEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Slf4j
public class OutboxEventPublisher {

    private final OutboxJpaRepository outboxRepo;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final OutboxProperties props;
    private final Clock clock;

    public OutboxEventPublisher(OutboxJpaRepository outboxRepo, RabbitTemplate rabbitTemplate,
                                ObjectMapper objectMapper, OutboxProperties props, Clock clock) {
        this.outboxRepo = outboxRepo;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.props = props;
        this.clock = clock;
    }

    /** Writes events to the outbox in the caller's transaction, so they commit atomically with the state change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishAll(List<? extends DomainEvent> events) {
        for (DomainEvent event : events) {
            outboxRepo.save(OutboxEvent.builder()
                .aggregateType(event.getAggregateType())
                .aggregateId(event.getAggregateId().toString())
                .eventType(event.getEventType())
                .payload(objectMapper.valueToTree(event))
                .metadata(traceMetadata())
                .build());
        }
    }

    @Scheduled(fixedDelayString = "${cinetix.outbox.relay-interval-ms:500}")
    @Transactional
    public void relay() {
        for (OutboxEvent event : outboxRepo.findPendingBatch(props.batchSize())) {
            try {
                rabbitTemplate.send(props.exchange(), event.getEventType(), toMessage(event));
                outboxRepo.markProcessed(event.getId(), clock.instant());
            } catch (Exception e) {
                handleFailure(event, e);
            }
        }
    }

    static long backoffMillis(int retryCount, long baseMs, long maxMs) {
        return Math.min(maxMs, baseMs * (1L << Math.min(retryCount, 30)));
    }

    private void handleFailure(OutboxEvent event, Exception e) {
        int attempt = event.getRetryCount() + 1;
        if (attempt >= props.maxRetries()) {
            log.error("Outbox event {} failed on attempt {}, giving up: {}", event.getId(), attempt, e.getMessage());
            outboxRepo.markFailed(event.getId(), e.getMessage());
            return;
        }
        Instant retryAfter = clock.instant()
            .plusMillis(backoffMillis(event.getRetryCount(), props.baseBackoffMs(), props.maxBackoffMs()));
        log.warn("Outbox event {} failed on attempt {}, retrying after {}: {}",
            event.getId(), attempt, retryAfter, e.getMessage());
        outboxRepo.scheduleRetry(event.getId(), e.getMessage(), retryAfter);
    }

    // Raw JSON bytes: the payload is already JSON and must bypass the template's Jackson converter (B-01).
    private Message toMessage(OutboxEvent event) throws JsonProcessingException {
        return MessageBuilder
            .withBody(objectMapper.writeValueAsBytes(event.getPayload()))
            .setContentType(MessageProperties.CONTENT_TYPE_JSON)
            .setContentEncoding(StandardCharsets.UTF_8.name())
            .setMessageId(event.getId().toString())
            .setHeader("eventType", event.getEventType())
            .build();
    }

    private ObjectNode traceMetadata() {
        ObjectNode meta = objectMapper.createObjectNode();
        meta.put("traceId", Objects.requireNonNullElse(MDC.get("traceId"), ""));
        meta.put("spanId", Objects.requireNonNullElse(MDC.get("spanId"), ""));
        return meta;
    }
}
