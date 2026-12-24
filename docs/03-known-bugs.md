# 03: Danh sách bug đã biết

> Gom từ đợt rà soát tĩnh ngày 2026-12-09 và `../PROJECT_REVIEW.md` (ký hiệu C-/H-/M-/L-). Đường dẫn tính từ `services/` nếu không ghi khác.
> Bổ sung 2026-12-24: B-41 đến B-51 (rà soát khả năng chịu tải, đọc code, chưa load test) và F-14 đến F-24 (rà soát UI/UX, chạy FE trên trình duyệt với API giả lập).
> **Chưa chạy thử để xác nhận.** Những bug ghi "cần xác nhận" thì chạy thử trước khi sửa.

## P0: làm hỏng luồng chính hoặc mất tiền

| ID | Bug | Vị trí | Hướng sửa |
|---|---|---|---|
| B-01 | ✅ **ĐÃ SỬA 2026-12-09.** Đã tái hiện bằng unit test: body gửi đi là `"{\"eventType\":...}"`. Relay giờ gửi raw bytes qua `MessageBuilder` + `rabbitTemplate.send()`. Test hồi quy: `*/infrastructure/messaging/OutboxEventPublisherAdapterTest` ở booking, payment, showtime. *Còn lại: kiểm tra trên RabbitMQ thật.* **Payload outbox bị JSON-encode hai lần.** Relay gửi `payload.toString()` (một String) qua `Jackson2JsonMessageConverter`, converter biến nó thành một JSON string literal. Consumer `readTree` ra `TextNode`, nên `eventType` thành `""`. Kết quả: ticket ack rồi bỏ qua; booking ném exception rồi nack, message mất luôn. **Nhánh async của saga không chạy.** | `booking-service/.../messaging/OutboxEventPublisherAdapter.java:61`; tương tự trong payment và showtime (dòng 54) | Gửi `Message` dạng byte thô (`MessageBuilder.withBody(json.getBytes())`), hoặc gửi thẳng `JsonNode`, hoặc bỏ converter. Kiểm tra bằng RabbitMQ UI → Get message |
| B-02 | ✅ **ĐÃ SỬA 2026-12-09.** Đã thêm binding DLQ → `cinetix.dlx` ở booking, ticket, notification. Test hồi quy `config/RabbitMQConfigTest` kiểm tra quy tắc chung: mọi queue có `x-dead-letter-exchange` phải được route tới một DLQ đã khai báo. **DLQ chưa được bind vào DLX.** Message bị nack với `requeue=false` sẽ biến mất. | `RabbitMQConfig` của booking (`:30-42`), ticket (`:22-29`), notification (`:21-27`) | Thêm `BindingBuilder.bind(dlq).to(dlx).with(dlqName)` |
| B-03 | ✅ **ĐÃ SỬA 2026-12-09 (A5).** Adapter gửi đủ `booking_id` và `refund_amount` (= finalAmount), ném exception khi bị từ chối; saga log ở mức ERROR. Test: `PaymentGrpcAdapterTest`. *Còn lại: retry hoặc reconciliation khi refund fail (D3).* **Refund luôn fail mà không báo lỗi.** Adapter không set `booking_id` và `refund_amount`, server gọi `UUID.fromString("")`. Adapter còn bỏ qua response lỗi. | `booking-service/.../PaymentGrpcAdapter.java:75-79`; `payment-service/.../PaymentGrpcServiceImpl.java:63` | Set đủ field; nếu lỗi thì ném exception hoặc đưa vào retry |
| B-04 | ✅ **ĐÃ SỬA 2026-12-09 (A5).** Redeem gửi `voucher_id` lấy từ bước validate, kèm discount và idempotency key. Void dựa theo `booking_id`; server không còn bắt buộc `voucher_id`. Test: `PromotionGrpcAdapterTest`, `PromotionGrpcServiceImplTest`. **voidVoucher gửi mã voucher vào field `voucherId` (UUID)**, nên server trả `VOID_FAILED`. `redeemVoucher` cũng thiếu `voucher_id`. | `booking-service/.../PromotionGrpcAdapter.java:78,97`; `PromotionGrpcServiceImpl.java:99` | Sửa contract: void/redeem theo `code`, hoặc lưu voucherId lấy từ bước validate |
| B-05 | ✅ **ĐÃ SỬA 2026-12-09 (A4 + A6).**
- Message bị gửi lại: inbox chặn.
- Booking đã CONFIRMED: bỏ qua.
- Booking đã CANCELLED/FAILED: refund khoản thanh toán muộn. Nếu refund lỗi thì exception lan ra ngoài, message vào DLQ.

