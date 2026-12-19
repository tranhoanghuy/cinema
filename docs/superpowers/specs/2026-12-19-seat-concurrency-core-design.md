# Phase B-core: Seat concurrency (B1 + B2 + B3)

Roadmap: `docs/04-roadmap.md` Phase B, mục B1–B3. Bug: B-07, B-08, B-09, B-28.

## Vấn đề

- **B-07:** `confirmSeats` UPDATE sang BOOKED không có `AND status = 'AVAILABLE'` và bỏ qua số dòng bị ảnh hưởng, nên ghế đã bán cho booking khác vẫn bị ghi đè.
- **B-08:** hold gồm GET từng key rồi mới SET NX từng key, không atomic. Gọi lại với cùng bookingId thì fail vì SET NX đụng chính key của mình.
- **B-09:** logic nằm trong method `@Transactional` của gRPC impl. Exception bị `catch` bên trong nên Spring không rollback. `onCompleted()` chạy trước commit. Redis bị xóa trước khi DB commit.
- **B-28:** release / force release theo kiểu GET rồi DEL (race), và broadcast AVAILABLE cho cả ghế mà booking khác đang giữ.
- `Showtime` có `@Version`; mỗi lần confirm đều giảm `availableSeats` trên cùng một dòng, nên các confirm đồng thời trong flash sale đụng optimistic lock và booking hợp lệ bị hủy.

## Ngoài phạm vi

B4 (`GET /seats` gộp HELD), B5 (broadcast khi hold hết hạn), B6 (FE), B7 (STOMP relay).

## Thiết kế

### `SeatReservationService` (mới, `application/`)

Chứa toàn bộ logic hold / confirm / release. `ShowtimeGrpcServiceImpl` chỉ đổi request/response, gọi service và bắt exception ở **ngoài** transaction.

- `hold(showtimeId, seatIds, bookingId, ttlSeconds) -> HoldOutcome` (`Held` | `Rejected(code, message, unavailableSeats)`): kiểm tra showtime tồn tại và đang bán, ghế tồn tại và chưa BOOKED trong DB, rồi gọi Lua hold. Thành công thì broadcast HELD. Không ghi DB nên không cần transaction.
- `confirm(showtimeId, seatIds, bookingId) -> Instant`:
  1. Redis: nếu có ghế đang bị booking **khác** giữ thì ném `BusinessException("SEATS_HELD_BY_ANOTHER")`. Ghế có hold đã hết hạn nhưng không ai giữ vẫn được confirm.
  2. Transaction DB (`TransactionTemplate`):
     - `markBooked`: `UPDATE ... SET status = BOOKED ... WHERE showtime_id = ? AND seat_id IN (?) AND status = AVAILABLE`.
     - Nếu `updated == n`: giảm `availableSeats` của showtime và trả về `true`.
     - Nếu `updated == 0` và `countBookedBy(bookingId) == n` (gọi lại sau khi đã thành công): trả về `false`, không giảm ghế lần nữa.
     - Trường hợp khác: ném `BusinessException("SEATS_NOT_AVAILABLE")`, rollback cả phần UPDATE đã chạy.
     - Gặp `OptimisticLockingFailureException` thì retry cả transaction, tối đa 3 lần.
  3. Sau khi commit: compare-and-delete hold Redis. Bước này lỗi thì chỉ log, vì DB là nguồn sự thật và hold sẽ hết hạn theo TTL. Chỉ broadcast BOOKED khi lần này thực sự đặt ghế (`true`).
- `release(...) -> List<UUID>` và `forceRelease(...) -> List<UUID>`: chỉ broadcast AVAILABLE cho các ghế thực sự được nhả.

### Redis (`RedisSeatHoldAdapter` + Lua trong `resources/redis/`)

- Key ghế: `cinetix:seat:{<showtimeId>}:<seatId>`. Reverse index: `cinetix:booking:<bookingId>:seats:{<showtimeId>}`. Phần `{showtimeId}` là hash tag: mọi key của một suất chiếu nằm cùng slot, điều kiện để chạy Lua trên Redis Cluster.
- `hold_seats.lua`: một lần kiểm tra mọi key; nếu có ghế do booking khác giữ thì trả danh sách xung đột và không SET gì (all-or-nothing). Không xung đột thì `SET ... PX ttl` cho tất cả, `SADD` vào index, gia hạn index. Gọi lại cùng bookingId thì chỉ gia hạn TTL.
- `release_seats.lua`: chỉ `DEL` key có value đúng bằng bookingId; trả về các ghế đã nhả.
- `force_release.lua`: `SMEMBERS` index rồi compare-and-delete từng ghế; xóa index.
- `seatsHeldByOthers(...)`: `MGET`, chỉ đọc. Không cần atomic vì guarded UPDATE trong DB là chốt cuối.

### Repository

- `SeatStatusJpaRepository.markBooked(sid, seatIds, bookingId, at)`: guarded UPDATE, trả về số dòng.
- `SeatStatusJpaRepository.countBookedBy(sid, seatIds, bookingId)`.

## Test

- `SeatReservationServiceTest` (Mockito, `TransactionTemplate` thật với mock `PlatformTransactionManager`):
  - Commit xảy ra trước khi xóa hold Redis và broadcast.
  - Ghế bị booking khác giữ thì từ chối, không đụng DB.
  - Số dòng lệch: rollback, không commit, không xóa hold, không broadcast.
  - Confirm lặp lại: thành công, không giảm ghế, không broadcast.
  - Optimistic lock: retry rồi thành công; vẫn lỗi sau 3 lần thì ném exception.
  - Xóa Redis lỗi sau khi commit vẫn trả thành công.
  - Hold: thành công, ghế đã BOOKED, ghế bị giữ, showtime không bán.
  - Release: chỉ broadcast các ghế thực sự được nhả.
- `ShowtimeGrpcServiceImplTest`: outcome / exception được map đúng sang response.
- Testcontainers (skip khi không có Docker):
  - `RedisSeatHoldAdapterTest`: 50 thread giữ cùng 1 ghế thì đúng 1 thành công; hai booking giữ hai bộ ghế chồng nhau thì không bao giờ cả hai thành công; hold all-or-nothing; gọi lại cùng booking; release / force release chỉ xóa hold của chính mình.
  - `SeatStatusJpaRepositoryTest`: `markBooked` bỏ qua ghế đã BOOKED; `countBookedBy`.

## Task

1. Repository: `markBooked`, `countBookedBy` + test Postgres.
2. Lua scripts + `RedisSeatHoldAdapter` mới + test Redis.
3. `SeatReservationService` + unit test (TDD).
4. `ShowtimeGrpcServiceImpl` gọi service, bỏ `@Transactional` + unit test.
5. Verify, cập nhật roadmap (B1–B3) và known bugs (B-07, B-08, B-09, B-28).
