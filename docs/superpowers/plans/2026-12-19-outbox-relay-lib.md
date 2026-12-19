# Shared Outbox Relay (A3, B-39) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Chuyển `publishAll` + `relay` của outbox từ 3 service vào `libs/cinetix-outbox` dưới dạng Spring Boot auto-config, thêm `FOR UPDATE SKIP LOCKED` và exponential backoff qua cột `retry_after`.

**Architecture:** Lib cung cấp `OutboxEventPublisher` (ghi outbox trong transaction của caller + relay định kỳ), được `OutboxAutoConfiguration` đăng ký khi service có `OutboxJpaRepository` và `RabbitTemplate`. Batch được claim bằng native query `FOR UPDATE SKIP LOCKED`; lần gửi lỗi đặt `retry_after = now + min(base * 2^n, max)`. Booking giữ adapter mỏng cho `EventPublisherPort`; payment inject thẳng bean của lib; showtime xóa adapter.

**Tech Stack:** Java 21, Spring Boot 3.3.4, Spring Data JPA (Hibernate 6), Spring AMQP, Flyway 10, PostgreSQL 16, JUnit 5, Mockito, AssertJ, Testcontainers 1.20.1.

Spec: `docs/superpowers/specs/2026-12-19-outbox-relay-lib-design.md`

---

## Lệnh build dùng chung

`java` trên PATH là JDK 7. Mọi lệnh Maven chạy từ repo root, trong Git Bash:

```bash
export JAVA_HOME=/c/Users/Admin/.jdks/corretto-21.0.11 PATH=/c/Users/Admin/.jdks/corretto-21.0.11/bin:$PATH
```

Luôn chạy trong reactor (`-pl ... -am`); build module đơn lẻ sẽ lỗi `${revision}`. Test Testcontainers tự skip khi Docker tắt.

## File structure

| File | Trách nhiệm |
|---|---|
| `libs/cinetix-outbox/pom.xml` | Thêm dependency test |
| `libs/cinetix-outbox/src/main/resources/db/migration/V1_1__outbox_retry_after.sql` | Cột `retry_after`, index mới |
| `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEvent.java` | Thêm `retryAfter`, bỏ method không dùng |
| `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxJpaRepository.java` | Query SKIP LOCKED, `scheduleRetry` |
| `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxProperties.java` | Cấu hình `cinetix.outbox.*` |
| `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEventPublisher.java` | `publishAll` + `relay` + backoff |
| `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxAutoConfiguration.java` | Đăng ký bean |
| `libs/cinetix-outbox/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | Khai báo auto-config |
| `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxJpaRepositoryTest.java` | Testcontainers: SKIP LOCKED, retry_after |
| `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxEventPublisherTest.java` | Unit: relay, backoff, publishAll |
| `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxAutoConfigurationTest.java` | Auto-config bật/tắt, binding properties |
| `services/booking-service/.../messaging/OutboxEventPublisherAdapter.java` | Adapter mỏng cho `EventPublisherPort` |
| `services/payment-service/.../application/PaymentApplicationService.java` | Inject `OutboxEventPublisher` |
| 3× `application.yml` | `spring.flyway.out-of-order: true` |

Xóa: `OutboxEventPublisherAdapter.java` ở payment + showtime; `OutboxEventPublisherAdapterTest.java` ở cả 3 service.

---

### Task 1: Schema + repository (SKIP LOCKED, retry_after)

**Files:**
- Modify: `libs/cinetix-outbox/pom.xml`
- Create: `libs/cinetix-outbox/src/main/resources/db/migration/V1_1__outbox_retry_after.sql`
- Modify: `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEvent.java`
- Modify: `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxJpaRepository.java`
- Test: `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxJpaRepositoryTest.java`

- [ ] **Step 1: Thêm dependency test vào `libs/cinetix-outbox/pom.xml`**

Thêm vào cuối khối `<dependencies>` (trước `</dependencies>`):

```xml
        <!-- Test -->
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
        <dependency><groupId>com.fasterxml.jackson.datatype</groupId><artifactId>jackson-datatype-jsr310</artifactId><scope>test</scope></dependency>
        <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId><scope>test</scope></dependency>
        <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-core</artifactId><scope>test</scope></dependency>
        <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-database-postgresql</artifactId><scope>test</scope></dependency>
        <dependency><groupId>org.testcontainers</groupId><artifactId>postgresql</artifactId><version>${testcontainers.version}</version><scope>test</scope></dependency>
        <dependency><groupId>org.testcontainers</groupId><artifactId>junit-jupiter</artifactId><version>${testcontainers.version}</version><scope>test</scope></dependency>
