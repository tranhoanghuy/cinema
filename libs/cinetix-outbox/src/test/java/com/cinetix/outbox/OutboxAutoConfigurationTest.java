package com.cinetix.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OutboxAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(OutboxAutoConfiguration.class));

    @Configuration(proxyBeanMethods = false)
    static class RabbitAndJackson {
        @Bean RabbitTemplate rabbitTemplate() { return mock(RabbitTemplate.class); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class OutboxRepository {
        @Bean OutboxJpaRepository outboxJpaRepository() { return mock(OutboxJpaRepository.class); }
    }

    @Test
    void registersPublisherWithDefaults_whenRepositoryAndRabbitArePresent() {
        runner.withUserConfiguration(RabbitAndJackson.class, OutboxRepository.class).run(ctx -> {
            assertThat(ctx).hasSingleBean(OutboxEventPublisher.class);
            OutboxProperties props = ctx.getBean(OutboxProperties.class);
            assertThat(props.exchange()).isEqualTo("cinetix.events");
            assertThat(props.batchSize()).isEqualTo(100);
            assertThat(props.maxRetries()).isEqualTo(5);
            assertThat(props.baseBackoffMs()).isEqualTo(1_000);
            assertThat(props.maxBackoffMs()).isEqualTo(60_000);
        });
    }

    @Test
    void bindsOverriddenProperties() {
        runner.withUserConfiguration(RabbitAndJackson.class, OutboxRepository.class)
            .withPropertyValues("cinetix.outbox.batch-size=10", "cinetix.outbox.base-backoff-ms=250")
            .run(ctx -> {
                assertThat(ctx.getBean(OutboxProperties.class).batchSize()).isEqualTo(10);
                assertThat(ctx.getBean(OutboxProperties.class).baseBackoffMs()).isEqualTo(250);
            });
    }

    @Test
    void backsOff_whenServiceHasNoOutboxRepository() {
        runner.withUserConfiguration(RabbitAndJackson.class)
            .run(ctx -> assertThat(ctx).doesNotHaveBean(OutboxEventPublisher.class));
    }

    @Test
    void isRegisteredAsSpringBootAutoConfiguration() {
        var candidates = ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader());
        assertThat(candidates.getCandidates()).contains(OutboxAutoConfiguration.class.getName());
    }
}
