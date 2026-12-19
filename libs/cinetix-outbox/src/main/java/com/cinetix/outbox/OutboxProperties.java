package com.cinetix.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Poll interval is read directly by {@code @Scheduled} from {@code cinetix.outbox.relay-interval-ms}. */
@ConfigurationProperties(prefix = "cinetix.outbox")
public record OutboxProperties(
    @DefaultValue("cinetix.events") String exchange,
    @DefaultValue("100") int batchSize,
    @DefaultValue("5") int maxRetries,
    @DefaultValue("1000") long baseBackoffMs,
    @DefaultValue("60000") long maxBackoffMs) {
}
