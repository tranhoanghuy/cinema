package com.cinetix.outbox;

import com.cinetix.common.domain.DomainEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.net.ConnectException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxEventPublisherTest {

    /** How the fake broker answers a publish. */
    enum BrokerReply { ACK, NACK, SILENT, RETURN_THEN_ACK }

    /**
     * Real RabbitTemplate (so the production converter is in play) that captures instead of sending
     * and answers publisher confirms the way the test asks.
     */
    static class CapturingRabbitTemplate extends RabbitTemplate {
        final List<Message> sent = new ArrayList<>();
        final List<CorrelationData> correlations = new ArrayList<>();
        String exchange;
        String routingKey;
        RuntimeException failWith;
        BrokerReply reply = BrokerReply.ACK;
        int sendAttempts;
        int failAfter;

        @Override
        public void send(String exchange, String routingKey, Message message, CorrelationData correlationData) {
            sendAttempts++;
            if (failWith != null && sendAttempts > failAfter) throw failWith;
            this.exchange = exchange;
            this.routingKey = routingKey;
            sent.add(message);
            correlations.add(correlationData);
            switch (reply) {
                case ACK -> correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
                case NACK -> correlationData.getFuture().complete(new CorrelationData.Confirm(false, "queue full"));
                case RETURN_THEN_ACK -> {
                    correlationData.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", exchange, routingKey));
                    correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
                }
                case SILENT -> { /* no confirm ever arrives */ }
            }
        }
    }

    record SampleEvent(UUID id, UUID bookingId) implements DomainEvent {
        public UUID getEventId() { return id; }
        public String getEventType() { return "sample.events.created.v1"; }
        public String getAggregateType() { return "Sample"; }
        public Object getAggregateId() { return bookingId; }
        public Instant getOccurredAt() { return Instant.EPOCH; }
    }

    static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    final OutboxProperties props = new OutboxProperties("cinetix.events", 100, 10, 1_000, 60_000, 50, List.of("sample.events."));
    OutboxJpaRepository repo;
    CapturingRabbitTemplate rabbit;
    OutboxEventPublisher publisher;

    @BeforeEach
    void setUp() {
        repo = mock(OutboxJpaRepository.class);
        rabbit = new CapturingRabbitTemplate();
        rabbit.setMessageConverter(new Jackson2JsonMessageConverter());
        publisher = new OutboxEventPublisher(repo, rabbit, objectMapper, props, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void relay_publishesPayloadAsJsonObject_thatConsumersCanRead() throws Exception {
        // Regression for B-01: payload must not be double-encoded into a JSON string literal.
        UUID bookingId = UUID.randomUUID();
        var payload = objectMapper.createObjectNode();
        payload.put("eventType", "booking.events.confirmed.v1");
        payload.putObject("aggregateId").put("value", bookingId.toString());
        OutboxEvent event = pending(0, "booking.events.confirmed.v1", payload);
        when(repo.findPendingBatch(100)).thenReturn(List.of(event));

        publisher.relay();

        assertThat(rabbit.sent).hasSize(1);
        Message message = rabbit.sent.get(0);
        JsonNode body = objectMapper.readTree(message.getBody());
        assertThat(body.isObject()).as("body: %s", new String(message.getBody())).isTrue();
        assertThat(body.path("aggregateId").path("value").asText()).isEqualTo(bookingId.toString());
        assertThat(rabbit.exchange).isEqualTo("cinetix.events");
        assertThat(rabbit.routingKey).isEqualTo("booking.events.confirmed.v1");
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(event.getId().toString());
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().<String>getHeader("eventType")).isEqualTo("booking.events.confirmed.v1");
    }

    @Test
    void relay_marksEventProcessedAfterSuccessfulSend() {
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));

        publisher.relay();

        verify(repo).markProcessed(event.getId(), NOW);
        verify(repo, never()).scheduleRetry(any(), any(), any());
    }

    @Test
    void relay_onFailure_schedulesRetryWithExponentialBackoff() {
        OutboxEvent event = pending(2);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.failWith = new AmqpConnectException(new ConnectException("broker down"));

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), eq(NOW.plusMillis(4_000)));
        verify(repo, never()).markProcessed(any(), any());
        verify(repo, never()).markFailed(any(), any());
    }

    @Test
    void relay_neverGivesUpOnBrokerOutage() {
        // B-41: a long outage used to turn PENDING into FAILED after 5 attempts, losing the event.
        OutboxEvent event = pending(50);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.failWith = new AmqpConnectException(new ConnectException("broker down"));

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), eq(NOW.plusMillis(60_000)));
        verify(repo, never()).markFailed(any(), any());
    }

    @Test
    void relay_brokerNack_isRetried_notProcessed() {
        // B-42: only a broker ack counts as delivered.
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.reply = BrokerReply.NACK;

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), eq(NOW.plusMillis(1_000)));
        verify(repo, never()).markProcessed(any(), any());
    }

    @Test
    void relay_noConfirmBeforeDeadline_isRetried_notProcessed() {
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.reply = BrokerReply.SILENT;

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), any());
        verify(repo, never()).markProcessed(any(), any());
    }

    @Test
    void relay_waitsForTheWholeBatchAgainstOneDeadline() {
        List<OutboxEvent> batch = List.of(pending(0), pending(0), pending(0), pending(0));
        when(repo.findPendingBatch(anyInt())).thenReturn(batch);
        rabbit.reply = BrokerReply.SILENT;

        long start = System.nanoTime();
        publisher.relay();
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        // One 50 ms deadline for the batch, not 50 ms per event.
        assertThat(tookMs).isLessThan(180);
        batch.forEach(e -> verify(repo).scheduleRetry(eq(e.getId()), any(), any()));
    }

    @Test
    void relay_correlatesEachPublishWithItsEventId() {
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));

        publisher.relay();

        assertThat(rabbit.correlations).singleElement()
            .satisfies(cd -> assertThat(cd.getId()).isEqualTo(event.getId().toString()));
    }

    @Test
    void relay_unroutableEvent_ofATypeNobodyNeedsYet_isProcessed() {
        // Allowed by cinetix.outbox.unrouted-ok-prefixes (sample.events. here): retrying would clog the outbox.
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.reply = BrokerReply.RETURN_THEN_ACK;

        publisher.relay();

        verify(repo).markProcessed(event.getId(), NOW);
        verify(repo, never()).scheduleRetry(any(), any(), any());
    }

    @Test
    void relay_unroutableEvent_ofAnyOtherType_isRetried() {
        // NO_ROUTE for payment.events.* means the consumer's queue is not declared yet (fresh broker,
        // rebuilt vhost): dropping it would lose a payment.
        OutboxEvent event = pending(0, "payment.events.completed.v1", objectMapper.createObjectNode());
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.reply = BrokerReply.RETURN_THEN_ACK;

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), eq(NOW.plusMillis(1_000)));
        verify(repo, never()).markProcessed(any(), any());
    }

    @Test
    void relay_stopsTheBatchOnTheFirstConnectionFailure() {
        // Each send to an unreachable broker can block for the connection timeout while row locks are held.
        OutboxEvent first = pending(0);
        OutboxEvent second = pending(0);
        OutboxEvent third = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(first, second, third));
        rabbit.failWith = new AmqpConnectException(new ConnectException("broker down"));

        publisher.relay();

        assertThat(rabbit.sendAttempts).isEqualTo(1);
        verify(repo).scheduleRetry(eq(first.getId()), any(), any());
        verify(repo, never()).scheduleRetry(eq(second.getId()), any(), any());
        verify(repo, never()).scheduleRetry(eq(third.getId()), any(), any());
    }

    @Test
    void relay_stillWaitsForConfirmsOfEventsSentBeforeTheConnectionFailed() {
        OutboxEvent sent = pending(0);
        OutboxEvent failed = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(sent, failed));
        rabbit.failAfter = 1;
        rabbit.failWith = new AmqpConnectException(new ConnectException("broker down"));

        publisher.relay();

        verify(repo).markProcessed(sent.getId(), NOW);
        verify(repo).scheduleRetry(eq(failed.getId()), any(), any());
    }

    @Test
    void relay_unserializablePayload_isFailedAtOnce() {
        OutboxEvent bad = pending(0, "sample.events.created.v1", objectMapper.getNodeFactory().pojoNode(new Object()));
        OutboxEvent good = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(bad, good));

        publisher.relay();

        verify(repo).markFailed(eq(bad.getId()), any());
        verify(repo).markProcessed(good.getId(), NOW);
    }

    @Test
    void relay_requestsConfiguredBatchSize() {
        publisher.relay();

        verify(repo).findPendingBatch(100);
        assertThat(rabbit.sent).isEmpty();
    }

    @Test
    void backoffMillis_doublesPerAttemptAndIsCapped() {
        assertThat(OutboxEventPublisher.backoffMillis(0, 1_000, 60_000)).isEqualTo(1_000);
        assertThat(OutboxEventPublisher.backoffMillis(1, 1_000, 60_000)).isEqualTo(2_000);
        assertThat(OutboxEventPublisher.backoffMillis(3, 1_000, 60_000)).isEqualTo(8_000);
        assertThat(OutboxEventPublisher.backoffMillis(6, 1_000, 60_000)).isEqualTo(60_000);
        assertThat(OutboxEventPublisher.backoffMillis(500, 1_000, 60_000)).isEqualTo(60_000);
    }

    @Test
    void publishAll_writesOneOutboxRowPerEvent() {
        UUID bookingId = UUID.randomUUID();

        publisher.publishAll(List.of(new SampleEvent(UUID.randomUUID(), bookingId)));

        var captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repo).save(captor.capture());
        OutboxEvent saved = captor.getValue();
        assertThat(saved.getAggregateType()).isEqualTo("Sample");
        assertThat(saved.getAggregateId()).isEqualTo(bookingId.toString());
        assertThat(saved.getEventType()).isEqualTo("sample.events.created.v1");
        assertThat(saved.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(saved.getPayload().path("eventType").asText()).isEqualTo("sample.events.created.v1");
        assertThat(saved.getMetadata().has("traceId")).isTrue();
    }

    private OutboxEvent pending(int retryCount) {
        return pending(retryCount, "sample.events.created.v1", objectMapper.createObjectNode());
    }

    private OutboxEvent pending(int retryCount, String eventType, JsonNode payload) {
        return OutboxEvent.builder()
            .id(UUID.randomUUID())
            .aggregateType("Sample")
            .aggregateId("agg-1")
            .eventType(eventType)
            .payload(payload)
            .retryCount(retryCount)
            .build();
    }
}
