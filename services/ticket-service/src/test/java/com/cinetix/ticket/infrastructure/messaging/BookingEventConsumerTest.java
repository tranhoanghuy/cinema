package com.cinetix.ticket.infrastructure.messaging;

import com.cinetix.ticket.application.TicketApplicationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A4 / B-16: redelivered booking events must not issue duplicate tickets. */
class BookingEventConsumerTest {

    private static final long TAG = 3L;

    private TicketApplicationService appService;
    private ProcessedEventStore processedEvents;
    private PlatformTransactionManager txManager;
    private Channel channel;
    private BookingEventConsumer consumer;

    @BeforeEach
    void setUp() {
        appService = mock(TicketApplicationService.class);
        processedEvents = mock(ProcessedEventStore.class);
        txManager = mock(PlatformTransactionManager.class);
        channel = mock(Channel.class);
        consumer = new BookingEventConsumer(appService, new ObjectMapper(), processedEvents,
            new TransactionTemplate(txManager));
    }

    private static Message confirmedEvent(UUID messageId) {
        String json = """
            {"eventType":"booking.events.confirmed.v1",
             "aggregateId":{"value":"%s"},"customerId":{"value":"%s"},"showtimeId":{"value":"%s"},
             "seatIds":[{"value":"%s"}],"finalAmount":{"amount":100000}}"""
            .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var builder = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(TAG);
        if (messageId != null) builder.setMessageId(messageId.toString());
        return builder.build();
    }

    /** Shape produced by booking-service since B-17: showtime snapshot and per-seat code and price. */
    private static Message enrichedConfirmedEvent(UUID seatA, UUID seatB) {
        String json = """
            {"eventType":"booking.events.confirmed.v1",
             "aggregateId":{"value":"%s"},"customerId":{"value":"%s"},"showtimeId":{"value":"%s"},
             "seatIds":[{"value":"%s"},{"value":"%s"}],"finalAmount":{"amount":250000,"currency":"VND"},
             "movieTitle":"Dune","cinemaName":"CGV Vincom","screenName":"Screen 3",
             "showtimeStart":"2026-12-24T12:30:00Z",
             "seats":[{"seatId":{"value":"%s"},"seatCode":"C4","category":"VIP","price":{"amount":150000,"currency":"VND"}},
                      {"seatId":{"value":"%s"},"seatCode":"C5","category":"STANDARD","price":{"amount":100000,"currency":"VND"}}]}"""
            .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), seatA, seatB, seatA, seatB);
        return MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(TAG)
            .setMessageId(UUID.randomUUID().toString()).build();
    }

    @Test
    @SuppressWarnings("unchecked")
    void enrichedEvent_issuesTicketsWithRealShowtimeSeatAndPrice() throws Exception {
        when(processedEvents.markIfFirst(any(), any())).thenReturn(true);
        UUID seatA = UUID.randomUUID(), seatB = UUID.randomUUID();

        consumer.consume(enrichedConfirmedEvent(seatA, seatB), channel);

        ArgumentCaptor<List<TicketApplicationService.TicketIssueCommand>> captor = ArgumentCaptor.forClass(List.class);
        verify(appService).issueTickets(captor.capture());
        assertThat(captor.getValue()).extracting(
                TicketApplicationService.TicketIssueCommand::seatId,
                TicketApplicationService.TicketIssueCommand::seatCode,
                TicketApplicationService.TicketIssueCommand::unitPrice)
            .containsExactly(tuple(seatA, "C4", 150_000L), tuple(seatB, "C5", 100_000L));
        assertThat(captor.getValue()).allSatisfy(c -> {
            assertThat(c.movieTitle()).isEqualTo("Dune");
            assertThat(c.cinemaName()).isEqualTo("CGV Vincom");
            assertThat(c.screenName()).isEqualTo("Screen 3");
            assertThat(c.showtimeStart()).isEqualTo(Instant.parse("2026-12-24T12:30:00Z"));
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void showtimeStartAsEpochSeconds_isAlsoUnderstood() throws Exception {
        when(processedEvents.markIfFirst(any(), any())).thenReturn(true);
        String json = new String(enrichedConfirmedEvent(UUID.randomUUID(), UUID.randomUUID()).getBody(), StandardCharsets.UTF_8)
            .replace("\"2026-12-24T12:30:00Z\"", "1798115400.000000000");
        consumer.consume(MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(TAG)
            .setMessageId(UUID.randomUUID().toString()).build(), channel);

        ArgumentCaptor<List<TicketApplicationService.TicketIssueCommand>> captor = ArgumentCaptor.forClass(List.class);
        verify(appService).issueTickets(captor.capture());
        assertThat(captor.getValue().get(0).showtimeStart()).isEqualTo(Instant.parse("2026-12-24T12:30:00Z"));
    }

    @Test
    void firstDelivery_issuesTickets_andAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, BookingEventConsumer.CONSUMER_GROUP)).thenReturn(true);

        consumer.consume(confirmedEvent(messageId), channel);

        verify(appService).issueTickets(anyList());
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void duplicateDelivery_doesNotIssueTicketsAgain_butAcks() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, BookingEventConsumer.CONSUMER_GROUP)).thenReturn(false);

        consumer.consume(confirmedEvent(messageId), channel);

        verify(appService, never()).issueTickets(anyList());
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void failingIssue_rollsBackDedupeMark_andDeadLetters() throws Exception {
        UUID messageId = UUID.randomUUID();
        when(processedEvents.markIfFirst(messageId, BookingEventConsumer.CONSUMER_GROUP)).thenReturn(true);
        doThrow(new IllegalStateException("db down")).when(appService).issueTickets(anyList());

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