*Các trường hợp biên còn mở:*
- (a) Expiry job và payment confirm chạy song song, đụng `@Version`: message confirm vào DLQ. Khi được gửi lại, nó sẽ đi vào nhánh refund.
- (b) Payment completed tới khi booking chưa kịp commit PAYMENT_PENDING: message vào DLQ.

Cả hai cần retry có backoff (D3). **Payment hoàn tất sau khi booking đã hủy hoặc hết hạn.** `startConfirming` ném `InvalidBookingTransitionException`, message bị nack và mất. Khách bị trừ tiền nhưng không được hoàn. Event trùng cũng rơi vào trường hợp này. | `booking-service/.../BookingSagaOrchestrator.java:144` | Nếu booking đã terminal thì gọi refund. Nếu đã CONFIRMED thì bỏ qua (idempotent) |
| B-06 | ✅ **Giá ghế và combo ĐÃ SỬA 2026-12-09 (A7).** Ghế: saga lấy `unit_price` từ response `HoldSeats` và ghi đè giá client; thiếu giá → nhả ghế, FAILED, `SEAT_PRICE_UNAVAILABLE`. Combo: `ComboCatalogPort` → `CinemaComboRestAdapter` (RestClient, `GET /api/v1/cinemas/combos`); combo không tồn tại/không active → `COMBO_NOT_AVAILABLE` trước khi giữ ghế; catalog lỗi → booking fail (fail-closed). Request chỉ còn dùng `comboId` + `quantity`. Mô tả gốc: **Giá ghế và combo do client gửi lên.** | `booking-service/.../CreateBookingRequest.java:20,27`, `BookingRestMapper.java:18-22`; FE `BookingCheckout.vue:360` | Lấy giá từ showtime (gRPC `GetShowtime` hoặc HoldSeats trả về) và từ cinema (combo) |
| B-07 | ✅ **ĐÃ SỬA 2026-12-19.** `SeatReservationService.confirm`: từ chối nếu booking khác đang giữ ghế; `markBooked` chỉ UPDATE ghế còn AVAILABLE và so số dòng, lệch thì rollback; idempotent khi gọi lại. Test: `SeatReservationServiceTest`, `SeatStatusJpaRepositoryTest` (Testcontainers). **`confirmSeats` không có guard.** UPDATE BOOKED không có `AND status='AVAILABLE'`, không kiểm tra ai đang giữ ghế trong Redis, và bỏ qua số dòng bị ảnh hưởng. (H-5) | `showtime-service/.../SeatStatusJpaRepository.java:25-30`; `ShowtimeGrpcServiceImpl.java:214-253` | Dùng Lua để kiểm tra người giữ ghế rồi DEL; UPDATE có điều kiện và so số dòng với số ghế |
| B-08 | ✅ **ĐÃ SỬA 2026-12-19.** `hold_seats.lua`: all-or-nothing, gọi lại cùng bookingId chỉ gia hạn TTL. Test: `RedisSeatHoldAdapterTest` (Testcontainers, gồm 50 thread tranh 1 ghế). **Hold không atomic.** Hệ thống pre-check GET rồi mới SET NX từng ghế, sau đó bù trừ nếu lỗi. Thêm nữa, retry cùng bookingId sẽ fail vì SET NX đụng chính key của mình. (H-4) | `showtime-service/.../RedisSeatHoldAdapter.java:36-64` | Một Lua script duy nhất: kiểm tra mọi key (cho qua nếu chính bookingId đang giữ), rồi SET toàn bộ |
| B-09 | ✅ **ĐÃ SỬA 2026-12-19.** Logic chuyển sang `SeatReservationService` (`TransactionTemplate`); gRPC chỉ trả response sau khi commit/rollback; xóa Redis và broadcast sau commit. **Transaction và response gRPC lệch nhau.** `onCompleted()` được gọi trước khi commit. Exception bị catch nên Spring không rollback. Redis bị DEL trước khi DB commit. | `ShowtimeGrpcServiceImpl.java:213-251` | Tách logic có `@Transactional` sang service riêng; chỉ trả response sau khi commit; không nuốt exception |
| B-10 | ✅ **ĐÃ SỬA 2026-12-24 (C4).** Thay `/confirm`, `/fail` bằng `POST /payments/webhook` ký HMAC-SHA256 kiểu Stripe (`t=..,v1=..`), so sánh thời gian hằng số, cửa sổ replay 5 phút, kiểm tra số tiền; gửi lại là no-op, kết quả mâu thuẫn trả 409. Mock PSP ký ở server. Test: `WebhookSignatureTest`, `PaymentWebhookTest`, `PaymentWebhookControllerTest`, `MockCheckoutControllerTest`. *Còn lại: secret vẫn có default dev (C6).* **Webhook payment không có xác thực.** Bất kỳ ai có JWT (hoặc không cần JWT) đều có thể confirm payment. (C-1) | `payment-service/.../PaymentController.java:31-46` | HMAC signature hoặc shared secret; bỏ ra khỏi route public của gateway |

