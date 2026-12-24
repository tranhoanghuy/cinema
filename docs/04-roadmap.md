# 04: Roadmap hoàn thiện

> Thứ tự ưu tiên dựa trên **giá trị khi phỏng vấn**: làm cho luồng chính chạy đúng và có test chứng minh trước, sau đó mới làm rộng thêm.
> Interviewer senior sẽ đào sâu 1–2 luồng thay vì đếm xem có bao nhiêu service. Vì vậy **booking saga + seat concurrency phải chắc chắn**.

## Phase A: Luồng chính chạy đúng, có test (ưu tiên cao nhất, ~1 tuần)

- [x] **A1.** Sửa B-01: relay gửi raw JSON bytes. Đã có unit test hồi quy ở 3 service. *(Chưa kiểm tra trên RabbitMQ UI vì Docker chưa chạy.)*
- [x] **A2.** Bind DLQ vào DLX (B-02), có test. *(Chưa làm: alert hoặc metric khi DLQ có message. Tạm thời xem trên RabbitMQ UI. Có thể gộp vào E3.)*
- [x] **A3.** Relay đã nằm trong `libs/cinetix-outbox` (`OutboxEventPublisher` + `OutboxAutoConfiguration`), bỏ 3 bản copy ở service. Claim batch bằng `FOR UPDATE SKIP LOCKED`; backoff `min(1s·2^n, 60s)` qua cột `retry_after` (migration `V1_1`, service bật `flyway.out-of-order`). Test: `OutboxEventPublisherTest`, `OutboxAutoConfigurationTest`, `OutboxJpaRepositoryTest` (Testcontainers, **skip khi Docker tắt, cần chạy lại khi có Docker**). *Đính chính 2026-12-24:* bản A3 **chưa** đảm bảo at-least-once (B-41, B-42); G1 đã bổ sung publisher confirm và thử lại không giới hạn. Chưa chạy thử service thật qua docker-compose.
- [x] **A4.** Consumer idempotency (inbox) ở booking, ticket, notification. Chi tiết:
  - `ProcessedEventStore.markIfFirst` dùng `INSERT ... ON CONFLICT DO NOTHING` trên `processed_events(event_id, consumer_group)`. Ticket và notification có thêm migration V2.
  - Consumer gói việc đánh dấu và xử lý nghiệp vụ trong cùng một `TransactionTemplate`, chỉ ack sau khi commit.
  - Message không có `messageId` thì đưa vào DLQ.
  - Test consumer là unit test (đã chạy). Test store dùng Testcontainers, **đang skip vì Docker tắt, cần chạy lại khi có Docker**.
  - Còn lại:
    - UNIQUE(booking_id, seat_id) cho ticket để phòng thủ nhiều lớp.
    - Job dọn `processed_events` cũ.
    - Email là side effect bên ngoài nên vẫn có thể gửi lại nếu crash ngay trước khi commit.
- [x] **A5.** Sửa refund (B-03) và void/redeem (B-04). **Quyết định thiết kế:** giữ chỗ voucher (redeem) ngay sau validate, trước khi thanh toán; mọi nhánh lỗi đều void, kể cả khi confirm ghế thất bại. Nếu redeem bị từ chối hoặc không rõ kết quả (timeout) thì void phòng hờ, release ghế rồi đánh FAILED. Test: `BookingSagaOrchestratorTest` và các test adapter. B-23 (redeem atomic) đã xong ngay sau đó bằng guarded UPDATE.
- [x] **A6.** Xử lý payment đến muộn (B-05):
  - Booking CANCELLED/FAILED: refund. Nếu refund lỗi thì ném exception, message vào DLQ, không nuốt lỗi.
  - Booking CONFIRMED: bỏ qua.
  - Test nằm trong `BookingSagaOrchestratorTest`.
  - *Còn lại:* retry DLQ có backoff (gộp vào D3).
