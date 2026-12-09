# 05: Ôn phỏng vấn với project CineTix

> Mục tiêu: dùng project này để kể chuyện ở level **Senior Backend / Fullstack**.
> Nguyên tắc: **trung thực về những gì đã làm và chưa làm**. Senior được đánh giá qua khả năng nhìn ra trade-off và lỗ hổng, không phải qua việc "cái gì cũng có".

## 1. Pitch 60 giây

> "CineTix là hệ thống đặt vé xem phim theo kiến trúc microservices, gồm 11 service Spring Boot 3 / Java 21, frontend Vue 3. Phần khó nhất là **đặt vé khi nhiều người tranh cùng một ghế**:
> - Giữ ghế bằng Redis `SET NX` với TTL 10 phút, broadcast trạng thái ghế real-time qua STOMP.
> - Booking service làm **saga orchestrator**: giữ ghế, áp voucher, khởi tạo thanh toán qua gRPC, sau đó chờ event thanh toán từ RabbitMQ. Mỗi bước có compensation.
> - Event được publish bằng **transactional outbox** để không mất event khi DB commit thành công mà broker lỗi.
> - Hạ tầng: Keycloak OIDC, Resilience4j, Docker multi-stage, Helm/ArgoCD.
>
> Hiện tôi đang bổ sung test bằng Testcontainers và sửa một số vấn đề concurrency phát hiện khi tự review, ví dụ hold ghế chưa atomic."

## 2. Các chủ đề chính và cách trả lời

### 2.1 Saga orchestration vs choreography
- **Vì sao chọn orchestration:** luồng booking có nhiều bước và cần compensation theo đúng thứ tự. Một orchestrator giúp dễ trace và dễ đọc state machine; choreography sẽ khiến logic phân tán giữa nhiều service.
- **Trade-off:** orchestrator thành điểm tập trung logic và coupling. Choreography phù hợp hơn với các phản ứng độc lập, như ticket hay notification lắng nghe `BookingConfirmed` (project đang làm đúng như vậy).
- **Câu hỏi chắc chắn bị hỏi:** *"Service crash giữa `holdSeats` và `initiatePayment` thì sao?"*
  - Hiện tại: Redis TTL tự nhả ghế; booking có thể kẹt ở `SEATS_HELD` (bug B-18).
  - Câu trả lời tốt: lưu saga state sau **mỗi** bước, mỗi bước một transaction riêng; có recovery job quét saga bị kẹt để retry hoặc compensate; các bước gRPC đều idempotent (đã có idempotency key `bookingId-pay`).
- **Thứ tự các bước:** bước có thể đảo ngược được làm trước, bước không đảo ngược được (thu tiền) để cuối. Ví dụ trong project: voucher được *giữ chỗ* (redeem) ngay sau khi validate, và có compensation `voidVoucher`. Nếu đợi tới khi CONFIRMED mới redeem thì hai booking song song có thể cùng dùng một voucher, và booking thứ hai chỉ redeem thất bại *sau khi đã thu tiền*.
- **Kết quả không xác định:** redeem bị timeout thì không biết server đã redeem hay chưa. Vì vậy saga coi như thất bại và vẫn gọi void phòng hờ. Cách này an toàn vì void dựa theo bookingId và idempotent.
- **Payment đến muộn** (booking đã bị expiry job hủy rồi user mới thanh toán): đây là edge case kinh điển. Project xử lý bằng cách refund ngay khoản muộn, giữ nguyên trạng thái CANCELLED (vì ghế và voucher đã được nhả). Nếu refund lỗi thì để exception lan ra để message vào DLQ, **không bao giờ nuốt lỗi khi đang giữ tiền của khách**.
- *"Compensation fail (refund lỗi) thì sao?"* Đưa compensation vào outbox để retry với backoff, sau N lần thì chuyển `MANUAL_REVIEW` và alert. Không bao giờ "log rồi bỏ qua" (code hiện tại đang làm vậy, nên tự nêu ra).

