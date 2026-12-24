package com.cinetix.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Poll interval is read directly by {@code @Scheduled} from {@code cinetix.outbox.relay-interval-ms}.
 * Broker failures are retried forever with capped exponential backoff; from
 * {@code alertAfterRetries} on, each failure is logged at ERROR so it can be alerted on. A publish the
 * broker returns as unroutable is retried too (the consumer's queue is missing), unless its event type
 * starts with one of {@code unroutedOkPrefixes}.
 */
@ConfigurationProperties(prefix = "cinetix.outbox")
public record OutboxProperties(
    @DefaultValue("cinetix.events") String exchange,
    @DefaultValue("100") int batchSize,
    @DefaultValue("10") int alertAfterRetries,
    @DefaultValue("1000") long baseBackoffMs,
    @DefaultValue("60000") long maxBackoffMs,
    @DefaultValue("5000") long confirmTimeoutMs,
    @DefaultValue({}) List<String> unroutedOkPrefixes) {

    /** Event types (by routing-key prefix) that may legitimately have no bound queue yet. */
    boolean mayBeUnrouted(String eventType) {
        return unroutedOkPrefixes.stream().anyMatch(eventType::startsWith);
    }
}
