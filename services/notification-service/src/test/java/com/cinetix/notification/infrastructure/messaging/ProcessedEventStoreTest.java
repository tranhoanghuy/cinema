package com.cinetix.notification.infrastructure.messaging;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs against real PostgreSQL with the service's own Flyway migrations. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
class ProcessedEventStoreTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static ProcessedEventStore store;

    @BeforeAll
    static void migrate() {
        var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        store = new ProcessedEventStore(new JdbcTemplate(ds));
    }

    @Test
    void markIfFirst_returnsTrueOnlyForFirstDelivery() {
        UUID eventId = UUID.randomUUID();

        assertThat(store.markIfFirst(eventId, "notification-service")).isTrue();
        assertThat(store.markIfFirst(eventId, "notification-service")).isFalse();
    }

    @Test
    void markIfFirst_tracksEachConsumerGroupSeparately() {
        UUID eventId = UUID.randomUUID();

        assertThat(store.markIfFirst(eventId, "notification-service")).isTrue();
        assertThat(store.markIfFirst(eventId, "other-group")).isTrue();
    }
}
