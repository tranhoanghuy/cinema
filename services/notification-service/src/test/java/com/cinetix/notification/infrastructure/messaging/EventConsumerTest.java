package com.cinetix.notification.infrastructure.messaging;

import com.cinetix.notification.application.NotificationService;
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

/** A4: redelivered booking events must not send the confirmation email twice. */
class EventConsumerTest {

    private static final long TAG = 5L;

    private NotificationService appService;
    private ProcessedEventStore processedEvents;
    private PlatformTransactionManager txManager;
    private Channel channel;
    private EventConsumer consumer;

    @BeforeEach
    void setUp() {
        appService = mock(NotificationService.class);
        processedEvents = mock(ProcessedEventStore.class);
        txManager = mock(PlatformTransactionManager.class);
        channel = mock(Channel.class);
        consumer = new EventConsumer(appService, new ObjectMapper(), processedEvents,
            new TransactionTemplate(txManager));
    }

    private static Message confirmedEvent(UUID messageId) {
        String json = """
            {"eventType":"booking.events.confirmed.v1",
             "aggregateId":{"value":"%s"},"customerId":{"value":"%s"}}"""
            .formatted(UUID.randomUUID(), UUID.randomUUID());
        var builder = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(TAG);
        if (messageId != null) builder.setMessageId(messageId.toString());
        return builder.build();
    }

    private void verifyConfirmationSent(int times) {
        verify(appService, org.mockito.Mockito.times(times)).sendBookingConfirmation(
            any(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void firstDelivery_sendsConfirmation_andAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, EventConsumer.CONSUMER_GROUP)).thenReturn(true);

        consumer.consume(confirmedEvent(messageId), channel);

        verifyConfirmationSent(1);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void duplicateDelivery_doesNotSendAgain_butAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, EventConsumer.CONSUMER_GROUP)).thenReturn(false);

        consumer.consume(confirmedEvent(messageId), channel);

        verifyConfirmationSent(0);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void failingHandler_rollsBackDedupeMark_andDeadLetters() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, EventConsumer.CONSUMER_GROUP)).thenReturn(true);
        doThrow(new IllegalStateException("db down")).when(appService).sendBookingConfirmation(
            any(), anyString(), anyString(), anyString(), anyString(), anyString());

        consumer.consume(confirmedEvent(messageId), channel);

        verify(txManager).rollback(any());
        verify(channel).basicNack(TAG, false, false);
        verify(channel, never()).basicAck(anyLong(), eq(false));
    }

    @Test
    void messageWithoutId_isDeadLettered_withoutProcessing() throws Exception {
        consumer.consume(confirmedEvent(null), channel);

        verifyNoInteractions(appService, processedEvents);
        verify(channel).basicNack(TAG, false, false);
    }
}