- [x] **A7.** Server tự tính giá (B-06).
  - [x] Giá ghế: lấy từ response `HoldSeats` (showtime là nguồn giá), áp trước khi validate voucher và tạo payment. Test: `BookingSagaOrchestratorTest`, `ShowtimeGrpcAdapterTest`.
  - [x] Giá combo: `ComboCatalogPort` gọi REST `/api/v1/cinemas/combos` của cinema-service, request chỉ còn dùng `comboId` + `quantity`. Test: `BookingSagaOrchestratorTest`, `CinemaComboRestAdapterTest`, `BookingRestMapperTest`.
  - *Còn lại:* chưa có cache/circuit breaker cho catalog combo (mỗi booking có combo gọi 1 request); chưa verify runtime qua docker-compose.
- [ ] **A8.** **Test (quan trọng nhất cho CV):**
  - [x] Unit test: `Booking` state machine, `Money`, các transition không hợp lệ (`BookingTest`, `MoneyTest`). Test bắt được 2 lỗi, đã sửa: `fail()` bỏ qua state machine (booking CONFIRMED/CANCELLED vẫn bị chuyển sang FAILED), và `applyVoucher` đổi trạng thái trước khi từ chối discount vượt tổng tiền. Thêm transition `COMPENSATING → FAILED`.
  - [x] Unit test: `BookingSagaOrchestrator` với port mock, cover từng nhánh compensation (giữ ghế thất bại, voucher không hợp lệ, tạo payment thất bại, lỗi khi compensate, payment failed/confirmed, event cũ đến sau). `BookingExpiryJobTest`.
  - Integration test với **Testcontainers** (Postgres + Redis + RabbitMQ): create booking → payment completed event → CONFIRMED → ticket được tạo.
  - Concurrency test: 50 thread cùng hold một ghế, assert đúng 1 thread thành công.
  - Thêm profile `integration-test` (Failsafe) cho CI.

## Phase B: Seat concurrency chuẩn (~3–4 ngày)

- [x] **B1.** `hold_seats.lua` / `release_seats.lua` / `force_release.lua` (all-or-nothing, compare-and-delete); key có hash tag `{showtimeId}` cho Redis Cluster (B-08, B-28). Logic script đã chạy thử bằng luaj với Redis giả lập; `RedisSeatHoldAdapterTest` (Testcontainers, gồm test 50 thread của A8) **skip khi Docker tắt, cần chạy lại khi có Docker**.
- [x] **B2.** `markBooked` chỉ UPDATE ghế AVAILABLE, so số dòng, lệch thì rollback; idempotent khi gọi lại; retry optimistic lock trên counter `availableSeats` của showtime (B-07). `SeatStatusJpaRepositoryTest` **skip khi Docker tắt**.
- [x] **B3.** `SeatReservationService` giữ transaction; gRPC chỉ trả response sau commit; xóa Redis và broadcast sau commit (B-09). Test: `SeatReservationServiceTest`, `ShowtimeGrpcServiceImplTest`. *Chưa chạy thử service thật qua docker-compose.*
- [x] **B4.** `GET /seats` gộp thêm trạng thái HELD từ Redis (một `MGET`), không lộ bookingId; Redis lỗi thì dùng trạng thái DB (B-27).
- [x] **B5.** Broadcast khi hold hết hạn qua Redis keyspace notification (`SeatHoldExpiryListener`). Chỉ broadcast nếu ghế chưa bị giữ lại và vẫn AVAILABLE trong DB. Mỗi pod tự nhận sự kiện nên vẫn đúng khi có nhiều replica dù B-40 chưa sửa. Redis: `notify-keyspace-events Ex`, `noeviction`. Test nhận sự kiện thật **skip khi Docker tắt**. Hạn chế: notification là fire-and-forget (B6 bù); Redis Cluster chưa xử lý.
- [x] **B6.** FE: `SeatStateSync` (subscribe → refetch snapshot, buffer + replay, bỏ message cũ theo `timestamp` từng ghế); gỡ khỏi `selected` ghế bị người khác giữ (F-04, F-05, F-06). Thêm vitest (`npm test`), nâng `@types/node` lên ^22 cho khớp `engines`. *Chưa chạy thử trên trình duyệt với backend thật.*
- [ ] **B7.** (Nâng cao) STOMP broker relay qua RabbitMQ để scale nhiều replica (B-40).

