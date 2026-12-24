package com.cinetix.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OutboxAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(OutboxAutoConfiguration.class));

    /** A real template on a connection factory with confirms on, as the library's defaults produce. */
    @Configuration(proxyBeanMethods = false)
    static class RabbitAndJackson {
        @Bean RabbitTemplate rabbitTemplate() { return new RabbitTemplate(factory(CachingConnectionFactory.ConfirmType.CORRELATED)); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class RabbitWithoutConfirms {
        @Bean RabbitTemplate rabbitTemplate() { return new RabbitTemplate(factory(CachingConnectionFactory.ConfirmType.NONE)); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class Metrics {
        @Bean MeterRegistry meterRegistry() { return new SimpleMeterRegistry(); }
    }

    static CachingConnectionFactory factory(CachingConnectionFactory.ConfirmType type) {
        CachingConnectionFactory cf = new CachingConnectionFactory("localhost");
        cf.setPublisherConfirmType(type);
        return cf;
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
            assertThat(props.alertAfterRetries()).isEqualTo(10);
            assertThat(props.confirmTimeoutMs()).isEqualTo(5_000);
            assertThat(props.unroutedOkPrefixes()).isEmpty();
            assertThat(props.baseBackoffMs()).isEqualTo(1_000);
            assertThat(props.maxBackoffMs()).isEqualTo(60_000);
        });
    }

    @Test
    void bindsOverriddenProperties() {
        runner.withUserConfiguration(RabbitAndJackson.class, OutboxRepository.class)
            .withPropertyValues("cinetix.outbox.batch-size=10", "cinetix.outbox.base-backoff-ms=250",
                "cinetix.outbox.unrouted-ok-prefixes=showtime.events.")
            .run(ctx -> {
                assertThat(ctx.getBean(OutboxProperties.class).unroutedOkPrefixes()).containsExactly("showtime.events.");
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
    void refusesToStart_withoutPublisherConfirms() {
        // Without confirms no event would ever be acked, so nothing would ever be marked processed.
        runner.withUserConfiguration(RabbitWithoutConfirms.class, OutboxRepository.class)
            .run(ctx -> assertThat(ctx).hasFailed()
                .getFailure().rootCause().hasMessageContaining("publisher confirms"));
    }

    @Test
    void exposesBacklogGauges_whenMicrometerIsPresent() {
        runner.withUserConfiguration(RabbitAndJackson.class, Metrics.class)
            .withBean(OutboxJpaRepository.class, () -> {
                OutboxJpaRepository repo = mock(OutboxJpaRepository.class);
                when(repo.countByStatus(OutboxStatus.PENDING)).thenReturn(7L);
                when(repo.countByStatus(OutboxStatus.FAILED)).thenReturn(2L);
                return repo;
            })
            .run(ctx -> {
                MeterRegistry registry = ctx.getBean(MeterRegistry.class);
                assertThat(registry.get("cinetix.outbox.events").tag("status", "pending").gauge().value()).isEqualTo(7);
                assertThat(registry.get("cinetix.outbox.events").tag("status", "failed").gauge().value()).isEqualTo(2);
            });
    }

    @Test
    void isRegisteredAsSpringBootAutoConfiguration() {
        var candidates = ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader());
        assertThat(candidates.getCandidates()).contains(OutboxAutoConfiguration.class.getName());
    }
}
