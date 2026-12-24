package com.cinetix.outbox;

import com.cinetix.common.domain.DomainEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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

    /**
     * Publishes due events with publisher confirms. The whole batch is sent first, then each confirm is
     * awaited against one shared deadline. Only a broker ack marks an event processed (B-42); every broker
     * failure is retried forever (B-41). An event whose payload cannot be serialized is failed at once.
     * A crash between the ack and this commit republishes the event: consumers de-duplicate by message id.
     */
    @Scheduled(fixedDelayString = "${cinetix.outbox.relay-interval-ms:500}")
    @Transactional
    public void relay() {
        List<InFlight> inFlight = new ArrayList<>();
        for (OutboxEvent event : outboxRepo.findPendingBatch(props.batchSize())) {
            Message message;
            try {
                message = toMessage(event);
            } catch (JsonProcessingException e) {
                log.error("Outbox event {} has an unserializable payload, marking FAILED: {}", event.getId(), e.getMessage());
                outboxRepo.markFailed(event.getId(), "unserializable payload: " + e.getMessage());
                continue;
            }
            CorrelationData correlation = new CorrelationData(event.getId().toString());
            try {
                rabbitTemplate.send(props.exchange(), event.getEventType(), message, correlation);
                inFlight.add(new InFlight(event, correlation));
            } catch (AmqpConnectException | AmqpIOException e) {
                // The broker is unreachable: every further send would block for the connection timeout
                // while this transaction holds the batch's row locks. The rest stay PENDING for the next poll.
                scheduleRetry(event, "send failed: " + e.getMessage());
                break;
            } catch (Exception e) {
                scheduleRetry(event, "send failed: " + e.getMessage());
            }
        }

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(props.confirmTimeoutMs());
        for (InFlight f : inFlight) {
            awaitConfirm(f, deadline);
        }
    }

    private void awaitConfirm(InFlight f, long deadlineNanos) {
        OutboxEvent event = f.event();
        try {
            long remaining = Math.max(0, deadlineNanos - System.nanoTime());
            CorrelationData.Confirm confirm = f.correlation().getFuture().get(remaining, TimeUnit.NANOSECONDS);
            if (!confirm.isAck()) {
                scheduleRetry(event, "broker nack: " + confirm.getReason());
                return;
            }
            if (f.correlation().getReturned() != null) {
                String replyText = f.correlation().getReturned().getReplyText();
                if (!props.mayBeUnrouted(event.getEventType())) {
                    // The consumer's queue is not declared (yet): a fresh broker or rebuilt vhost where the
                    // publisher started first. Dropping the event here would lose it.
                    scheduleRetry(event, "unroutable: " + replyText);
                    return;
                }
                log.warn("Outbox event {} ({}) had no queue bound, allowed for this type: {}",
                    event.getId(), event.getEventType(), replyText);
            }
            outboxRepo.markProcessed(event.getId(), clock.instant());
        } catch (TimeoutException e) {
            scheduleRetry(event, "no publisher confirm within " + props.confirmTimeoutMs() + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            scheduleRetry(event, "interrupted while waiting for publisher confirm");
        } catch (ExecutionException e) {
            scheduleRetry(event, "publisher confirm failed: " + e.getCause());
        }
    }

    static long backoffMillis(int retryCount, long baseMs, long maxMs) {
        return Math.min(maxMs, baseMs * (1L << Math.min(retryCount, 30)));
    }

    private void scheduleRetry(OutboxEvent event, String reason) {
        int attempt = event.getRetryCount() + 1;
        Instant retryAfter = clock.instant()
            .plusMillis(backoffMillis(event.getRetryCount(), props.baseBackoffMs(), props.maxBackoffMs()));
        if (attempt >= props.alertAfterRetries()) {
            log.error("Outbox event {} still undelivered after {} attempts, retrying after {}: {}",
                event.getId(), attempt, retryAfter, reason);
        } else {
            log.warn("Outbox event {} failed on attempt {}, retrying after {}: {}",
                event.getId(), attempt, retryAfter, reason);
        }
        outboxRepo.scheduleRetry(event.getId(), reason, retryAfter);
    }

    private record InFlight(OutboxEvent event, CorrelationData correlation) {}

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
