# 01 — Kiến trúc thực tế (as-built)

> Mô tả theo **code hiện tại**, không theo README. Chỗ nào khác README đều được đánh dấu ⚠️.

## 1. Module

```
cinema/
├── pom.xml                      # parent: Spring Boot 3.3.4, Spring Cloud 2023.0.3, gRPC 1.65.1, protobuf 3.25.3
├── proto/{showtime,payment,promotion}/v1/*.proto
├── libs/
│   ├── cinetix-common           # AggregateRoot, DomainEvent, Money, BusinessException, ApiResponse, PagedResponse, GlobalExceptionHandler (⚠️ không được scan, thực tế không chạy)
│   ├── cinetix-security         # JwtSecurityConfig (auto-config) + CurrentUserResolver
│   ├── cinetix-outbox           # OutboxEvent entity + repo + migration V001 (⚠️ phần relay bị copy vào từng service)
│   └── cinetix-grpc-stubs       # chỉ có pom, generate stub từ ../../proto
├── services/ (11)
├── frontend/                    # Vue 3 + TS + Vite + Pinia + Tailwind
└── infrastructure/{docker, helm, argocd}
```

## 2. Service, port, phụ thuộc

| Service | REST | gRPC server | DB (Flyway tables) | Redis | RabbitMQ | Kiến trúc nội bộ |
|---|---|---|---|---|---|---|
| api-gateway | 8080 | — | — | rate-limit (50/s, burst 100, key theo IP) | — | Spring Cloud Gateway, ⚠️ không check JWT |
| identity | 8081 | — | `user_profiles` | — | — | controller → JPA, tạo profile lazily từ JWT |
| booking | 8082 | ⚠️ khai báo 9082 nhưng chưa có impl | `bookings`, `booking_items`, `saga_states`, `booking_read_model`(không dùng), `processed_events`(không dùng), `outbox_events` | RedisTemplate (không dùng) | publish qua outbox; consume `booking-svc.payment.events` | **Hexagonal + DDD** |
| showtime | 8083 | 9083: GetShowtime, HoldSeats, ReleaseSeats, ConfirmSeats, ForceReleaseByBooking | `showtimes`(@Version), `seat_status`(UNIQUE showtime+seat), `outbox_events` | seat hold | relay có, nhưng ⚠️ không publish event nào | folder kiểu hexagonal, nhưng gọi thẳng repo |
| movie | 8084 | — | `movies`, `movie_genres`, `movie_formats` | ⚠️ CacheManager có nhưng không dùng `@Cacheable` | — | controller → JPA |
| cinema | 8085 | — | `cinemas`, `screens`, `seats`, `combos` | — | — | controller → JPA, trả entity trực tiếp |
| payment | 8086 | 9086: Initiate, Refund, GetStatus, Cancel | `payments`(@Version, unique idempotency_key), `refunds`, `outbox_events` | — | publish qua outbox | layered (service → JPA) |
| ticket | 8087 | — | `tickets` | — | consume `ticket-svc.booking.events` (`booking.events.#`) | layered |
| promotion | 8088 | 9088: Validate, Redeem, Void, ListActive | `promotions`, `vouchers` | — | — | CRUD anemic |
| notification | 8089 | — | `notification_log` | — | consume `notification-svc.events` (⚠️ chỉ bind `booking.events.#`) | layered, ⚠️ không có REST dù gateway có route |
| chat | 8090 (⚠️ compose map 8099) | — | `conversations`, `chat_messages` | ⚠️ khai báo nhưng không dùng | — | REST + STOMP simple broker |

Infra (docker-compose): PostgreSQL 16 (1 instance, `init-scripts/create-databases.sh` tạo 10 DB service + `keycloak_db`), Redis 7, RabbitMQ 3.13 (+ management), Keycloak 25 (`start-dev`), Prometheus, Grafana.

## 3. Giao tiếp

```mermaid
graph LR
  FE[Vue SPA :3000<br/>nginx] -->|/api /ws| GW[Gateway :8080]
  FE -->|PKCE| KC[Keycloak :8180]
  GW --> ID[identity] & MV[movie] & CI[cinema] & ST[showtime] & BK[booking] & PY[payment] & PR[promotion] & TK[ticket] & CH[chat]
  BK -- gRPC --> ST
  BK -- gRPC --> PY
  BK -- gRPC --> PR
  BK -- outbox→ booking.events.* --> MQ[(RabbitMQ<br/>cinetix.events)]
  PY -- outbox→ payment.events.* --> MQ
  MQ -- payment.events.# --> BK
  MQ -- booking.events.# --> TK
  MQ -- booking.events.# --> NT[notification]
  ST -- STOMP /topic/showtime/{id}/seats --> FE
  ST -- SET NX EX --> R[(Redis)]
```

- **Sync:** chỉ booking đóng vai gRPC client. Các service khác không gọi nhau.
- **Async:** exchange topic `cinetix.events`, routing key = `eventType`, ví dụ `payment.events.completed.v1`, `booking.events.confirmed.v1`. Có khai báo DLX `cinetix.dlx` ⚠️ nhưng chưa bind DLQ.
- **WebSocket:** showtime và chat đều dùng `enableSimpleBroker` (in-memory), nên ⚠️ không scale được qua nhiều replica.
  - Gateway route `/ws/showtime/**` dùng `StripPrefix=2`, frontend gọi `SockJS('/ws/showtime/ws')`.
  - ⚠️ Route `/ws/chat/**` dùng `StripPrefix=0`, nên không khớp endpoint `/ws` của chat.