## P1: security và độ tin cậy

| ID | Bug | Vị trí |
|---|---|---|
| B-11 | ✅ **ĐÃ SỬA 2026-12-22.** Gateway kiểm tra JWT; chỉ GET catalog, `/ws/**`, preflight và health là public. Test: `SecurityConfigTest`. Gateway chạy `anyExchange().permitAll()`, không validate JWT (H-1) | `api-gateway/.../SecurityConfig.java:21` |
| B-12 | ✅ **ĐÃ SỬA 2026-12-22.** Bỏ "mọi GET public"; mỗi service khai báo `cinetix.security.public-paths`. `JwtSecurityConfig` cho phép **mọi GET** không cần đăng nhập. Hậu quả: NPE khi gọi `jwt.getSubject()` (`/users/me`, `/tickets/my`, `/bookings/{id}`, `/conversations`), và lộ dữ liệu payment/ticket/user | `libs/cinetix-security/.../JwtSecurityConfig.java:26` |
| B-13 | ✅ **ĐÃ SỬA 2026-12-22.** Role đọc từ `realm_access.roles` (`KeycloakRealmRoleConverter`). Role được đọc từ claim top-level `roles`, trong khi Keycloak để ở `realm_access.roles`. Nếu không có mapper thì `hasRole('ADMIN')` luôn sai | `JwtSecurityConfig.java:38-39` |
| B-14 | ✅ **ĐÃ SỬA 2026-12-22.** Ticket, payment, booking, conversation: chủ sở hữu hoặc ADMIN (chat thêm STAFF), người khác nhận 404; `validate` cần STAFF/ADMIN. Ticket: `getByBooking` không kiểm tra ownership; `validate` không yêu cầu role staff (H-2, H-3) | `ticket-service/.../TicketController.java:23-36` |
| B-15 | ✅ **ĐÃ SỬA 2026-12-22.** `GET /users/{id}` chỉ ADMIN. `GET /users/{id}` lộ PII (M-1) | `identity-service/.../UserProfileController.java:50` |
| B-16 | 🟡 **Đã sửa phần chính 2026-12-09** (inbox `processed_events`, xem A4). Còn thiếu UNIQUE(booking_id, seat_id). Mô tả gốc: consumer không idempotent; không có UNIQUE(booking_id, seat_id), nên redeliver sẽ tạo ticket trùng | `ticket-service/.../BookingEventConsumer.java:35`, `V1__create_ticket_schema.sql:19` |
| B-17 | 🟡 **Sửa phần lớn 2026-12-24 (H1, `3c1b013`).** Booking lưu snapshot suất chiếu (gRPC `GetShowtime`); `BookingConfirmedEvent` mang phim, rạp, phòng, giờ chiếu, mã ghế và giá từng ghế; ticket và notification dùng dữ liệu này (event cũ vẫn rơi về placeholder). Test: `BookingConfirmedEventJsonTest`, `BookingEventConsumerTest`, `EventConsumerTest`. *Còn lại: email khách trong notification vẫn là `user@example.com`.* Ticket và notification dùng metadata placeholder (`"N/A"`, `"Movie"`, `Instant.now()`, `user@example.com`) (H-6) | `BookingEventConsumer.java:52-63`; `notification-service/.../EventConsumer.java:34,41` |
| B-18 | Expiry job chỉ quét `PAYMENT_PENDING`, sót `SEATS_HELD`/`VOUCHER_APPLIED` (H-10) | `booking-service/.../BookingJpaRepository.java:17` |
| B-19 | Gọi gRPC trong một DB transaction dài. Nếu gặp `RuntimeException` không phải `BusinessException` thì rollback toàn bộ nhưng ghế vẫn đang bị hold | `BookingSagaOrchestrator.java:40-134`, `Booking.java:133` |
| B-20 | Retry không bao giờ chạy vì fallback của Circuit Breaker nuốt exception | `booking-service/.../ShowtimeGrpcAdapter.java:37-38` |
| B-21 | 🟡 **Sửa một nửa 2026-12-24 (C4):** `Payment.fail()` chỉ đi từ PENDING (`PaymentTest`). Refund vẫn publish sai loại event. Refund lại publish `PaymentFailedEvent` (sai loại event); `Payment.fail()` không có guard trạng thái (M-4) | `PaymentApplicationService.java:115`; `Payment.java:100` |
| B-22 | User cancel khi đang `PAYMENT_PENDING` nhưng payment không bị hủy | `CancelBookingUseCaseImpl.java:54-56` |
| B-23 | ✅ **ĐÃ SỬA 2026-12-09.** Dùng guarded UPDATE: `redeemIfActive` (`WHERE status='ACTIVE'`), `incrementUsesIfAvailable` (`WHERE current_uses < max_uses`, giờ kiểm tra cả max_uses lúc redeem), `releaseIfRedeemedBy` + `decrementUses` (void idempotent). Test: `PromotionApplicationServiceTest`, `VoucherRedeemConcurrencyTest` (16 thread trên Postgres thật, **skip khi không có Docker**). *Chưa sửa: kiểm tra cinema/movie, minOrder.* Mô tả gốc: ⚠️ **Quan trọng hơn sau A5:** saga giờ dựa vào redeem để giữ chỗ voucher, nên redeem phải atomic. Nếu không, hai booking song song vẫn cùng redeem được một voucher. Voucher: `redeem` không có guard và không có `@Version` (lost update `currentUses`); không kiểm tra cinema/movie; đơn dưới minOrder vẫn được báo "valid" | promotion-service `Voucher`, `PromotionGrpcServiceImpl` |
| B-24 | Notification nuốt lỗi gửi mail nhưng vẫn ack; `parseUUID` trả về UUID ngẫu nhiên khi lỗi; không bind `payment.events.#` | `NotificationService.java:75-79`; `EventConsumer.java:48,69`; `RabbitMQConfig.java:16` |
| B-25 | ✅ **ĐÃ SỬA 2026-12-22.** `GlobalExceptionHandler` đăng ký qua auto-config; `AccessDeniedException` trả 403 thay vì bị bắt thành 500. `GlobalExceptionHandler` không được scan, nên `ResourceNotFoundException` thành lỗi 500 | `libs/cinetix-common/.../web/GlobalExceptionHandler.java` (cần thêm `AutoConfiguration.imports`) |
| B-26 | Cinema và chat trả entity có collection LAZY khi `open-in-view=false`, dẫn tới `LazyInitializationException` hoặc đệ quy vô hạn | `Cinema.java:49-51`, `Screen.java:23-50`, `Conversation.java:49-52` |
| B-27 | ✅ **ĐÃ SỬA 2026-12-19.** Snapshot gộp hold từ Redis (một `MGET`); BOOKED thắng key sót; Redis lỗi thì dùng trạng thái DB. Test: `ShowtimeApplicationServiceTest`. `GET /showtimes/{id}/seats` không tính các ghế đang hold trong Redis | `ShowtimeApplicationService.java:66-67` |
| B-28 | ✅ **ĐÃ SỬA 2026-12-19.** `release_seats.lua` / `force_release.lua` compare-and-delete; chỉ broadcast AVAILABLE cho ghế thực sự được nhả. `ForceRelease` và `releaseSeats` xóa key mà không so sánh bookingId (GET-then-DEL bị race) | `RedisSeatHoldAdapter.java:76-98` |
| B-29 | Identity: hai request tạo profile lần đầu cùng lúc gây duplicate key; thiếu claim email thì vi phạm NOT NULL | `UserProfileController.java:26-34` |
| B-30 | Cache serializer dùng `activateDefaultTyping(allowIfSubType(Object.class))`, có rủi ro gadget deserialization | `movie-service/.../CacheConfig.java:31-32` |

