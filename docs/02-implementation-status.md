# 02: Trạng thái triển khai

Chú thích: ✅ xong · 🟡 có một phần hoặc có lỗi · 🔲 có khung (scaffold), chưa dùng được · ❌ chưa có

## 1. Theo service

| Service | Mức | Đã có | Thiếu hoặc hỏng |
|---|---|---|---|
| **booking** | 🟡 ~70% | Hexagonal, aggregate + state machine, saga orchestrator, outbox, Resilience4j, expiry job, REST create/get/my/cancel | CQRS (read model không dùng), idempotent consumer, saga recovery từ `saga_states`, `redeemVoucher`, hủy payment khi user cancel, gRPC server 9082, server tự tính giá |
| **showtime** | 🟡 ~65% | REST list/detail/seats/create/open-for-sale, gRPC 5 rpc, Redis hold, STOMP broadcast, `@Version` trên showtime | Hold atomic (Lua), guard khi confirm, gộp trạng thái Redis vào API `GET /seats`, broadcast khi hold hết hạn, publish event qua outbox (relay đã chạy nhưng chưa ai gọi `publishAll`) |
| **payment** | 🟡 ~60% | gRPC 4 rpc, idempotency key + unique constraint, outbox, webhook confirm/fail | PSP thật hoặc trang mock thanh toán, xác thực chữ ký webhook, guard trạng thái `fail()`, trạng thái REFUNDED + `PaymentRefundedEvent` |
| **promotion** | 🟡 ~45% | gRPC Validate/Redeem/Void/ListActive, REST tạo promotion/voucher | `POST /promotions/validate` (frontend đang gọi endpoint này), `@Version`/guard khi redeem, check `cinemaId`/`movieId`, publish event |
| **ticket** | 🟡 ~50% | Consumer, QR ZXing (Base64), REST my / by-booking / validate | Metadata thật (enrich qua gRPC hoặc lấy từ event), idempotency + UNIQUE(booking, seat), ownership check, role staff, QR có chữ ký |
| **notification** | 🟡 ~35% | Consumer + gửi email plain text, `notification_log` | Template Thymeleaf, bind `payment.events.#`, retry/DLQ (hiện đang nuốt lỗi), REST endpoint |
| **chat** | 🟡 ~40% | REST conversations, STOMP endpoint, persistence | Route gateway, port compose, auth cho STOMP, DTO (đang trả entity lazy), role agent/support, UI |
| **identity** | 🟡 ~50% | `GET/PUT /users/me`, tạo profile lazily | Chống race khi tạo lần đầu, sync profile khi Keycloak cập nhật, `GET /users/{id}` đang lộ PII |
| **movie** | 🟡 ~60% | CRUD + search + phân trang | `@Cacheable` (README nói có cache), search dùng `LIKE` trong khi đã tạo index GIN tsvector, DTO |
| **cinema** | 🟡 ~55% | Cinemas, screens, combos | DTO (đang trả entity có collection LAZY, nguy cơ `LazyInitializationException`) |
| **api-gateway** | 🟡 ~50% | Routes, rate limiter Redis, CORS | Validate JWT, rate limit theo user, xóa code LeetCode thừa trong `ApiGatewayApplication.java:15-33` |
| **frontend** | 🟡 ~65% | Luồng duyệt phim → chọn ghế → checkout → confirmation, my bookings/tickets/profile | Trang thanh toán (mock), admin UI, chat UI, persist booking state, test, ESLint config, refetch ghế sau khi reconnect WS |

## 2. Spec (`txt`) so với code

| Hạng mục trong spec | Trạng thái | Ghi chú |
|---|---|---|
| Maven multi-module monorepo | ✅ | |
| DDD tactical (Aggregate/VO/Event/Repo) | 🟡 | Chỉ booking làm thật. Các service khác là entity anemic |
| Spring Modulith | ❌ | Chỉ có dependency trong booking pom |
| gRPC nội bộ | ✅ | booking → showtime/payment/promotion |
| REST qua Spring Cloud Gateway | 🟡 | Có route, chưa có JWT |
| RabbitMQ topic exchange | 🟡 | Có, nhưng payload double-encode và DLQ chưa bind |
| WebSocket STOMP/SockJS | 🟡 | Seat map chạy được; chat chưa nối route |
| PostgreSQL database-per-service + Flyway | ✅ | Chung 1 instance, DB riêng |
| Redis cache + lock + TTL hold | 🟡 | Hold có; cache không dùng; "distributed lock" thực chất chỉ là SET NX |
| Saga orchestration + compensation | 🟡 | Luồng có, nhưng compensation refund/void đang hỏng; chưa có recovery |
| Booking state machine | ✅ | Tự viết (`BookingStatus.TRANSITIONS`) |
| Outbox bằng **Debezium CDC** | ❌, thay bằng polling | Polling relay `@Scheduled 500ms`, không có `SKIP LOCKED` |
| Idempotency phía consumer | ❌ | Có bảng `processed_events` nhưng không dùng |
| CQRS nhẹ ở booking | ❌ | Có bảng `booking_read_model` nhưng không dùng |
| Keycloak OIDC + JWT RS256 + Resource Server | 🟡 | Có; role mapping và realm export thiếu |
| mTLS / Istio | ❌ | |
| OpenTelemetry + Tempo + Loki | ❌ | Log pattern có `%X{traceId}` nhưng không có tracing nên luôn rỗng |
| Prometheus + Micrometer + Grafana | 🟡 | Có scrape; Grafana chưa provision datasource hay dashboard |
| Docker multi-stage + compose | ✅ | Seed SQL phải chạy tay |
| Helm chart từng service | 🟡 | Chart generic có lỗi templating; chưa có Ingress hay chart cho infra |
| NGINX Ingress + cert-manager | ❌ | |
| GitHub Actions CI (build/test/Sonar/Trivy/GHCR) | 🔲 | Có file nhưng một phần hỏng; Trivy không chặn build; không có Sonar |
| ArgoCD GitOps | 🔲 | Repo URL placeholder |
| Semver + conventional commits | 🟡 | `release.yml` theo tag; commit message hiện là `"5th"`, `"4th"` |
| JUnit5 / Mockito / AssertJ | ❌ | **0 test** |
| Testcontainers | ❌ | Chỉ khai báo dependency |
| Pact / Spring Cloud Contract | ❌ | |
| k6 / Gatling | ❌ | |

## 3. README nói có nhưng code chưa có

Cần sửa README hoặc làm cho đủ, để tránh bị interviewer bắt lỗi:
- "CQRS (Booking Service)": chưa có.
- "API Gateway: JWT Validation": chưa có.
- "Movie Redis Cache": có cấu hình CacheManager nhưng không chỗ nào dùng.
- "Distributed Lock (Redis)": chỉ là `SET NX` từng key.
- "Circuit Breaker + Retry": Retry không bao giờ chạy vì fallback của Circuit Breaker nuốt mất exception.
- "SeatsHeld/Released events": class có tồn tại nhưng không được publish.
- "PSP Secret" cho webhook: không có.
- "Kubernetes + Helm + ArgoCD + NGINX Ingress": mới ở mức scaffold, chưa có Ingress.
- Bảng port: chat ghi 8099, nhưng app chạy 8090.
- Token "lưu trong memory, auto-refresh mỗi 30s": đúng; nhưng xử lý khi refresh thất bại thì không nhất quán.
