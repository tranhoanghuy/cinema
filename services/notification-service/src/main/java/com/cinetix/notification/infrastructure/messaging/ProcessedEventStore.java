package com.cinetix.notification.infrastructure.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Inbox for idempotent consumers. Records that a consumer group has handled an event;
 * must run in the same transaction as the business change so both commit or roll back together.
 */
@Component
@RequiredArgsConstructor
public class ProcessedEventStore {

    private final JdbcTemplate jdbc;

    /** @return true if this is the first time {@code consumerGroup} sees {@code eventId}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markIfFirst(UUID eventId, String consumerGroup) {
        return jdbc.update("""
            INSERT INTO processed_events (event_id, consumer_group)
            VALUES (?, ?)
            ON CONFLICT DO NOTHING""", eventId, consumerGroup) == 1;
    }
}
