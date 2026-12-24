package com.cinetix.outbox;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * The relay only marks an event processed on a broker ack (B-42), so it needs publisher confirms and
 * returns on the connection factory. These are added as the lowest-priority property source: any
 * service setting wins.
 */
public class OutboxEnvironmentDefaults implements EnvironmentPostProcessor {

    static final String SOURCE_NAME = "cinetixOutboxDefaults";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().contains(SOURCE_NAME)) return;
        environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, Map.of(
            "spring.rabbitmq.publisher-confirm-type", "correlated",
            "spring.rabbitmq.publisher-returns", "true",
            "spring.rabbitmq.template.mandatory", "true",
            // amqp-client's default is 60 s: a black-holed broker would hold the relay's row locks that long.
            "spring.rabbitmq.connection-timeout", "5s")));
    }
}