## Phase C: Security (~3 ngày)

- [x] **C1.** Gateway: `oauth2ResourceServer().jwt()`, chỉ cho public các route catalog (B-11).
- [x] **C2.** `cinetix-security`: bỏ "mọi GET public"; cho phép mỗi service tự khai báo danh sách public path. Converter đọc role từ `realm_access.roles` (B-12, B-13).
- [x] **C3.** Ownership check (booking, ticket, payment, user); `validate` ticket yêu cầu role `STAFF` (B-14, B-15). Lưu ý: role STAFF cần được tạo trong Keycloak (C5). Chưa kiểm tra `iss`/`aud` của JWT; chưa xác thực STOMP cho chat. *Chưa chạy thử với Keycloak thật.*
- [x] **C4.** Webhook payment: chữ ký HMAC (B-10). Thêm trang **mock PSP** ở FE để demo trọn luồng. Kèm theo: `Payment.fail()` có guard (nửa B-21); FE dùng đúng tên trạng thái booking của BE (`PAYMENT_PENDING`...). *Chưa chạy thử end-to-end trên Docker.*
- [ ] **C5.** Export Keycloak realm (`cinetix-realm.json`), dùng `--import-realm` trong compose; tạo sẵn user demo và admin (B-38).
- [ ] **C6.** Chuyển secret sang `.env` (không commit) và `.env.example` (B-37, F-13).

## Phase D: Hoàn thiện nghiệp vụ (~1 tuần)

- [x] **D1.** *(Xong cùng H1, `3c1b013`; còn email khách.)* Ticket và notification lấy metadata thật: thêm `movieTitle`, `cinemaName`, `screenName`, `seatCodes`, `startTime` vào `BookingConfirmedEvent` (event-carried state transfer). Cách này tốt hơn gọi gRPC ngược lại (B-17).
- [ ] **D2.** **CQRS thật:** projector consume booking events và cập nhật `booking_read_model`; `GET /bookings/my` đọc từ read model.
- [ ] **D3.** Saga recovery: job quét `saga_states` bị kẹt quá N phút, retry hoặc compensate. Expiry job quét cả `SEATS_HELD`/`VOUCHER_APPLIED` (B-18).
- [ ] **D4.** Bỏ việc gọi gRPC trong DB transaction: tách thành các transaction nhỏ theo từng bước, mỗi bước lưu saga state (B-19).
- [ ] **D5.** Sửa thứ tự aspect Retry / Circuit Breaker (B-20). `PaymentRefundedEvent` (B-21). Cancel payment khi user hủy (B-22, *xong 2026-12-24 trên `fix/b22-cancel-payment`*).
- [ ] **D6.** Promotion: `@Version`, guard trạng thái, endpoint `POST /promotions/validate` cho FE (B-23, F-02).
- [ ] **D7.** `GlobalExceptionHandler` dạng auto-config; DTO cho cinema/chat/movie (B-25, B-26).
- [ ] **D8.** Movie: `@Cacheable`/`@CacheEvict`; search dùng full-text `to_tsvector` (khớp với index đã tạo).
- [ ] **D9.** FE: admin UI tối thiểu (CRUD movie/showtime, open-for-sale), chat UI, persist booking state vào `sessionStorage` (F-07), xử lý lỗi (F-08, F-10).

## Phase E: Observability và DevOps (~1 tuần)