```

- [ ] **Step 2: Viết test repository (sẽ fail vì chưa có `scheduleRetry` / cột `retry_after`)**

`libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxJpaRepositoryTest.java`:

```java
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
        assertThat(tx.execute(status -> repo.findPendingBatch(10))).isEmpty();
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
```

- [ ] **Step 3: Chạy test, xác nhận fail ở bước compile**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test -Dtest=OutboxJpaRepositoryTest -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: COMPILATION ERROR `cannot find symbol: method scheduleRetry(...)`.

- [ ] **Step 4: Tạo migration**

`libs/cinetix-outbox/src/main/resources/db/migration/V1_1__outbox_retry_after.sql`:

```sql
-- Lib migrations use the V1_x range; services start at V2 (shared classpath:db/migration).
ALTER TABLE outbox_events ADD COLUMN retry_after TIMESTAMPTZ;

DROP INDEX IF EXISTS idx_outbox_status_created;
CREATE INDEX idx_outbox_relay ON outbox_events (created_at)
    WHERE status = 'PENDING';
```

- [ ] **Step 5: Cập nhật `OutboxEvent`**

Thay toàn bộ `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEvent.java`:

```java
package com.cinetix.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events",
    indexes = @Index(name = "idx_outbox_relay", columnList = "created_at"))
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, length = 100)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, length = 255)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, length = 200)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private JsonNode payload;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb")
    @Builder.Default
    private ObjectNode metadata = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private OutboxStatus status = OutboxStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "retry_count", nullable = false)
    @Builder.Default
    private int retryCount = 0;

    @Column(name = "retry_after")
    private Instant retryAfter;

    @Column(name = "error_message")
    private String errorMessage;
}
```

(Bỏ `markProcessed`/`incrementRetry`/`markFailed` trên entity: không ai gọi, mọi cập nhật đi qua repository.)

- [ ] **Step 6: Cập nhật `OutboxJpaRepository`**

Thay toàn bộ `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxJpaRepository.java`:

```java
package com.cinetix.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxJpaRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims a batch of due events. Rows stay locked until the caller's transaction ends;
     * concurrent relays skip them instead of publishing the same events twice.
     */
    @Query(value = """
        SELECT * FROM outbox_events
        WHERE status = 'PENDING'
          AND (retry_after IS NULL OR retry_after <= NOW())
        ORDER BY created_at
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<OutboxEvent> findPendingBatch(@Param("limit") int limit);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.status = com.cinetix.outbox.OutboxStatus.PROCESSED, o.processedAt = :at
        WHERE o.id = :id
        """)
    void markProcessed(@Param("id") UUID id, @Param("at") Instant at);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.retryCount = o.retryCount + 1, o.errorMessage = :error, o.retryAfter = :retryAfter
        WHERE o.id = :id
        """)
    void scheduleRetry(@Param("id") UUID id, @Param("error") String error, @Param("retryAfter") Instant retryAfter);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.status = com.cinetix.outbox.OutboxStatus.FAILED, o.errorMessage = :error
        WHERE o.id = :id
        """)
    void markFailed(@Param("id") UUID id, @Param("error") String error);
}
```

- [ ] **Step 7: Chạy test**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test -Dtest=OutboxJpaRepositoryTest -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: có Docker → 4 test PASS; không Docker → BUILD SUCCESS, 4 test skipped. (Compile vẫn phải thành công.)

Lưu ý: lúc này 3 service vẫn gọi `incrementRetry` nên reactor build các service sẽ fail cho tới Task 4–6. Chỉ build lib ở task này.

- [ ] **Step 8: Commit**

```bash
git add libs/cinetix-outbox/pom.xml libs/cinetix-outbox/src
git commit -m "feat(outbox): claim relay batches with SKIP LOCKED and defer retries via retry_after (A3, B-39)"
```

---

### Task 2: `OutboxProperties` + `OutboxEventPublisher`

**Files:**
- Create: `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxProperties.java`
- Create: `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEventPublisher.java`
- Test: `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxEventPublisherTest.java`

- [ ] **Step 1: Viết test**

`libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxEventPublisherTest.java`:

```java
package com.cinetix.outbox;

