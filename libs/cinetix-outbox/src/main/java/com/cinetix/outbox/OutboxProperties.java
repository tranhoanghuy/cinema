package com.cinetix.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Poll interval is read directly by {@code @Scheduled} from {@code cinetix.outbox.relay-interval-ms}.
 * Broker failures are retried forever with capped exponential backoff; from
 * {@code alertAfterRetries} on, each failure is logged at ERROR so it can be alerted on.
 */
@ConfigurationProperties(prefix = "cinetix.outbox")
public record OutboxProperties(
    @DefaultValue("cinetix.events") String exchange,
    @DefaultValue("100") int batchSize,
    @DefaultValue("10") int alertAfterRetries,
    @DefaultValue("1000") long baseBackoffMs,
    @DefaultValue("60000") long maxBackoffMs,
    @DefaultValue("5000") long confirmTimeoutMs) {
}