## P2: infra và DevOps

| ID | Bug | Vị trí |
|---|---|---|
| B-31 | Chat: compose map `8099:8099` trong khi app chạy 8090; route gateway `/ws/chat/**` dùng `StripPrefix=0` (H-9) | `infrastructure/docker/docker-compose.yml:380`; `api-gateway/.../application.yml:129` |
| B-32 | Gateway có route `/api/v1/notifications/**` nhưng service không có controller nào | `api-gateway/.../application.yml:110` |
| B-33 | Dockerfile dùng exec-form ENTRYPOINT với `${SPRING_PROFILES_ACTIVE:docker}`, biến không được expand | `*/Dockerfile:41` |
| B-34 | `ci.yml`: job build frontend trỏ tới `services/frontend/Dockerfile`; profile `integration-test` không tồn tại; Trivy để `exit-code 0` và dùng `@master` | `.github/workflows/ci.yml:122` |
| B-35 | Helm: `{{ }}` nằm trong values không được render; annotation bị trùng; image repo không khớp với CI | `infrastructure/helm/microservice/values.yaml:21,109`, `deployment.yaml:127-131` |
| B-36 | ArgoCD `repoURL` vẫn là placeholder | `infrastructure/argocd/applicationset.yaml:61` |
| B-37 | Credential yếu commit thẳng vào repo; mọi port mở ra host; Keycloak chạy `start-dev` (C-2, H-7, H-8) | `docker-compose.yml` |
| B-38 | Không có realm export cho Keycloak; seed SQL không được mount nên phải chạy tay | `infrastructure/docker/` |
| B-39 | ✅ **ĐÃ SỬA 2026-12-19.** Relay chuyển vào `libs/cinetix-outbox`, `findPendingBatch` dùng `FOR UPDATE SKIP LOCKED`; test đồng thời trong `OutboxJpaRepositoryTest`. Outbox relay không dùng `FOR UPDATE SKIP LOCKED`, nên chạy nhiều replica (HPA min 2) sẽ publish trùng | `OutboxEventPublisher.relay()` |
| B-40 | STOMP simple broker in-memory, trong khi HPA min 2 replica, nên broadcast không tới client đang kết nối ở pod khác | `showtime/chat WebSocketConfig` |

