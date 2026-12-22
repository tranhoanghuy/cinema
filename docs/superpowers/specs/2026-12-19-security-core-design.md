# Phase C-core: Xác thực và phân quyền (C1–C3)

Roadmap: `docs/04-roadmap.md` C1, C2, C3. Bug: B-11, B-12, B-13, B-14, B-15, B-25.

## Vấn đề

- **B-11:** gateway `anyExchange().permitAll()`, không kiểm tra JWT.
- **B-12:** `JwtSecurityConfig` cho mọi GET đi qua không cần token. Endpoint gọi `jwt.getSubject()` bị NPE; payment, ticket, user lộ dữ liệu.
- **B-13:** role đọc từ claim `roles`, trong khi Keycloak để ở `realm_access.roles`, nên `hasRole('ADMIN')` luôn sai.
- **B-14, B-15:** không kiểm tra quyền sở hữu ticket, payment, conversation; `validate` ticket không cần role; `GET /users/{id}` lộ PII.
- **B-25:** `GlobalExceptionHandler` không được nạp, nên mọi `BusinessException` thành 500. Handler còn bắt `Exception`, nên nếu chỉ bật lên thì lỗi 403 từ `@PreAuthorize` sẽ thành 500.

## Thiết kế

### C2: `cinetix-security`

- `cinetix.security.public-paths`: danh sách `"[METHOD ]/pattern"`, ví dụ `GET /api/v1/movies/**` hoặc `/ws/**`. Mỗi service tự khai báo.
- Luôn public: `/actuator/health/**`, `/actuator/prometheus` (gateway không route `/actuator`).
- Mọi request khác phải có JWT hợp lệ.
- Role lấy từ `realm_access.roles` và chuyển thành `ROLE_<role>`.
- `SecurityExceptionAdvice` (ưu tiên cao nhất): `AccessDeniedException` trả 403 theo định dạng `ApiResponse`.
- `CurrentUser`: `id()`, `hasRole()`, `requireOwnerOr(ownerId, resource, roles...)`. Người khác thì ném `ResourceNotFoundException` (404, không lộ việc ID có tồn tại).
- Cấu hình chuyển thành `@AutoConfiguration`, chỉ chạy với ứng dụng servlet.

### B-25: `cinetix-common`

`GlobalExceptionHandler` được đăng ký qua `AutoConfiguration.imports` (chỉ servlet).

### C1: gateway

- `oauth2ResourceServer().jwt()`.
- Public: GET `/api/v1/movies/**`, `/api/v1/cinemas/**`, `/api/v1/showtimes/**`, `/api/v1/promotions`; mọi method trên `/ws/**`.
- Còn lại phải có token. Phân quyền chi tiết do từng service làm.

### C3: quyền sở hữu

Role: CUSTOMER, STAFF, ADMIN.

| Endpoint | Quy tắc |
|---|---|
| `GET /bookings/{id}` | chủ sở hữu hoặc ADMIN |
| `GET /payments/{id}`, `/payments/booking/{id}` | chủ sở hữu hoặc ADMIN |
| `GET /tickets/booking/{id}` | chủ sở hữu hoặc ADMIN |
| `GET /conversations/{id}/messages`, `PATCH /conversations/{id}/close` | chủ sở hữu, STAFF hoặc ADMIN |
| `POST /tickets/{id}/validate` | STAFF hoặc ADMIN |
| `GET /users/{id}` | ADMIN |

### Public path theo service

| Service | Public |
|---|---|
| movie | `GET /api/v1/movies/**` |
| cinema | `GET /api/v1/cinemas/**` (booking gọi `/combos` không kèm token) |
| showtime | `GET /api/v1/showtimes/**`, `/ws/**` |
| promotion | `GET /api/v1/promotions` |
| chat | `/ws/**` (giữ như hiện tại; xác thực STOMP để sau) |
| identity, booking, payment, ticket | không có |

## Ngoài phạm vi

- HMAC cho webhook payment (C4); trước mắt chỉ yêu cầu đăng nhập.
- Kiểm tra `iss`/`aud` của JWT (làm cùng C5).
- Xác thực STOMP cho chat.

## Test

- Lib: `ApplicationContextRunner` và MockMvc với `jwt()`; public path, 401, 403, đọc role, `CurrentUser`.
- Gateway: `WebTestClient` với `mockJwt()`.
- Controller: chủ sở hữu, người khác và admin cho từng dòng trong bảng.
