package com.cinetix.booking.infrastructure.messaging;

import com.cinetix.booking.domain.port.outbound.EventPublisherPort;
import com.cinetix.common.domain.DomainEvent;
import com.cinetix.outbox.OutboxEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class OutboxEventPublisherAdapter implements EventPublisherPort {

    private final OutboxEventPublisher outboxEventPublisher;

    @Override
    public void publishAll(List<DomainEvent> events) {
        outboxEventPublisher.publishAll(events);
    }
}
