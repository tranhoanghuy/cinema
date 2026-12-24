package com.cinetix.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * {@code cinetix.outbox.events{status=pending|failed}}: the backlog to alert on. A growing pending
 * count means the broker is not acking; any failed event needs a look (only unserializable payloads fail).
 */
final class OutboxMetrics {

    private OutboxMetrics() {}

    static void register(MeterRegistry registry, OutboxJpaRepository repo) {
        Gauge.builder("cinetix.outbox.events", repo, r -> r.countByStatus(OutboxStatus.PENDING))
            .tag("status", "pending").description("Outbox events not yet acked by the broker").register(registry);
        Gauge.builder("cinetix.outbox.events", repo, r -> r.countByStatus(OutboxStatus.FAILED))
            .tag("status", "failed").description("Outbox events that can never be published").register(registry);
    }
}
