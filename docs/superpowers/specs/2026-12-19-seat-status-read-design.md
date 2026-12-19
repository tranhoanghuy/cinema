# Phase B-read: Seat snapshot gồm ghế đang giữ + broadcast khi hold hết hạn (B4 + B5)

Roadmap: `docs/04-roadmap.md` B4, B5. Bug: B-27.

## Vấn đề

- **B-27:** `GET /showtimes/{id}/seats` chỉ đọc DB, nên ghế đang được giữ trong Redis hiện là AVAILABLE. Người dùng chọn ghế đó và chỉ thất bại khi checkout.
- Khi hold hết hạn (người dùng bỏ ngang), không có broadcast nào; các client khác vẫn thấy ghế HELD cho tới khi tải lại trang.
- Redis chạy `maxmemory-policy allkeys-lru`, nên khi đầy bộ nhớ có thể xóa key hold còn hạn.

## Thiết kế

### B4: snapshot

- `RedisSeatHoldAdapter.heldSeats(showtimeId, seatIds) -> Set<UUID>`: một lệnh `MGET`.
- `ShowtimeApplicationService.getSeatStatus` trả `List<SeatView>`:
  - DB khác AVAILABLE thì giữ nguyên trạng thái DB (BOOKED thắng key hold còn sót).
  - DB AVAILABLE và có hold thì `HELD`.
  - Redis lỗi thì dùng trạng thái DB và log cảnh báo.
- Không trả về bookingId của người giữ. Cấu trúc response không đổi.

### B5: hold hết hạn

- `SeatHoldExpiryListener` (`MessageListener`) đăng ký trên `__keyevent@*__:expired` qua `RedisMessageListenerContainer`.
- `RedisSeatHoldAdapter.parseSeatKey(key) -> Optional<SeatKey>`: định dạng key chỉ nằm ở một chỗ; key khác thì bỏ qua.
- `SeatReservationService.onHoldExpired(showtimeId, seatId)`:
  - Ghế đã bị giữ lại (key tồn tại) thì bỏ qua.
  - Ghế không còn AVAILABLE trong DB thì bỏ qua.
  - Còn lại thì broadcast AVAILABLE.
- Mỗi pod tự nhận sự kiện và broadcast cho client của mình, phù hợp với STOMP simple broker hiện tại (B-40).
- Hạn chế:
  - Notification là fire-and-forget; bị lỡ thì B4 và B6 bù lại.
  - Redis Cluster phát notification theo từng node, chưa xử lý.

### Hạ tầng

`docker-compose.yml`, Redis: thêm `--notify-keyspace-events Ex`; đổi `allkeys-lru` thành `noeviction`.

## Test

- `ShowtimeApplicationServiceTest`: HELD, BOOKED thắng key sót, Redis lỗi.
- `SeatReservationServiceTest`: `onHoldExpired` (broadcast, bị giữ lại, đã BOOKED, không tìm thấy ghế).
- `SeatHoldExpiryListenerTest`: key ghế, key khác, lỗi bị nuốt.
- `RedisSeatHoldAdapterKeyTest`: parse key.
- Testcontainers (skip khi không có Docker): `heldSeats`; listener nhận sự kiện expired thật.