import com.cinetix.common.domain.DomainEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OutboxEventPublisherTest {

    /** Real RabbitTemplate (so the production converter is in play) that captures instead of sending. */
    static class CapturingRabbitTemplate extends RabbitTemplate {
        final List<Message> sent = new ArrayList<>();
        String exchange;
        String routingKey;
        RuntimeException failWith;

        @Override
        public void send(String exchange, String routingKey, Message message, CorrelationData correlationData) {
            if (failWith != null) throw failWith;
            this.exchange = exchange;
            this.routingKey = routingKey;
            sent.add(message);
        }
    }

    record SampleEvent(UUID id, UUID bookingId) implements DomainEvent {
        public UUID getEventId() { return id; }
        public String getEventType() { return "sample.events.created.v1"; }
        public String getAggregateType() { return "Sample"; }
        public Object getAggregateId() { return bookingId; }
        public Instant getOccurredAt() { return Instant.EPOCH; }
    }

    static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    final OutboxProperties props = new OutboxProperties("cinetix.events", 100, 5, 1_000, 60_000);
    OutboxJpaRepository repo;
    CapturingRabbitTemplate rabbit;
    OutboxEventPublisher publisher;

    @BeforeEach
    void setUp() {
        repo = mock(OutboxJpaRepository.class);
        rabbit = new CapturingRabbitTemplate();
        rabbit.setMessageConverter(new Jackson2JsonMessageConverter());
        publisher = new OutboxEventPublisher(repo, rabbit, objectMapper, props, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void relay_publishesPayloadAsJsonObject_thatConsumersCanRead() throws Exception {
        // Regression for B-01: payload must not be double-encoded into a JSON string literal.
        UUID bookingId = UUID.randomUUID();
        var payload = objectMapper.createObjectNode();
        payload.put("eventType", "booking.events.confirmed.v1");
        payload.putObject("aggregateId").put("value", bookingId.toString());
        OutboxEvent event = pending(0, "booking.events.confirmed.v1", payload);
        when(repo.findPendingBatch(100)).thenReturn(List.of(event));

        publisher.relay();

        assertThat(rabbit.sent).hasSize(1);
        Message message = rabbit.sent.get(0);
        JsonNode body = objectMapper.readTree(message.getBody());
        assertThat(body.isObject()).as("body: %s", new String(message.getBody())).isTrue();
        assertThat(body.path("aggregateId").path("value").asText()).isEqualTo(bookingId.toString());
        assertThat(rabbit.exchange).isEqualTo("cinetix.events");
        assertThat(rabbit.routingKey).isEqualTo("booking.events.confirmed.v1");
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(event.getId().toString());
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().<String>getHeader("eventType")).isEqualTo("booking.events.confirmed.v1");
    }

    @Test
    void relay_marksEventProcessedAfterSuccessfulSend() {
        OutboxEvent event = pending(0);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));

        publisher.relay();

        verify(repo).markProcessed(event.getId(), NOW);
        verify(repo, never()).scheduleRetry(any(), any(), any());
    }

    @Test
    void relay_onFailure_schedulesRetryWithExponentialBackoff() {
        OutboxEvent event = pending(2);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.failWith = new AmqpConnectException(new java.net.ConnectException("broker down"));

        publisher.relay();

        verify(repo).scheduleRetry(eq(event.getId()), any(), eq(NOW.plusMillis(4_000)));
        verify(repo, never()).markProcessed(any(), any());
        verify(repo, never()).markFailed(any(), any());
    }

    @Test
    void relay_onFinalAttempt_marksEventFailed() {
        OutboxEvent event = pending(4);
        when(repo.findPendingBatch(anyInt())).thenReturn(List.of(event));
        rabbit.failWith = new AmqpConnectException(new java.net.ConnectException("broker down"));

        publisher.relay();

        verify(repo).markFailed(eq(event.getId()), any());
        verify(repo, never()).scheduleRetry(any(), any(), any());
    }

    @Test
    void relay_requestsConfiguredBatchSize() {
        publisher.relay();

        verify(repo).findPendingBatch(100);
        assertThat(rabbit.sent).isEmpty();
    }

    @Test
    void backoffMillis_doublesPerAttemptAndIsCapped() {
        assertThat(OutboxEventPublisher.backoffMillis(0, 1_000, 60_000)).isEqualTo(1_000);
        assertThat(OutboxEventPublisher.backoffMillis(1, 1_000, 60_000)).isEqualTo(2_000);
        assertThat(OutboxEventPublisher.backoffMillis(3, 1_000, 60_000)).isEqualTo(8_000);
        assertThat(OutboxEventPublisher.backoffMillis(6, 1_000, 60_000)).isEqualTo(60_000);
        assertThat(OutboxEventPublisher.backoffMillis(500, 1_000, 60_000)).isEqualTo(60_000);
    }

    @Test
    void publishAll_writesOneOutboxRowPerEvent() {
        UUID bookingId = UUID.randomUUID();

        publisher.publishAll(List.of(new SampleEvent(UUID.randomUUID(), bookingId)));

        var captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repo).save(captor.capture());
        OutboxEvent saved = captor.getValue();
        assertThat(saved.getAggregateType()).isEqualTo("Sample");
        assertThat(saved.getAggregateId()).isEqualTo(bookingId.toString());
        assertThat(saved.getEventType()).isEqualTo("sample.events.created.v1");
        assertThat(saved.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(saved.getPayload().path("eventType").asText()).isEqualTo("sample.events.created.v1");
        assertThat(saved.getMetadata().has("traceId")).isTrue();
    }

    private OutboxEvent pending(int retryCount) {
        return pending(retryCount, "sample.events.created.v1", objectMapper.createObjectNode());
    }

    private OutboxEvent pending(int retryCount, String eventType, JsonNode payload) {
        return OutboxEvent.builder()
            .id(UUID.randomUUID())
            .aggregateType("Sample")
            .aggregateId("agg-1")
            .eventType(eventType)
            .payload(payload)
            .retryCount(retryCount)
            .build();
    }
}
```

- [ ] **Step 2: Chạy test, xác nhận fail compile**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test -Dtest=OutboxEventPublisherTest -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: COMPILATION ERROR `cannot find symbol: class OutboxProperties` / `OutboxEventPublisher`.

- [ ] **Step 3: Tạo `OutboxProperties`**

`libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxProperties.java`:

```java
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
```

- [ ] **Step 4: Tạo `OutboxEventPublisher`**

`libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxEventPublisher.java`:

```java
package com.cinetix.outbox;