## Scale và độ tin cậy khi tải lớn (rà soát 2026-12-24)

> Phát hiện từ đọc code, chưa có số đo. Mức độ: 🔴 mất tiền hoặc mất dữ liệu, 🟠 nghẽn khi tải tăng, 🟡 nên dọn.

| ID | Mức | Bug | Vị trí | Hướng sửa |
|---|---|---|---|---|
| B-41 | ✅ **ĐÃ SỬA 2026-12-24 (G1, `df139b7`).** Lỗi broker (send lỗi, nack, hết giờ chờ confirm) được thử lại mãi, chờ tăng dần tối đa 60 giây; từ lần `alert-after-retries` thì log ERROR. Chỉ payload không serialize được mới FAILED. Gauge `cinetix.outbox.events{status}`. Event FAILED từ trước gửi lại bằng SQL trong spec G1. *Chưa chạy với RabbitMQ thật.* 🔴 | Outbox bỏ cuộc sau vài lần thử (broker lỗi khoảng 15 giây là đủ): event bị đánh dấu FAILED và không có gì gửi lại. Vì vậy outbox **chưa** đảm bảo at-least-once | `libs/cinetix-outbox/.../OutboxEventPublisher.java`, `handleFailure` | Lỗi kết nối broker thì thử lại mãi; chỉ FAILED khi payload hỏng; có alert và cách gửi lại |
| B-42 | ✅ **ĐÃ SỬA 2026-12-24 (G1, `df139b7`).** Publisher confirm kiểu correlated, chờ ack cho cả batch theo một deadline; lib tự đặt mặc định confirm, returns, mandatory và không cho khởi động nếu tắt confirm. Message không vào queue nào (NO_ROUTE): thử lại, trừ event type có prefix trong `cinetix.outbox.unrouted-ok-prefixes` (hiện chỉ `showtime.events.` vì chưa ai bind). Gặp lỗi kết nối thì dừng batch, `connection-timeout` mặc định 5s. *Chưa chạy với RabbitMQ thật.* 🔴 | Không có publisher confirm: `send()` không ném lỗi là đánh dấu đã gửi, dù broker có thể chưa nhận hoặc không route được | `OutboxEventPublisher.relay()` | Bật confirm (correlated) và `mandatory`, có ack mới đánh dấu |
| B-43 | 🔴 | `confirmSeats` timeout bị coi là thất bại: saga hoàn tiền, nhưng showtime có thể đã commit BOOKED. Ghế kẹt vĩnh viễn, không ai sở hữu | `BookingSagaOrchestrator.java:202` | Timeout là kết quả chưa rõ: gọi lại (đã idempotent) hoặc hỏi trạng thái rồi mới bù trừ; cần thao tác nhả ghế BOOKED theo bookingId |
| B-44 | 🟠 | `holdSeats` timeout thì không nhả ghế, ghế bị khóa tới khi hết TTL 10 phút | `BookingSagaOrchestrator.java:71` | Release phòng hờ khi kết quả chưa rõ |
| B-45 | 🟠 | Booking và ghế giữ 10 phút, payment sống 15 phút: khách trả tiền ở phút 10–15 thì bị hoàn tiền | `Booking.java:89`; `Payment.java:85` | Payment nhận `expiresAt` từ booking, hết hạn trước booking |
| B-46 | 🔴 | Mock PSP bật mặc định và webhook secret có giá trị mặc định trong repo; Helm không ghi đè. Deploy nguyên trạng thì có thể xác nhận vé mà không trả tiền | `payment-service/.../application.yml:71,75`; `infrastructure/helm/values/payment-service.yaml` | Mặc định tắt; chỉ bật ở profile dev/docker; thiếu secret thì không khởi động |
| B-47 | 🟠 | Rate limit 50 req/s tính theo địa chỉ kết nối. Đứng sau nginx/ingress thì mọi khách dùng chung một hạn mức. Trang xác nhận poll 3 giây/lần, nên khoảng 150 người chờ là hết hạn mức | `RateLimiterConfig.java:13`; `api-gateway/.../application.yml:31`; `BookingConfirmation.vue:112` | Key theo user (`sub`), khách vãng lai theo `X-Forwarded-For` từ proxy tin cậy; poll giãn dần hoặc đẩy qua WS |
| B-48 | 🟠 | Bộ đếm `available_seats` là một dòng nóng có `@Version`: nhiều khách cùng suất confirm một lúc sẽ đụng nhau, hết lượt thử thì đơn đã trả tiền bị lỗi | `SeatReservationService.bookWithRetry` | `UPDATE ... SET available_seats = available_seats - :n`, hoặc đếm từ `seat_status` |
| B-49 | 🟠 | Tổng connection pool là 130 với một pod mỗi service, trong khi Postgres mặc định cho 100 | `*/application.yml` (`maximum-pool-size`) | Giảm pool, thêm PgBouncer, tính theo số replica tối đa của HPA |
| B-50 | 🟡 | Relay outbox và `BookingExpiryJob` dùng chung scheduler một thread, việc này chậm thì việc kia chờ | `OutboxEventPublisher.java:55`; `BookingExpiryJob.java:24` | Tách scheduler hoặc tăng `spring.task.scheduling.pool.size` |
| B-51 | 🟠 | Helm của booking-service không khai báo địa chỉ gRPC của showtime, payment, promotion | `infrastructure/helm/values/booking-service.yaml` | Thêm biến môi trường (gộp vào E4) |