### 2.2 Transactional Outbox
- **Vấn đề giải quyết:** dual-write. Ghi DB rồi publish broker không atomic với nhau.
- **Cách làm:** ghi `outbox_events` trong cùng transaction với aggregate. Relay poll mỗi 500ms, publish, mark PROCESSED, retry 5 lần rồi chuyển FAILED.
- **Đảm bảo:** at-least-once, nên **consumer bắt buộc idempotent** (bảng `processed_events` theo `messageId`; relay đã set `messageId`).
- **Polling vs CDC (Debezium):** polling đơn giản, không cần thêm hạ tầng, nhưng có độ trễ và tải DB. CDC đọc WAL nên độ trễ thấp, nhưng vận hành phức tạp hơn (Kafka Connect, replication slot).
- **Nhiều replica relay:** dùng `SELECT ... FOR UPDATE SKIP LOCKED`, hoặc leader election (ShedLock).
- **Ordering:** với RabbitMQ không đảm bảo thứ tự giữa các consumer. Nếu cần thì partition theo aggregateId (Kafka) hoặc dùng version check ở consumer.
- **Bài học thật để kể:** bug double-encode JSON (B-01). Converter của Spring AMQP serialize lại một String đã là JSON. Từ đó rút ra phải có integration test end-to-end cho event, không chỉ unit test.

### 2.3 Chống double-booking (câu hỏi kinh điển)

Các lớp phòng thủ, từ trên xuống:
1. **Redis hold:** `SET key bookingId NX EX 600`. Nhiều ghế thì dùng **Lua script** để all-or-nothing atomic (bản hiện tại chưa atomic, nên nói rõ cách sửa).
2. **DB là source of truth:** `UPDATE seat_status SET status='BOOKED' WHERE ... AND status='AVAILABLE'`, kiểm tra số dòng bị ảnh hưởng. Có thêm `UNIQUE(showtime_id, seat_id)`.
3. **Optimistic lock** `@Version` trên showtime (khi giảm `available_seats`) và booking (race giữa expiry job và payment callback).
4. **Ownership:** khi confirm phải chứng minh chính bookingId này đang giữ ghế (compare-and-delete bằng Lua).

**Guarded UPDATE và `@Version` (đã áp dụng cho voucher ở B-23):**

| | Guarded UPDATE (`UPDATE ... WHERE status='ACTIVE'`, kiểm tra số dòng bị ảnh hưởng) | Optimistic lock `@Version` |
|---|---|---|
| Phát hiện xung đột | Ngay tại câu lệnh, kết quả rõ ràng (0 hoặc 1 dòng) | Lúc flush hoặc commit, dưới dạng `OptimisticLockException` |
| Phù hợp khi | Chuyển trạng thái đơn giản, counter (`current_uses + 1 WHERE < max`) | Aggregate phức tạp, sửa nhiều field theo invariant của domain |
| Nhược điểm | Bỏ qua domain method; logic nằm trong câu SQL | Phải bắt exception và retry; khó map ra lỗi nghiệp vụ |
| Ví dụ trong project | Redeem/void voucher, tăng/giảm `current_uses` | `Booking`, `Payment`, `Showtime` |

Ý cần nói: kiểm tra trong code (`isUsable()`) chỉ để trả thông báo lỗi dễ hiểu. **Database mới là nơi thực thi tính atomic.** Đọc-rồi-ghi (`find → check → save`) luôn bị race condition.

**Không bao giờ tin giá từ client (A7):** client chỉ gửi *ý định* (ghế nào, combo nào, số lượng); server tự tính tiền từ nguồn đáng tin. Trong project, showtime-service trả giá ghế ngay trong response `HoldSeats`, nên không tốn thêm round-trip. Giá client gửi lên chỉ còn để hiển thị. Thiếu giá cho một ghế thì fail-closed (nhả ghế, báo lỗi) thay vì dùng giá client. Combo lấy giá qua REST từ cinema-service: chọn REST thay vì gRPC vì đây là đọc catalog đơn giản, endpoint đã có sẵn, không cần thêm proto. Giá combo được tính **trước** khi tạo booking và giữ ghế, nên combo sai bị từ chối mà không phải chạy compensation nào.

Các câu hỏi đào sâu thường gặp:
- *Vì sao không dùng `SELECT FOR UPDATE`?* Giữ lock DB trong suốt 10 phút chờ thanh toán là không thể. Redis TTL đóng vai một "lease".
- *Redis chết thì sao?* Hold mất, nhưng guard ở DB vẫn chặn được double-booking. Có thể nói thêm về Redlock và tranh luận an toàn của Martin Kleppmann (fencing token).
- *Vì sao không dùng Redisson lock?* Không cần lock mà cần lease có owner; `SET NX` + Lua là đủ và nhẹ hơn.
- *Flash sale 10k user?* Rate limit, queue ảo (waiting room), giảm tải cache cho seat map, chuyển STOMP sang broker relay, chạy k6 test.