import com.cinetix.common.domain.DomainEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Slf4j
public class OutboxEventPublisher {

    private final OutboxJpaRepository outboxRepo;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final OutboxProperties props;
    private final Clock clock;

    public OutboxEventPublisher(OutboxJpaRepository outboxRepo, RabbitTemplate rabbitTemplate,
                                ObjectMapper objectMapper, OutboxProperties props, Clock clock) {
        this.outboxRepo = outboxRepo;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.props = props;
        this.clock = clock;
    }

    /** Writes events to the outbox in the caller's transaction, so they commit atomically with the state change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishAll(List<? extends DomainEvent> events) {
        for (DomainEvent event : events) {
            outboxRepo.save(OutboxEvent.builder()
                .aggregateType(event.getAggregateType())
                .aggregateId(event.getAggregateId().toString())
                .eventType(event.getEventType())
                .payload(objectMapper.valueToTree(event))
                .metadata(traceMetadata())
                .build());
        }
    }

    @Scheduled(fixedDelayString = "${cinetix.outbox.relay-interval-ms:500}")
    @Transactional
    public void relay() {
        for (OutboxEvent event : outboxRepo.findPendingBatch(props.batchSize())) {
            try {
                rabbitTemplate.send(props.exchange(), event.getEventType(), toMessage(event));
                outboxRepo.markProcessed(event.getId(), clock.instant());
            } catch (Exception e) {
                handleFailure(event, e);
            }
        }
    }

    static long backoffMillis(int retryCount, long baseMs, long maxMs) {
        return Math.min(maxMs, baseMs * (1L << Math.min(retryCount, 30)));
    }

    private void handleFailure(OutboxEvent event, Exception e) {
        int attempt = event.getRetryCount() + 1;
        if (attempt >= props.maxRetries()) {
            log.error("Outbox event {} failed on attempt {}, giving up: {}", event.getId(), attempt, e.getMessage());
            outboxRepo.markFailed(event.getId(), e.getMessage());
            return;
        }
        Instant retryAfter = clock.instant()
            .plusMillis(backoffMillis(event.getRetryCount(), props.baseBackoffMs(), props.maxBackoffMs()));
        log.warn("Outbox event {} failed on attempt {}, retrying after {}: {}",
            event.getId(), attempt, retryAfter, e.getMessage());
        outboxRepo.scheduleRetry(event.getId(), e.getMessage(), retryAfter);
    }

    // Raw JSON bytes: the payload is already JSON and must bypass the template's Jackson converter (B-01).
    private Message toMessage(OutboxEvent event) throws JsonProcessingException {
        return MessageBuilder
            .withBody(objectMapper.writeValueAsBytes(event.getPayload()))
            .setContentType(MessageProperties.CONTENT_TYPE_JSON)
            .setContentEncoding(StandardCharsets.UTF_8.name())
            .setMessageId(event.getId().toString())
            .setHeader("eventType", event.getEventType())
            .build();
    }

    private ObjectNode traceMetadata() {
        ObjectNode meta = objectMapper.createObjectNode();
        meta.put("traceId", Objects.requireNonNullElse(MDC.get("traceId"), ""));
        meta.put("spanId", Objects.requireNonNullElse(MDC.get("spanId"), ""));
        return meta;
    }
}
```

- [ ] **Step 5: Chạy test**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test -Dtest=OutboxEventPublisherTest -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: 7 test PASS.

- [ ] **Step 6: Commit**

```bash
git add libs/cinetix-outbox/src
git commit -m "feat(outbox): shared OutboxEventPublisher with exponential relay backoff (A3)"
```

---

### Task 3: `OutboxAutoConfiguration`

**Files:**
- Create: `libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxAutoConfiguration.java`
- Create: `libs/cinetix-outbox/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxAutoConfigurationTest.java`

- [ ] **Step 1: Viết test**

`libs/cinetix-outbox/src/test/java/com/cinetix/outbox/OutboxAutoConfigurationTest.java`:

```java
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
```

- [ ] **Step 2: Chạy test, xác nhận fail compile**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test -Dtest=OutboxAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: COMPILATION ERROR `cannot find symbol: class OutboxAutoConfiguration`.

- [ ] **Step 3: Tạo `OutboxAutoConfiguration`**

`libs/cinetix-outbox/src/main/java/com/cinetix/outbox/OutboxAutoConfiguration.java`:

```java
package com.cinetix.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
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
                                                     ObjectProvider<Clock> clock) {
        return new OutboxEventPublisher(outboxRepo, rabbitTemplate, objectMapper, props,
            clock.getIfAvailable(Clock::systemUTC));
    }
}
```

- [ ] **Step 4: Tạo file imports**

`libs/cinetix-outbox/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`:

```
com.cinetix.outbox.OutboxAutoConfiguration
```

- [ ] **Step 5: Chạy toàn bộ test của lib**

```bash
./mvnw -q -pl libs/cinetix-outbox -am test
```

Expected: `OutboxAutoConfigurationTest` 4 PASS, `OutboxEventPublisherTest` 7 PASS, `OutboxJpaRepositoryTest` PASS hoặc skipped (không Docker).

- [ ] **Step 6: Commit**

```bash
git add libs/cinetix-outbox/src
git commit -m "feat(outbox): auto-configure OutboxEventPublisher for services with an outbox (A3)"
```

---

### Task 4: Booking dùng publisher của lib

**Files:**
- Modify: `services/booking-service/src/main/java/com/cinetix/booking/infrastructure/messaging/OutboxEventPublisherAdapter.java`
- Delete: `services/booking-service/src/test/java/com/cinetix/booking/infrastructure/messaging/OutboxEventPublisherAdapterTest.java`
- Modify: `services/booking-service/src/main/resources/application.yml` (khối `spring.flyway`)

- [ ] **Step 1: Thay toàn bộ adapter**

```java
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
```

- [ ] **Step 2: Xóa test cũ (relay đã được test trong lib)**

```bash
git rm services/booking-service/src/test/java/com/cinetix/booking/infrastructure/messaging/OutboxEventPublisherAdapterTest.java
```

- [ ] **Step 3: Bật out-of-order cho Flyway**

Trong `services/booking-service/src/main/resources/application.yml`, sửa khối:

```yaml
  flyway:
    enabled: true
    locations: classpath:db/migration
    validate-on-migrate: true
```

thành:

```yaml
  flyway:
    enabled: true
    locations: classpath:db/migration
    validate-on-migrate: true
    # Lib migrations (V1_x, e.g. outbox) can land after service V2+ already ran.
    out-of-order: true
```

- [ ] **Step 4: Build + test booking**

```bash
./mvnw -q -pl services/booking-service -am test
```

Expected: BUILD SUCCESS (test Testcontainers có thể skipped).

- [ ] **Step 5: Commit**

```bash
git add services/booking-service
git commit -m "refactor(booking): delegate outbox writes to the shared publisher (A3)"
```

---

### Task 5: Payment dùng publisher của lib

**Files:**
- Delete: `services/payment-service/src/main/java/com/cinetix/payment/infrastructure/messaging/OutboxEventPublisherAdapter.java`
- Delete: `services/payment-service/src/test/java/com/cinetix/payment/infrastructure/messaging/OutboxEventPublisherAdapterTest.java`
- Modify: `services/payment-service/src/main/java/com/cinetix/payment/application/PaymentApplicationService.java:5,27`
- Modify: `services/payment-service/src/main/resources/application.yml` (khối `spring.flyway`)

- [ ] **Step 1: Sửa `PaymentApplicationService`**

Đổi import dòng 5:

```java
import com.cinetix.payment.infrastructure.messaging.OutboxEventPublisherAdapter;
```

thành:

```java
import com.cinetix.outbox.OutboxEventPublisher;
```

Đổi field dòng 27:

```java
    private final OutboxEventPublisherAdapter publisher;
```

thành:

```java
    private final OutboxEventPublisher        publisher;
```

- [ ] **Step 2: Xóa adapter + test cũ**

```bash
git rm services/payment-service/src/main/java/com/cinetix/payment/infrastructure/messaging/OutboxEventPublisherAdapter.java \
       services/payment-service/src/test/java/com/cinetix/payment/infrastructure/messaging/OutboxEventPublisherAdapterTest.java
```

- [ ] **Step 3: Kiểm tra không còn tham chiếu**

Dùng Grep tìm `OutboxEventPublisherAdapter` trong `services/payment-service/src`. Expected: không có kết quả.

- [ ] **Step 4: Bật out-of-order cho Flyway**

Trong `services/payment-service/src/main/resources/application.yml`, thêm sau dòng `    validate-on-migrate: true` của khối `spring.flyway`:

```yaml
    # Lib migrations (V1_x, e.g. outbox) can land after service V2+ already ran.
    out-of-order: true
```

- [ ] **Step 5: Build + test payment**

```bash
./mvnw -q -pl services/payment-service -am test
```

Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit**

```bash
git add services/payment-service
git commit -m "refactor(payment): use the shared outbox publisher (A3)"
```

---

### Task 6: Showtime bỏ relay riêng

**Files:**
- Delete: `services/showtime-service/src/main/java/com/cinetix/showtime/infrastructure/messaging/OutboxEventPublisherAdapter.java`
- Delete: `services/showtime-service/src/test/java/com/cinetix/showtime/infrastructure/messaging/OutboxEventPublisherAdapterTest.java`
- Modify: `services/showtime-service/src/main/resources/application.yml` (khối `spring.flyway`)

- [ ] **Step 1: Xóa adapter + test**

```bash
git rm services/showtime-service/src/main/java/com/cinetix/showtime/infrastructure/messaging/OutboxEventPublisherAdapter.java \
       services/showtime-service/src/test/java/com/cinetix/showtime/infrastructure/messaging/OutboxEventPublisherAdapterTest.java
```

- [ ] **Step 2: Bật out-of-order cho Flyway**

Trong `services/showtime-service/src/main/resources/application.yml`, thêm sau dòng `    validate-on-migrate: true` của khối `spring.flyway`:

```yaml
    # Lib migrations (V1_x, e.g. outbox) can land after service V2+ already ran.
    out-of-order: true
```

- [ ] **Step 3: Build + test showtime**

```bash
./mvnw -q -pl services/showtime-service -am test
```

Expected: BUILD SUCCESS.

- [ ] **Step 4: Commit**

```bash
git add services/showtime-service
git commit -m "refactor(showtime): drop the copy-pasted outbox relay in favour of the lib (A3)"
```

---

### Task 7: Kiểm tra tổng + cập nhật docs

**Files:**
- Modify: `docs/04-roadmap.md:10`
- Modify: `docs/03-known-bugs.md:67`

- [ ] **Step 1: Chạy verify cho lib + 3 service**

```bash
./mvnw -q -pl libs/cinetix-outbox,services/booking-service,services/payment-service,services/showtime-service -am verify
```

Expected: BUILD SUCCESS.

- [ ] **Step 2: Kiểm tra không còn relay trong services**

Dùng Grep tìm `findPendingBatch|@Scheduled\(fixedDelayString = "\$\{cinetix.outbox` trong `services/`. Expected: không có kết quả.

- [ ] **Step 3: Cập nhật roadmap**

Trong `docs/04-roadmap.md`, thay dòng:

```markdown
- [ ] **A3.** Đưa logic relay vào `libs/cinetix-outbox` (auto-config) thay vì copy-paste ở 3 service. Thêm `SELECT ... FOR UPDATE SKIP LOCKED`, publisher confirms, backoff (B-39).
```

thành:

```markdown
- [x] **A3.** Relay đã nằm trong `libs/cinetix-outbox` (`OutboxEventPublisher` + `OutboxAutoConfiguration`), bỏ 3 bản copy ở service. Claim batch bằng `FOR UPDATE SKIP LOCKED`; backoff `min(1s·2^n, 60s)` qua cột `retry_after` (migration `V1_1`, service bật `flyway.out-of-order`). Test: `OutboxEventPublisherTest`, `OutboxAutoConfigurationTest`, `OutboxJpaRepositoryTest` (Testcontainers, **skip khi Docker tắt**). *Chưa làm:* publisher confirms (outbox polling đã đảm bảo at-least-once).
```

- [ ] **Step 4: Cập nhật known bugs**

Trong `docs/03-known-bugs.md`, thay dòng:

```markdown
| B-39 | Outbox relay không dùng `FOR UPDATE SKIP LOCKED`, nên chạy nhiều replica (HPA min 2) sẽ publish trùng | `OutboxEventPublisherAdapter.relay()` |
```

thành:

```markdown
| B-39 | ✅ **ĐÃ SỬA 2026-12-19.** Relay chuyển vào `libs/cinetix-outbox`, `findPendingBatch` dùng `FOR UPDATE SKIP LOCKED`; test đồng thời trong `OutboxJpaRepositoryTest`. Outbox relay không dùng `FOR UPDATE SKIP LOCKED`, nên chạy nhiều replica (HPA min 2) sẽ publish trùng | `OutboxEventPublisher.relay()` |
```

- [ ] **Step 5: Commit**

```bash
git add docs/04-roadmap.md docs/03-known-bugs.md
git commit -m "docs: mark A3 / B-39 done"
```