## Frontend

| ID | Bug | Vị trí (`frontend/src/`) |
|---|---|---|
| F-01 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `ad2bef4` + commit sửa sau review).** Lỗi khi kiểm tra mã giờ hiện thông báo, không nhận mã. Đổi combo khi đang có mã thì giảm giá được tính lại (debounce, bỏ response cũ, khóa nút đặt vé trong lúc kiểm tra); mã không còn hợp lệ thì bị gỡ. Test: `useVoucher.test.ts`. Voucher fail-open: mọi lỗi (kể cả 404 do endpoint không tồn tại) đều coi như voucher hợp lệ (L-3) | `pages/BookingCheckout.vue:331-333` |
| F-02 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `ad2bef4`).** Thêm `POST /promotions/validate` (cần đăng nhập, trả `valid=false` kèm lý do). Test: `VoucherPreviewTest`. Gọi endpoint không tồn tại `POST /promotions/validate` | `api/promotions.ts` |
| F-03 | Validate voucher với `grandTotal` (đã cộng combo và trừ discount) | `BookingCheckout.vue:318` |
| F-04 | ✅ **ĐÃ SỬA 2026-12-19.** Ghế đang chọn mà chuyển sang HELD/BOOKED (WS hoặc resync) thì bị gỡ khỏi selection kèm toast. Ghế đang chọn bị người khác HOLD qua WS nhưng không bị gỡ khỏi `selected` | `composables/useSeatMap.ts:37-41` |
| F-05 | ✅ **ĐÃ SỬA 2026-12-19.** `connectWs` hủy client cũ, callback của client cũ bị bỏ qua; `expiredHandled` reset khi tải lại. Bấm "Thử lại" thì STOMP client cũ không bị deactivate (leak); `expiredHandled` không reset (L-2) | `pages/SeatSelection.vue:148-171` |
| F-06 | ✅ **ĐÃ SỬA 2026-12-19.** Mỗi lần (re)connect: subscribe trước, tải lại snapshot, buffer message trong lúc tải rồi replay; bỏ message cũ theo `timestamp` từng ghế. Test: `seatSync.test.ts` (vitest). Không refetch snapshot ghế sau khi reconnect WS, nên mất các update trong lúc đứt kết nối | `useSeatMap.ts` |
| F-07 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `22d2b02`).** Lựa chọn lưu trong sessionStorage; mở lại cùng suất thì giữ ghế. Test: `stores/booking.test.ts`. Booking store không persist: đăng nhập qua Keycloak hoặc F5 ở checkout là mất ghế đã chọn (H-11) | `stores/booking.ts` |
| F-08 | `try/finally` không có `catch` ở nhiều trang nên UI trắng khi lỗi (M-7, M-8) | Home, MovieDetail, BookingConfirmation, MyBookings, MyTickets |
| F-09 | Interval refresh token không bao giờ clear; `getToken` lỗi thì logout redirect, còn interval lỗi thì chỉ xóa state (M-6) | `stores/auth.ts:67-93` |
| F-10 | Axios interceptor làm mất HTTP status (chỉ còn `new Error(message)`) | `api/index.ts:19-25` |
| F-11 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `e9d11e9`).** `MovieDetail` gửi `movieId`. `MovieDetail` tải **toàn bộ** showtime rồi lọc phía client | `pages/MovieDetail.vue:160` |
| F-12 | Không có file cấu hình ESLint nên `npm run lint` fail; không có test | `package.json` |
| F-13 | `.env.production` trỏ Keycloak về localhost (C-3) | `frontend/.env.production` |