- [ ] **E1.** `micrometer-tracing-bridge-otel` + OTLP exporter gửi tới **Tempo**; truyền trace context qua gRPC và RabbitMQ. Đây là một demo rất mạnh: một trace chạy xuyên 5 service.
- [ ] **E2.** Loki + Promtail, hoặc log dạng JSON. Provision Grafana datasource và dashboard (JVM, HTTP, RabbitMQ, business metric như booking/phút, tỉ lệ fail).
- [ ] **E3.** Custom metric: `booking_saga_duration`, `seat_hold_conflicts_total`, `outbox_pending_gauge`.
- [ ] **E4.** Sửa CI (B-34), Helm (B-35), ArgoCD (B-36), ENTRYPOINT (B-33). Chạy thử local bằng **kind** + Ingress NGINX.
- [ ] **E5.** k6 load test kịch bản flash sale: 1000 VU tranh 100 ghế, assert không có double-booking. Dùng kết quả làm số liệu để kể khi phỏng vấn.

## Phase G: Không mất tiền, không mất event (làm trước Phase E)

- [x] **G1.** *(Xong 2026-12-24 trên `fix/g1-outbox-at-least-once`; chưa chạy với RabbitMQ thật.)* Outbox: publisher confirm, không bỏ cuộc khi broker sập, alert cho event FAILED (B-41, B-42).
- [ ] **G2.** Mock PSP tắt mặc định, bắt buộc có webhook secret ngoài môi trường dev (B-46). Làm cùng C6.
- [ ] **G3.** Saga coi gRPC timeout là "chưa rõ kết quả" thay vì thất bại (B-43, B-44). Làm cùng D3, D4.
- [x] **G4.** *(Xong 2026-12-24 trên `fix/g4-aligned-expiry`, spec `docs/superpowers/specs/2026-12-24-aligned-expiry-design.md`; chưa chạy end-to-end.)* Thống nhất thời hạn booking, giữ ghế và payment (B-45).
- [ ] **G5.** Chịu tải: rate limit theo user, bỏ dòng nóng `available_seats`, connection pool, tách scheduler (B-47 đến B-50). Đo trước và sau bằng k6 (E5).

## Phase H: UI/UX ngang trang bán vé thật

- [x] **H1.** Vé dùng được (F-14, F-15, F-16, D1). *Xong 2026-12-24 trên `fix/ux-tickets-checkout`; email khách trong notification vẫn là placeholder. Chưa chạy end-to-end.*
- [x] **H2.** Không chặn khách mua: sơ đồ ghế trên mobile, voucher, giữ lựa chọn khi F5/Back, lọc suất theo rạp, ghế đôi theo cặp, đi thẳng tới thanh toán (F-17, F-01, F-02, F-07, F-18, F-11, F-19, F-20). *Xong 2026-12-24 trên `fix/ux-tickets-checkout`. Reviewer đã kiểm tra trên trình duyệt với API giả lập; chưa chạy với BE thật.*
- [ ] **H3.** Hồ sơ, nhãn tuổi, đồng hồ giữ ghế ở checkout, accessibility (F-21 đến F-24).
- [ ] **H4.** (Tùy thời gian) Trailer, lọc thành phố, đặt vé nhanh, phụ đề/lồng tiếng, xác nhận độ tuổi T16/T18, QR toàn màn hình, xem sơ đồ ghế không cần đăng nhập.

## Phase F: Nâng cao (tùy thời gian)

- [ ] Debezium CDC thay polling relay; so sánh độ trễ.
- [ ] Spring Modulith cho booking (verify module boundary bằng test).
- [ ] Pact contract test giữa booking và payment (gRPC hoặc event).
- [ ] Resilience: bulkhead, timeout gRPC deadline, graceful shutdown.
- [ ] Commit message theo conventional commits; viết ADR (Architecture Decision Records) trong `docs/adr/`.

## Definition of Done cho bản demo phỏng vấn

1. `docker compose up` xong là có realm, user demo và seed data, không phải làm tay bước nào.
2. Demo trọn luồng: chọn ghế (2 tab thấy real-time) → checkout → mock PSP → CONFIRMED → ticket có QR và metadata thật → email (MailHog).
3. Có ít nhất 1 integration test chạy cả saga và 1 concurrency test, CI xanh.
4. Một trace trên Grafana Tempo đi xuyên gateway → booking → showtime / payment → RabbitMQ → ticket.
5. README khớp với code.
