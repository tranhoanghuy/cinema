package com.cinetix.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@AutoConfiguration(after = {
    JpaRepositoriesAutoConfiguration.class, RabbitAutoConfiguration.class, JacksonAutoConfiguration.class})
@ConditionalOnClass(RabbitTemplate.class)
@ConditionalOnBean({OutboxJpaRepository.class, RabbitTemplate.class})
@EnableConfigurationProperties(OutboxProperties.class)
@EnableScheduling
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxEventPublisher outboxEventPublisher(OutboxJpaRepository outboxRepo,
                                                     RabbitTemplate rabbitTemplate,
                                                     ObjectMapper objectMapper,
                                                     OutboxProperties props,
                                                     ObjectProvider<Clock> clock,
                                                     ObjectProvider<MeterRegistry> meterRegistry) {
        requirePublisherConfirms(rabbitTemplate);
        meterRegistry.ifAvailable(registry -> OutboxMetrics.register(registry, outboxRepo));
        return new OutboxEventPublisher(outboxRepo, rabbitTemplate, objectMapper, props,
            clock.getIfAvailable(Clock::systemUTC));
    }

    /** Without confirms no publish is ever acked, so every event would be retried forever. Fail fast instead. */
    static void requirePublisherConfirms(RabbitTemplate rabbitTemplate) {
        ConnectionFactory cf = rabbitTemplate.getConnectionFactory();
        if (cf == null || !cf.isPublisherConfirms()) {
            throw new IllegalStateException("cinetix-outbox needs publisher confirms: set "
                + "spring.rabbitmq.publisher-confirm-type=correlated (the library default) and do not override it");
        }
    }
}
