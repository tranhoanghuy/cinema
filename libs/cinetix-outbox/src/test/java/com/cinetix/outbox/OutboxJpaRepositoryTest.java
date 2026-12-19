package com.cinetix.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Real PostgreSQL + the lib's Flyway migrations. Skipped without Docker. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OutboxJpaRepositoryTest {

    @SpringBootConfiguration
    @EnableJpaRepositories(basePackageClasses = OutboxJpaRepository.class)
    @EntityScan(basePackageClasses = OutboxEvent.class)
    static class TestApp {}

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired OutboxJpaRepository repo;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        jdbc.update("DELETE FROM outbox_events");
    }

    @Test
    @Timeout(30)
    void concurrentRelays_claimDisjointBatches() throws Exception {
        for (int i = 0; i < 10; i++) insertPending(null);

        var firstHoldsLocks = new CountDownLatch(1);
        var secondFinished = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<Set<UUID>> first = executor.submit(() -> tx.execute(status -> {
                Set<UUID> claimed = ids(repo.findPendingBatch(5));
                firstHoldsLocks.countDown();
                awaitQuietly(secondFinished);
                return claimed;
            }));
            assertThat(firstHoldsLocks.await(10, SECONDS)).isTrue();

            Set<UUID> second = tx.execute(status -> ids(repo.findPendingBatch(5)));
            secondFinished.countDown();

            assertThat(second).hasSize(5);
            assertThat(first.get(10, SECONDS)).hasSize(5).doesNotContainAnyElementsOf(second);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void findPendingBatch_skipsEventsWhoseRetryIsNotDue() {
        UUID fresh = insertPending(null);
        UUID due = insertPending(Instant.now().minusSeconds(1));
        insertPending(Instant.now().plusSeconds(60));

        Set<UUID> claimed = tx.execute(status -> ids(repo.findPendingBatch(10)));

        assertThat(claimed).containsExactlyInAnyOrder(fresh, due);
    }

    @Test
    void scheduleRetry_incrementsCountAndDefersEvent() {
        UUID id = insertPending(null);
        Instant retryAfter = Instant.now().plusSeconds(30).truncatedTo(ChronoUnit.MICROS);

        tx.executeWithoutResult(status -> repo.scheduleRetry(id, "broker down", retryAfter));

        var row = jdbc.queryForMap(
            "SELECT retry_count, error_message, retry_after, status FROM outbox_events WHERE id = ?", id);
        assertThat(row.get("retry_count")).isEqualTo(1);
        assertThat(row.get("error_message")).isEqualTo("broker down");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Timestamp) row.get("retry_after")).toInstant()).isCloseTo(retryAfter, within(1, ChronoUnit.MILLIS));
    }

    @Test
    void markProcessedAndMarkFailed_updateStatus() {
        UUID processed = insertPending(null);
        UUID failed = insertPending(null);

        tx.executeWithoutResult(status -> {
            repo.markProcessed(processed, Instant.now());
            repo.markFailed(failed, "gave up");
        });

        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, processed))
            .isEqualTo("PROCESSED");
        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, failed))
            .isEqualTo("FAILED");
        List<OutboxEvent> stillPending = tx.execute(status -> repo.findPendingBatch(10));
        assertThat(stillPending).isEmpty();
    }

    private UUID insertPending(Instant retryAfter) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, retry_after)
                VALUES (?, 'Test', 'agg-1', 'test.events.created.v1', '{}'::jsonb, ?)
                """,
            new Object[]{id, retryAfter == null ? null : Timestamp.from(retryAfter)},
            new int[]{Types.OTHER, Types.TIMESTAMP});
        return id;
    }

    private static Set<UUID> ids(List<OutboxEvent> events) {
        return events.stream().map(OutboxEvent::getId).collect(Collectors.toSet());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