### 2.4 Distributed transaction và tính nhất quán
- Không dùng 2PC/XA (blocking, coordinator thành single point of failure). Dùng saga + eventual consistency.
- Bẫy kinh điển trong code: **gọi gRPC trong DB transaction** (giữ connection lâu, rollback không hoàn tác được tác dụng phụ ở hệ thống khác), và **gửi response trước khi commit** (B-09). Nói được 2 bẫy này là điểm cộng senior.
- `@Transactional` + catch exception thì sẽ không rollback. Nhắc thêm proxy self-invocation.

### 2.5 gRPC vs REST vs messaging
- gRPC cho lời gọi đồng bộ nội bộ cần kết quả ngay (hold ghế, khởi tạo thanh toán): binary, có contract `.proto`, HTTP/2, có deadline.
- REST ở edge vì browser cần và để dễ debug.
- RabbitMQ cho các phản ứng async không cần chờ (ticket, notification, kết quả thanh toán).
- Versioning: thư mục `proto/.../v1`, routing key có hậu tố `.v1`.

### 2.6 Resilience4j
- Circuit Breaker + Retry + fallback trả về sealed result (`HoldResult`, `PaymentResult`) thay vì ném exception lan ra ngoài.
- **Thứ tự aspect:** mặc định Retry bọc ngoài Circuit Breaker. Fallback ở CB nuốt exception nên Retry không bao giờ chạy (B-20). Đây là chi tiết rất "senior" để kể.
- Retry chỉ an toàn khi thao tác idempotent (hold dùng cùng bookingId, payment có idempotency key).
- Thiếu: deadline gRPC, bulkhead.

### 2.7 Security
- OIDC Authorization Code + PKCE ở SPA. Token giữ trong memory, không để trong localStorage (chống XSS đọc token).
- Resource server ở mỗi service xác thực JWT RS256 qua JWKS (có cache key).
- **Tự nhận lỗ hổng:** gateway chưa validate JWT; config "mọi GET public"; thiếu ownership check (IDOR); webhook không có chữ ký; giá do client gửi. Nêu cách sửa ở mục C của roadmap.
- Defense in depth: gateway chặn sớm, service vẫn tự validate (zero trust). Service-to-service có thể dùng mTLS (Istio) hoặc client-credentials token.
- Phân quyền theo role từ `realm_access.roles` (cần JWT converter riêng).

### 2.8 DDD và hexagonal
- Booking: aggregate root bảo vệ invariant (transition hợp lệ), value object dạng record (`BookingId`, `Money`), domain event đăng ký trong aggregate rồi được publish qua outbox port.
- Port inbound (use case) và port outbound (`ShowtimePort`, `PaymentPort`…) giúp test saga bằng mock và đổi adapter dễ dàng.
- **Tự nhận:** domain entity vẫn gắn annotation JPA (đánh đổi thực dụng); orchestrator import thẳng entity của infrastructure (rò rỉ layer); các service CRUD (movie, cinema) cố tình để đơn giản. Đây là quyết định hợp lý: không phải bounded context nào cũng cần DDD đầy đủ (core vs supporting subdomain).

### 2.9 Data
- Database-per-service: không join chéo service. Booking lưu snapshot (seat code, giá) tại thời điểm đặt.
- Event-carried state transfer: ticket cần movie title thì đưa thẳng vào event, không gọi ngược lại (đây là hướng sửa cho B-17).
- CQRS: write model `bookings` + read model `booking_read_model` được cập nhật bởi projector (đang làm dở). Giải thích khi nào CQRS đáng làm và khi nào là over-engineering.
- Index: `UNIQUE(showtime_id, seat_id)`, index GIN tsvector cho search phim (nhưng query hiện dùng LIKE, nên sửa).

### 2.10 Real-time (fullstack)
- STOMP over SockJS: client nhận snapshot qua REST, sau đó nhận delta qua `/topic/showtime/{id}/seats`.
- Vấn đề: mất message khi reconnect, nên refetch snapshot và đánh version/timestamp. Simple broker không scale được, nên dùng broker relay (RabbitMQ STOMP plugin) hoặc Redis pub/sub. STOMP cần auth (`ChannelInterceptor` đọc JWT ở frame CONNECT).
- Countdown phía client chỉ để hiển thị; server mới là nơi quyết định (TTL Redis, `expiresAt`).

