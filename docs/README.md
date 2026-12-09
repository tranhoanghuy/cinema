# CineTix: ghi chú rà soát project

> Rà soát ngày **2026-12-09** bằng cách **đọc code tĩnh** toàn bộ repo, chưa build hay chạy thử.
> Mục đích: biết project **thực sự** đã làm tới đâu, so với `README.md` (bản thiết kế mục tiêu) và `txt` (spec gốc), để hoàn thiện tiếp và **ôn phỏng vấn Senior Backend / Fullstack**.

## Mục lục

| File | Nội dung |
|---|---|
| [01-architecture-actual.md](01-architecture-actual.md) | Kiến trúc **thực tế**: service, port, giao tiếp, luồng booking đúng như code đang chạy |
| [02-implementation-status.md](02-implementation-status.md) | Trạng thái từng service, bảng so sánh với spec (`txt`), README nói gì mà code chưa có |
| [03-known-bugs.md](03-known-bugs.md) | Danh sách bug gom từ các lần rà soát, xếp theo mức độ, có `file:line` |
| [04-roadmap.md](04-roadmap.md) | Kế hoạch hoàn thiện, ưu tiên theo **giá trị khi đi phỏng vấn** |
| [05-interview-prep.md](05-interview-prep.md) | Talking points, câu hỏi interviewer sẽ đào, cách trả lời trung thực về điểm yếu |

Tài liệu liên quan có sẵn trong repo:
- `../README.md`: thiết kế mục tiêu, có diagram mermaid. **Lưu ý: README mô tả nhiều thứ code chưa có** (xem 02).
- `../PROJECT_REVIEW.md`: review bảo mật và bug ngày 2026-06-30 (C-1…L-6). File 03 có tham chiếu lại.
- `../txt`: prompt/spec gốc (8 phase).

---

## TL;DR: project đang ở đâu

**Ước lượng mức hoàn thành so với spec: khoảng 45–55%.** Phần khung (skeleton) rộng; độ sâu, độ đúng đắn và test còn mỏng.

### Đã có (điểm mạnh khi kể)
- Maven multi-module monorepo: **11 service + 4 lib + proto**. Java 21, Spring Boot 3.3.4, Spring Cloud 2023.0.3.
- **booking-service** là phần đầu tư nhất:
  - hexagonal (domain / application / adapter / infrastructure, có port inbound và outbound)
  - aggregate `Booking` với state machine trong `BookingStatus`
  - value object dạng record
  - domain event
- **Saga orchestration**: hold seats, rồi validate voucher, rồi initiate payment qua gRPC. Callback async qua RabbitMQ. Compensation cho từng bước. Có expiry job.
- **Transactional Outbox (polling relay)** ở booking, payment, showtime: ghi outbox cùng transaction, relay chạy mỗi 500ms, retry 5 lần.
- **gRPC** giữa booking với showtime / payment / promotion, có idempotency key ở payment.
- **Resilience4j**: Circuit Breaker + Retry + fallback trả về sealed result type.
- **Redis seat hold**: `SET NX EX` + TTL 600s + reverse index. Broadcast trạng thái ghế real-time bằng **STOMP/SockJS**.
- `@Version` (optimistic lock) trên `Booking`, `Payment`, `Showtime`.
- Keycloak OIDC + JWT RS256, resource server dùng chung qua lib `cinetix-security` (auto-configuration).
- Docker: Dockerfile multi-stage + layered jar + JRE alpine + non-root. docker-compose đầy đủ infra.
- Helm generic chart (HPA, PDB, securityContext hardening), ArgoCD ApplicationSet, GitHub Actions CI/release (dạng scaffold).
- Frontend Vue 3 + TS + Pinia: flow duyệt phim, chọn ghế real-time, checkout, confirmation (poll), my bookings / tickets / profile.

### Chưa có / hỏng (phải biết trước khi interviewer hỏi)
- **0 test** trong toàn repo, cả backend lẫn frontend. Testcontainers mới khai báo trong pom.
- ~~Event bus hỏng âm thầm do payload outbox bị JSON-encode hai lần (B-01)~~. **Đã sửa 2026-12-09**, có test hồi quy.

## Build và test local

- Trên PATH của máy đang là **Java 7**. Phải trỏ sang JDK 21 trước khi build:
  `export JAVA_HOME=~/.jdks/corretto-21.0.11 PATH=$JAVA_HOME/bin:$PATH`
- Chạy test **trong reactor** từ root: `./mvnw test` hoặc `./mvnw -pl services/booking-service -am test`. Build riêng một module sau khi `install` sẽ lỗi `${revision}` vì parent pom chưa có `flatten-maven-plugin`.
- **Gateway không validate JWT** (`permitAll`). `cinetix-security` cho **mọi GET là public**, gây NPE và lộ dữ liệu.
- Double-booking vẫn có thể xảy ra: `confirmSeats` không kiểm tra ai đang giữ ghế, UPDATE không có điều kiện trạng thái.
- **CQRS chỉ có trên giấy**: bảng `booking_read_model` có nhưng không dùng. Bảng `processed_events` (idempotency) cũng có nhưng không dùng.
- DLQ chưa được bind vào DLX, nên message bị nack là mất luôn.
- Giá ghế và combo do **client gửi lên**.
- Ticket và notification dùng metadata placeholder ("Movie", "N/A", `Instant.now()`).
- Chưa có: Debezium, Spring Modulith, OpenTelemetry/Tempo/Loki, Pact, k6, Istio, Ingress/TLS, Keycloak realm export, admin UI, chat UI.

### Ưu tiên tiếp theo (chi tiết ở 04)
1. Sửa event bus (B-01), DLQ binding, consumer idempotency. Thêm **integration test có Testcontainers** cho cả luồng saga.
2. Sửa concurrency ghế: Lua script cho hold; `UPDATE ... WHERE status='AVAILABLE'` cộng kiểm tra số dòng bị ảnh hưởng.
3. Security: JWT ở gateway, bỏ "mọi GET public", kiểm tra ownership, bảo vệ webhook payment.
4. Server tự tính giá. Thêm `redeemVoucher` vào saga. Sửa refund / voidVoucher adapter.
5. Observability: OTel → Tempo, provision Grafana. Thêm Keycloak realm import.