## 4. Luồng booking (đúng như code)

```mermaid
sequenceDiagram
  participant FE
  participant BK as booking (orchestrator)
  participant ST as showtime
  participant PR as promotion
  participant PY as payment
  participant MQ as RabbitMQ
  FE->>BK: POST /api/v1/bookings {showtimeId, seats[] (kèm price!), combos, voucher}
  Note over BK: 1 DB transaction (noRollbackFor=BusinessException)<br/>Booking.initiate → outbox → saga_states
  BK->>ST: gRPC HoldSeats(ttl 600s)  [CB + Retry]
  ST->>ST: check DB AVAILABLE → Redis GET pre-check → SET NX từng ghế (bù trừ nếu fail) → reverse index → broadcast HELD
  alt có voucher
    BK->>PR: ValidateVoucher (⚠️ không bao giờ gọi Redeem)
  end
  BK->>PY: InitiatePayment(idempotencyKey = bookingId-pay) → paymentUrl giả lập
  BK-->>FE: 202 {bookingId, paymentUrl}, status PAYMENT_PENDING
  Note over FE: Không có trang thanh toán. Confirmation page poll 3s
  PY->>PY: POST /payments/{id}/confirm (webhook giả, chỉ cần JWT bất kỳ)
  PY->>MQ: outbox → payment.events.completed.v1  (⚠️ payload bị double-encode)
  MQ->>BK: PaymentEventConsumer → onPaymentConfirmed
  BK->>ST: ConfirmSeats → DEL Redis → UPDATE seat_status=BOOKED (⚠️ không guard) → broadcast BOOKED
  BK->>MQ: booking.events.confirmed.v1
  MQ->>+TK: tạo ticket + QR (⚠️ metadata placeholder)
  MQ->>NT: email plain text
```

**Compensation:**
- Voucher invalid: release seats.
- Initiate payment fail: void voucher, rồi release seats.
- Payment failed event: void voucher, release seats, cancel.
- Confirm seats fail: refund. ⚠️ Adapter refund thiếu field nên refund luôn fail.

**Timeout:** `BookingExpiryJob` chạy mỗi 60s, chỉ lấy booking `PAYMENT_PENDING` đã hết hạn (⚠️ sót `SEATS_HELD`/`VOUCHER_APPLIED`).

**State machine** (`BookingStatus.TRANSITIONS`): INITIATED → SEATS_HELD → (VOUCHER_APPLIED) → PAYMENT_PENDING → CONFIRMING → CONFIRMED. Các nhánh lỗi: FAILED / COMPENSATING → CANCELLED.

## 5. Seat hold (showtime)

- Key Redis: `cinetix:seat:{showtimeId}:{seatId}` = bookingId, TTL 600s.
- Reverse index: `cinetix:booking:{bookingId}:seats:{showtimeId}` (SET), TTL bằng TTL hold cộng 60s.
- Trạng thái `HELD` **chỉ tồn tại trong Redis và payload WebSocket**; DB chỉ có AVAILABLE / BOOKED / UNAVAILABLE. ⚠️ `GET /showtimes/{id}/seats` chỉ đọc DB, nên ghế đang được hold vẫn hiện AVAILABLE với client mới vào trang.
- Hiện tại thứ duy nhất ngăn double-booking là `SET NX`. Không có Lua, không có MULTI, `seat_status` không có `@Version`.

## 6. Security (thực tế)

- Frontend: keycloak-js, `check-sso`, PKCE S256. Refresh bằng `setInterval` 30s. Axios interceptor gắn Bearer token.
- Gateway: `anyExchange().permitAll()`, chỉ chuyển tiếp header.
- Service: `cinetix-security`, resource server lấy key qua `jwk-set-uri`.
  - **Mọi GET đều `permitAll`**, còn lại cần authenticated.
  - Role đọc từ claim `roles` (top-level), trong khi Keycloak mặc định để ở `realm_access.roles`, nên cần custom mapper. Repo không có realm export.
- gRPC: không auth. STOMP: không auth.

## 7. Deploy

- **Dockerfile:**
  - Multi-stage, chạy `dependency:go-offline` để cache layer, extract layered jar, runtime JRE alpine, chạy bằng user non-root, `MaxRAMPercentage=75`.
  - ⚠️ ENTRYPOINT dạng exec chứa `${SPRING_PROFILES_ACTIVE:docker}`, biến này không được expand.
  - Mọi Dockerfile copy cả 15 pom.
- **Helm:**
  - Một chart generic `infrastructure/helm/microservice` + 11 file values. Có HPA (min 2), PDB, readOnlyRootFilesystem, drop ALL capabilities.
  - Chưa có Ingress / TLS / NetworkPolicy, chưa có chart cho infra.
- **ArgoCD:** ApplicationSet dùng list generator, auto prune + selfHeal, `ignoreDifferences /spec/replicas`. ⚠️ `repoURL` vẫn là placeholder.
- **CI** (`.github/workflows`):
  - `ci.yml`: build, test, Trivy, build image. ⚠️ Job frontend trỏ sai path Dockerfile; profile `integration-test` chưa tồn tại.
  - `release.yml`: tag → GHCR → bump chart → GitHub Release.
  - Có thêm 2 workflow Claude (review / PR assistant).