### 2.11 Frontend (cho vị trí fullstack)
- Vue 3 Composition API, Pinia, composables (`useSeatMap`, `useCountdown`), TS strict.
- Router guard chờ Keycloak init xong, rồi redirect login có kèm return URL.
- Có thể đưa ra để bàn: persist state khi redirect OAuth, quản lý lỗi tập trung (ApiError giữ HTTP status), TanStack Query để cache/retry, test bằng Vitest/Playwright (hiện chưa có).

### 2.12 DevOps
- Dockerfile: layered jar giúp tận dụng cache layer (dependency ít thay đổi, code thay đổi nhiều), JRE alpine, user non-root, `MaxRAMPercentage`.
- Helm generic chart dùng cho 11 service. HPA + PDB + readOnlyRootFilesystem.
- GitOps: tag → CI build image → bump chart → ArgoCD sync. `ignoreDifferences replicas` để không đánh nhau với HPA.
- Biết chỉ ra: secret nên dùng SealedSecrets / External Secrets; dùng tag image theo SHA thay vì `latest`.

## 3. Câu hỏi interviewer có thể đặt (tự luyện trả lời)

1. Vẽ lại luồng đặt vé và chỉ ra chỗ có thể mất tiền của khách.
2. Event bị gửi hai lần thì hệ thống xử lý thế nào? Event đến sai thứ tự (`failed` đến trước `completed`) thì sao?
3. Vì sao TTL hold là 10 phút? Hold hết hạn đúng lúc payment vừa xong thì sao?
4. Booking-service có 3 replica: expiry job và outbox relay chạy thế nào để không trùng?
5. Làm sao trace một request lỗi đi qua 5 service? (correlation id, OTel)
6. Test saga thế nào? Test concurrency thế nào?
7. Khi nào bạn **không** chọn microservices cho project này? (Trả lời thật: với team nhỏ thì modular monolith + Spring Modulith hợp lý hơn; project này chọn microservices vì mục đích học.)
8. Làm sao migrate schema không downtime? (expand–contract, Flyway, backward-compatible)
9. Rate limit đang theo IP: đứng sau proxy hoặc NAT thì có vấn đề gì?
10. JWT bị lộ thì làm gì? (TTL ngắn, refresh rotation, revoke qua Keycloak session)
11. Vì sao RabbitMQ mà không phải Kafka?
    - RabbitMQ: routing linh hoạt, phù hợp task/command, volume vừa phải.
    - Kafka: log có thể replay, ordering theo partition, throughput cao. Phù hợp hơn nếu làm CDC hoặc event sourcing.
12. Payment provider gọi webhook hai lần, hoặc gọi webhook trước khi `initiatePayment` kịp trả về thì sao?

## 4. Điểm yếu nên tự nêu trước (và cách diễn đạt)

| Điểm yếu | Cách nói |
|---|---|
| 0 test | "Giai đoạn đầu tôi ưu tiên khung kiến trúc. Khi tự review, tôi phát hiện bug double-encode mà unit test không bắt được, nên hiện đang bổ sung integration test bằng Testcontainers cho saga." |
| README nói nhiều hơn code | Sửa README trước khi đưa link repo cho nhà tuyển dụng. Không để interviewer tự phát hiện. |
| CQRS / Debezium / OTel chưa làm | Nói rõ là "planned", giải thích vì sao và khi nào cần. Biết lý do quan trọng hơn là đã làm. |
| Hold ghế chưa atomic | Kể lại như một bài học review: phát hiện race, sửa bằng Lua + guard ở DB. |

## 5. Checklist trước khi đi phỏng vấn
- [ ] Hoàn thành Phase A và B trong `04-roadmap.md`.
- [ ] README khớp với code; có ảnh hoặc GIF demo hai tab chọn ghế real-time.
- [ ] Có 1 sơ đồ saga và 1 sơ đồ chống double-booking, tự vẽ lại được trên bảng trắng.
- [ ] Thuộc số liệu từ k6 (nếu đã chạy).
- [ ] Commit message rõ nghĩa (hiện là `"4th"`, `"5th"`, nhà tuyển dụng sẽ xem git log).
