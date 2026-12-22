# A3: Đưa outbox relay vào `libs/cinetix-outbox` (SKIP LOCKED + backoff)

Roadmap: `docs/04-roadmap.md` mục A3. Bug: B-39.

## Vấn đề

- `booking-service`, `payment-service`, `showtime-service` mỗi nơi có một bản `OutboxEventPublisherAdapter` gần như giống hệt nhau (`publishAll` + `relay`).
- `findPendingBatch` là JPQL thường, không khóa dòng. Chạy nhiều replica thì các pod lấy trùng batch và gửi trùng message.
- Retry không có backoff: event lỗi bị gửi lại sau mỗi 500 ms cho tới khi hết 5 lần, nên lỗi broker ngắn (vài giây) cũng đủ làm event sang FAILED.

## Ngoài phạm vi

- Publisher confirms. Outbox + polling đã đảm bảo at-least-once; confirms để sau.
- Gộp `@EntityScan` / `@EnableJpaRepositories` vào auto-config. Service vẫn tự khai báo package `com.cinetix.outbox` như hiện tại.
- Job dọn các dòng PROCESSED cũ.

## Thiết kế

### Schema

Migration mới trong lib: `V1_1__outbox_retry_after.sql`.

```sql
ALTER TABLE outbox_events ADD COLUMN retry_after TIMESTAMPTZ;

DROP INDEX IF EXISTS idx_outbox_status_created;
CREATE INDEX idx_outbox_relay ON outbox_events (created_at)
    WHERE status = 'PENDING';
```

**Đặt version:** migration của lib nằm chung `classpath:db/migration` với service, mà service đã dùng V2, V3. Tên `V002__` sẽ bị Flyway đọc thành version 2 và trùng với `V2__create_*_schema.sql`. Quy ước: lib dùng dải `V1_x`, service dùng từ `V2` trở lên. DB đã chạy V2/V3 trước đó sẽ thấy V1.1 là migration "out of order", nên 3 service bật `spring.flyway.out-of-order: true`.

### Repository (`OutboxJpaRepository`)

`findPendingBatch` chuyển sang native query:

```sql
SELECT * FROM outbox_events
WHERE status = 'PENDING'
  AND (retry_after IS NULL OR retry_after <= NOW())
ORDER BY created_at
LIMIT :limit
FOR UPDATE SKIP LOCKED
```

Thay `incrementRetry` bằng:

```java
@Modifying
@Query("UPDATE OutboxEvent o SET o.retryCount = o.retryCount + 1, o.errorMessage = :error, o.retryAfter = :retryAfter WHERE o.id = :id")
void scheduleRetry(UUID id, String error, Instant retryAfter);
```

`markProcessed`, `markFailed` giữ nguyên. Xóa các method domain `incrementRetry`/`markFailed`/`markProcessed` trên entity nếu không còn ai dùng.

### Entity (`OutboxEvent`)

Thêm `@Column(name = "retry_after") private Instant retryAfter;`. Cập nhật `@Index` cho khớp với index mới.

### Cấu hình (`OutboxProperties`)

```java
@ConfigurationProperties(prefix = "cinetix.outbox")
public record OutboxProperties(
    @DefaultValue("cinetix.events") String exchange,
    @DefaultValue("100")   int  batchSize,
    @DefaultValue("5")     int  maxRetries,
    @DefaultValue("1000")  long baseBackoffMs,
    @DefaultValue("60000") long maxBackoffMs) {}
```

Chu kỳ poll vẫn đọc trực tiếp `${cinetix.outbox.relay-interval-ms:500}` trong `@Scheduled`, giữ nguyên key đang dùng.

### `OutboxEventPublisher` (lib)

- `publishAll(List<DomainEvent>)`: `@Transactional(propagation = MANDATORY)`, logic như hiện tại. Metadata gồm `traceId` và `spanId` lấy từ MDC (hợp nhất bản booking).
- `relay()`: `@Scheduled` + `@Transactional`.
  1. `findPendingBatch(batchSize)`: lấy và khóa batch, pod khác bỏ qua các dòng này.
  2. Mỗi event: build message raw JSON bytes (giữ fix B-01), `rabbitTemplate.send(exchange, eventType, message)`, rồi `markProcessed`.
  3. Lỗi: nếu `retryCount + 1 >= maxRetries` thì `markFailed`; ngược lại `scheduleRetry(id, error, now + backoff(retryCount))`.
- `backoff(n) = min(baseBackoffMs * 2^n, maxBackoffMs)`, tách thành method static thuần để test. Mặc định: 1s, 2s, 4s, 8s rồi FAILED.
- Dùng `Clock` inject vào để test được thời gian.

### `OutboxAutoConfiguration` (lib)

```java
@AutoConfiguration
@ConditionalOnClass(RabbitTemplate.class)
@ConditionalOnBean(OutboxJpaRepository.class)
@EnableConfigurationProperties(OutboxProperties.class)
@EnableScheduling
public class OutboxAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    OutboxEventPublisher outboxEventPublisher(...) { ... }
}
```

Đăng ký trong `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. `@ConditionalOnBean(OutboxJpaRepository)` để service nào không scan package outbox thì auto-config tự tắt. Auto-config phải chạy sau `JpaRepositoriesAutoConfiguration` / `RabbitAutoConfiguration` (`after = ...`).

### Thay đổi ở service

| Service | Thay đổi |
|---|---|
| booking | `OutboxEventPublisherAdapter` chỉ còn implement `EventPublisherPort` và delegate sang `OutboxEventPublisher.publishAll`. Xóa relay. |
| payment | Xóa `OutboxEventPublisherAdapter`. `PaymentApplicationService` inject `OutboxEventPublisher`. |
| showtime | Xóa `OutboxEventPublisherAdapter` (không ai gọi `publishAll`, chỉ cần relay từ lib). |
| cả 3 | `spring.flyway.out-of-order: true`. Giữ `@EnableScheduling` vì booking/showtime có job riêng; trùng với auto-config là vô hại. |

## Test

Trong lib (`libs/cinetix-outbox/src/test`):

- `OutboxEventPublisherTest` (unit, Mockito):
  - Relay gửi body là JSON object, đúng exchange/routing key/messageId (chuyển test hồi quy B-01 từ 3 service về đây).
  - Gửi thành công thì `markProcessed`.
  - Gửi lỗi, chưa hết lượt thì `scheduleRetry` với `retryAfter = now + backoff`.
  - Gửi lỗi ở lượt cuối thì `markFailed`, không gọi `scheduleRetry`.
  - `backoff`: tăng gấp đôi, bị chặn ở `maxBackoffMs`.
- `OutboxJpaRepositoryIT` (Testcontainers Postgres, tự skip khi không có Docker, giống `ProcessedEventStoreTest`):
  - Hai transaction đồng thời gọi `findPendingBatch` nhận hai tập event không giao nhau.
  - Event có `retry_after` trong tương lai không được lấy; đến hạn thì được lấy.
- Xóa 3 file `OutboxEventPublisherAdapterTest` ở service.

## Tiêu chí hoàn thành

- `./mvnw -pl libs/cinetix-outbox,services/booking-service,services/payment-service,services/showtime-service -am verify` xanh (test Testcontainers được phép skip khi tắt Docker).
- Không còn code relay trong `services/`.
- Cập nhật `docs/04-roadmap.md` (A3) và `docs/03-known-bugs.md` (B-39).
