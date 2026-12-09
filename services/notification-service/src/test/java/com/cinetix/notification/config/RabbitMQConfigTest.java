package com.cinetix.notification.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Regression test for B-02: a queue that dead-letters to an exchange is useless unless that
 * exchange routes the dead-letter routing key to a declared DLQ. Otherwise RabbitMQ silently
 * drops every rejected/expired message.
 */
class RabbitMQConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(RabbitMQConfig.class)
        .withBean(ConnectionFactory.class, () -> mock(ConnectionFactory.class));

    @Test
    void everyDeadLetteringQueue_isRoutedToADeclaredDlq() {
        runner.run(ctx -> {
            Collection<Queue> queues = ctx.getBeansOfType(Queue.class).values();
            Collection<Binding> bindings = ctx.getBeansOfType(Binding.class).values();
            Set<String> exchanges = ctx.getBeansOfType(Exchange.class).values().stream()
                .map(Exchange::getName).collect(Collectors.toSet());
            Set<String> queueNames = queues.stream().map(Queue::getName).collect(Collectors.toSet());

            var deadLettering = queues.stream()
                .filter(q -> q.getArguments().containsKey("x-dead-letter-exchange"))
                .toList();
            assertThat(deadLettering).as("queues with a dead-letter exchange").isNotEmpty();

            for (Queue q : deadLettering) {
                String dlx = (String) q.getArguments().get("x-dead-letter-exchange");
                String dlRoutingKey = (String) q.getArguments().get("x-dead-letter-routing-key");

                assertThat(exchanges).as("DLX of %s must be declared", q.getName()).contains(dlx);
                assertThat(bindings)
                    .as("%s dead-letters to '%s' with key '%s' but nothing is bound there",
                        q.getName(), dlx, dlRoutingKey)
                    .anySatisfy(b -> {
                        assertThat(b.getExchange()).isEqualTo(dlx);
                        assertThat(b.getRoutingKey()).isEqualTo(dlRoutingKey);
                        assertThat(b.getDestinationType()).isEqualTo(Binding.DestinationType.QUEUE);
                        assertThat(b.getDestination()).isNotEqualTo(q.getName()).isIn(queueNames);
                    });
            }
        });
    }
}
