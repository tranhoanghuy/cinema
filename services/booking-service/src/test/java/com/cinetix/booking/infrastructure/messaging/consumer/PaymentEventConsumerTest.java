package com.cinetix.booking.infrastructure.messaging.consumer;

import com.cinetix.booking.application.saga.BookingSagaOrchestrator;
import com.cinetix.booking.infrastructure.messaging.ProcessedEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A4: duplicate deliveries of the same message must not re-run the saga step. */
class PaymentEventConsumerTest {

    private static final long TAG = 7L;

    private BookingSagaOrchestrator saga;
    private ProcessedEventStore processedEvents;
    private PlatformTransactionManager txManager;
    private Channel channel;
    private PaymentEventConsumer consumer;

    @BeforeEach
    void setUp() {
        saga = mock(BookingSagaOrchestrator.class);
        processedEvents = mock(ProcessedEventStore.class);
        txManager = mock(PlatformTransactionManager.class);
        channel = mock(Channel.class);
        consumer = new PaymentEventConsumer(saga, new ObjectMapper(), processedEvents,
            new TransactionTemplate(txManager));
    }

    private static Message completedEvent(UUID messageId, UUID bookingId) {
        String json = """
            {"eventType":"payment.events.completed.v1","bookingId":"%s"}""".formatted(bookingId);
        var builder = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(TAG);
        if (messageId != null) builder.setMessageId(messageId.toString());
        return builder.build();
    }

    @Test
    void firstDelivery_runsSagaStep_andAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, PaymentEventConsumer.CONSUMER_GROUP)).thenReturn(true);

        consumer.consume(completedEvent(messageId, bookingId), channel);

        verify(saga).onPaymentConfirmed(bookingId);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void duplicateDelivery_skipsSagaStep_butAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, PaymentEventConsumer.CONSUMER_GROUP)).thenReturn(false);

        consumer.consume(completedEvent(messageId, UUID.randomUUID()), channel);

        verify(saga, never()).onPaymentConfirmed(any());
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void failingSagaStep_rollsBackDedupeMark_andDeadLetters() throws Exception {
        UUID messageId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, PaymentEventConsumer.CONSUMER_GROUP)).thenReturn(true);
        doThrow(new IllegalStateException("boom")).when(saga).onPaymentConfirmed(bookingId);

        consumer.consume(completedEvent(messageId, bookingId), channel);

        verify(txManager).rollback(any()); // dedupe row is rolled back with the business change
        verify(channel).basicNack(TAG, false, false);
        verify(channel, never()).basicAck(anyLong(), eq(false));
    }

    @Test
    void messageWithoutId_isDeadLettered_withoutProcessing() throws Exception {
        consumer.consume(completedEvent(null, UUID.randomUUID()), channel);

        verifyNoInteractions(saga, processedEvents);
        verify(channel).basicNack(TAG, false, false);
    }

    @Test
    void failedEvent_isDispatchedToCompensation() throws Exception {
        UUID messageId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, PaymentEventConsumer.CONSUMER_GROUP)).thenReturn(true);
        String json = """
            {"eventType":"payment.events.failed.v1","bookingId":"%s","reason":"card declined"}""".formatted(bookingId);
        Message msg = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8))
            .setDeliveryTag(TAG).setMessageId(messageId.toString()).build();

        consumer.consume(msg, channel);

        verify(saga).onPaymentFailed(bookingId, "card declined");
        verify(channel).basicAck(TAG, false);
        verify(saga, never()).onPaymentConfirmed(any());
        verify(saga, never()).onPaymentTimeout(any());
        verify(processedEvents).markIfFirst(eq(messageId), anyString());
    }
}