### UI/UX (rà soát 2026-12-24)

> Chạy FE thật ở 1366px và 390px, API giả lập theo DTO của BE. F-21 và F-24 xác nhận bằng đọc code.
> Đã giao Dev: F-01, F-02, F-07, F-11, F-14 đến F-20 và B-17.

| ID | Bug | Vị trí |
|---|---|---|
| F-14 | ✅ **ĐÃ SỬA 2026-12-24 (H1, `61d5eed`).** FE đọc `qrCode`; bỏ `serialNumber`, hiện mã vé từ `id`. **Vé không hiện QR.** BE trả `qrCode`, FE đọc `qrCodeBase64`; FE cũng khai báo `serialNumber` mà BE không có | `types/index.ts`; `components/ticket/TicketCard.vue` |
| F-15 | ✅ **ĐÃ SỬA 2026-12-24 (H1, `61d5eed`).** FE dùng `ACTIVE/USED/CANCELLED/EXPIRED`. Trạng thái vé lệch: BE `ACTIVE/USED/CANCELLED/EXPIRED`, FE `ISSUED/USED/EXPIRED/VOIDED`, nên hiện chữ thô | `types/index.ts`; `TicketCard.vue` |
| F-16 | ✅ **ĐÃ SỬA 2026-12-24 (H1, `61d5eed`, `3c1b013`, `fc67d4e`).** BE trả snapshot suất chiếu; lịch sử bỏ phần thiếu thay vì "Invalid Date"; trang xác nhận hiện phim, suất, ghế và nhãn trạng thái tiếng Việt. Booking cũ vẫn không có snapshot. Lịch sử đặt vé hiện "Phim · Invalid Date"; trang xác nhận không có phim, rạp, ghế, giờ chiếu và in thẳng `PAYMENT_PENDING`. BE trả `null` cho các trường này | `GetBookingUseCaseImpl.toDto`; `pages/MyBookings.vue`, `BookingConfirmation.vue` |
| F-17 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `b4d81ea`).** Lưới ghế `w-max mx-auto` trong khung cuộn. Reviewer đã kiểm tra trên trình duyệt ở 390px. Mobile 390px: sơ đồ ghế bị cắt bên trái, không cuộn tới được. C1 không bấm được; A1, B1, C2, D1, E1 bị cắt một phần. Do `items-center` trong khung `overflow-x-auto` | `components/seat/SeatMap.vue:2-10` |
| F-18 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `e9d11e9`).** `GET /showtimes` lọc theo `movieId`/`cinemaId`, chỉ suất ON_SALE sắp chiếu. Test: `ShowtimeListingTest`. *Query JPQL chưa chạy trên Postgres thật.* Trang rạp hiện suất của mọi rạp vì `GET /showtimes` bỏ qua `cinemaId` và `movieId` (cùng gốc với F-11) | `ShowtimeController.java:32`; `pages/CinemaDetail.vue` |
| F-19 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `3c61948`).** FE chọn/bỏ theo cặp; booking-service từ chối nửa cặp (`COUPLE_SEAT_UNPAIRED`) dựa trên dữ liệu của showtime-service. Giá vẫn tính theo ghế. Test: `seatPairs.test.ts`, `BookingTest`, `BookingSagaOrchestratorTest`. Ghế COUPLE bán lẻ từng ghế, không bắt chọn theo cặp | `SeatMap.vue`; `composables/useSeatMap.ts` |
| F-20 | ✅ **ĐÃ SỬA 2026-12-24 (H2, `1e9a2a2`, `fc67d4e`).** Tạo booking xong chuyển thẳng tới trang thanh toán, thông báo "Đã giữ ghế"; nút E-Ticket chỉ hiện khi CONFIRMED. Báo "Đặt vé thành công!" khi chưa trả tiền, rồi bắt bấm thêm "Thanh toán ngay"; nút "Xem E-Ticket" hiện cả khi chưa trả tiền | `BookingCheckout.vue:369`; `BookingConfirmation.vue` |
| F-21 | Lưu hồ sơ báo thành công nhưng không lưu gì: FE gửi `displayName/phoneNumber/...`, BE nhận `fullName/phone/avatarUrl` và bỏ qua `null` | `pages/Profile.vue:89`; `UserProfileController.java:66` |
| F-22 | Nhãn tuổi luôn màu xanh: FE chỉ nhận `C13/C16/C18`, dữ liệu dùng `T13/T16/T18` | `components/movie/MovieCard.vue:62` |
| F-23 | Đồng hồ "Thời gian chọn" 5 phút chỉ chạy ở FE, ghế chưa được giữ; checkout không có đồng hồ. Khách chọn combo xong mới biết mất ghế | `pages/SeatSelection.vue`; `BookingCheckout.vue` |
| F-24 | Accessibility của sơ đồ ghế: ô 28px, chữ 9px, loại ghế chỉ phân biệt bằng màu, không có `aria-label`/`aria-pressed` | `SeatMap.vue` |
