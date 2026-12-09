# CineTix — Online Movie Ticketing Platform

> Nền tảng đặt vé xem phim trực tuyến theo kiến trúc Microservices, tương tự CGV/Galaxy/BHD.  
> Cho phép người dùng duyệt phim, chọn rạp, chọn ghế real-time, thanh toán, nhận vé QR và chat với support.
>
> README này mô tả **hệ thống như code hiện tại**. Audit chi tiết, danh sách bug (B-xx) và roadmap nằm trong [`docs/`](docs/README.md). Chỗ nào chưa làm được đánh dấu ⚠️.

---

## Mục lục

- [Tổng quan](#tổng-quan)
- [Tech Stack](#tech-stack)
- [Kiến trúc hệ thống](#kiến-trúc-hệ-thống)
- [Danh sách Microservices](#danh-sách-microservices)
- [Luồng hệ thống chi tiết](#luồng-hệ-thống-chi-tiết)
  - [Luồng đặt vé (Booking Saga)](#luồng-đặt-vé-booking-saga)
  - [Luồng xác thực (Auth Flow)](#luồng-xác-thực-auth-flow)
  - [Luồng real-time chọn ghế](#luồng-real-time-chọn-ghế)
  - [Luồng Event-Driven (Outbox → RabbitMQ)](#luồng-event-driven-outbox--rabbitmq)
  - [Luồng bù trừ lỗi (Compensation Flow)](#luồng-bù-trừ-lỗi-compensation-flow)
- [Cơ sở dữ liệu](#cơ-sở-dữ-liệu)
- [API Endpoints](#api-endpoints)
- [Cài đặt & Chạy local](#cài-đặt--chạy-local)
- [Biến môi trường](#biến-môi-trường)
- [Cấu trúc thư mục](#cấu-trúc-thư-mục)

---

## Tổng quan

**CineTix** là hệ thống đặt vé xem phim online end-to-end được xây dựng theo kiến trúc **Microservices** với **11 services** độc lập. Hệ thống áp dụng các pattern hiện đại:

| Pattern | Áp dụng tại |
|---------|------------|
| **Saga Orchestration** | Booking flow: hold seats → (validate + redeem voucher) → payment → confirm, có compensation |
| **Transactional Outbox** | Booking, Payment, Showtime: event ghi cùng transaction, relay poll 500ms publish lên RabbitMQ |
| **Idempotent Consumer (Inbox)** | Booking, Ticket, Notification: bảng `processed_events`, dedupe theo `messageId` |
| **Dead Letter Queue** | Mỗi queue consumer có DLQ qua exchange `cinetix.dlx` |
| **Database per Service** | Mỗi service một database riêng (chung 1 instance PostgreSQL khi chạy local) |
| **Circuit Breaker + Retry** | gRPC calls từ Booking tới Showtime, Payment, Promotion (Resilience4j) |
| **Atomic seat hold (Redis `SET NX EX`)** | Giữ ghế TTL 10 phút |
| **Guarded UPDATE** | Promotion: redeem/void voucher và đếm lượt dùng race-safe |
| **Server-side pricing** | Giá ghế lấy từ Showtime (`HoldSeats`), giá combo lấy từ Cinema; giá client gửi lên bị bỏ qua |
| **Hexagonal + DDD Tactical** | Booking Service: Aggregate, Value Object, Domain Event, port/adapter |

> ⚠️ Chưa có: CQRS thật (bảng `booking_read_model` có nhưng chưa dùng), movie cache (`@Cacheable`), auth ở gateway/gRPC/STOMP.

---

## Tech Stack

### Backend
| Layer | Technology |
|-------|-----------|
| Language | Java 21 |
| Framework | Spring Boot 3.3.4, Spring Cloud 2023.0.3 |
| Build | Maven Wrapper (`./mvnw`), multi-module |
| Sync IPC | gRPC (grpc-spring-boot-starter) |
| Async IPC | RabbitMQ 3.13 (topic exchange) |
| API Gateway | Spring Cloud Gateway (REST/HTTP) |
| Real-time | WebSocket STOMP over SockJS |

### Data
| Layer | Technology |
|-------|-----------|
| Database | PostgreSQL 16 (database-per-service) |
| Cache / Lock | Redis 7 |
| Migration | Flyway |
| Resilience | Resilience4j (Circuit Breaker, Retry) |

### Security
| Component | Technology |
|-----------|-----------|
| Identity Provider | Keycloak 25 (OAuth2 / OIDC) |
| Token | JWT RS256 |
| Service Auth | Spring Security Resource Server |

### Frontend
| Layer | Technology |
|-------|-----------|
| Framework | Vue 3 + Vite |
| State | Pinia |
| HTTP | Axios + JWT interceptor |
| Auth | keycloak-js |
| Styles | Tailwind CSS |
| Real-time | STOMP client (WebSocket) |

### Infrastructure
| Component | Technology |
|-----------|-----------|
| Containers | Docker + Docker Compose |
| Orchestration | Kubernetes + Helm |
| GitOps | ArgoCD |
| Monitoring | Prometheus + Grafana |
| Ingress | ⚠️ Chưa có (chart chưa có Ingress/TLS) |

---

## Kiến trúc hệ thống

```mermaid
graph TB
    subgraph CLIENT["Client Layer"]
        B["🌐 Browser\n(Vue 3 + Vite)\nPort: 3000"]
    end

    subgraph GATEWAY["API Gateway Layer"]
        GW["🔀 API Gateway\n(Spring Cloud Gateway)\nPort: 8080\n• Rate Limiting 50 req/s (burst 100)\n• CORS\n• Routing\n⚠️ không kiểm tra JWT"]
    end

    subgraph AUTH["Identity & Auth"]
        KC["🔐 Keycloak\n(OAuth2/OIDC)\nPort: 8180\nRealm: cinetix"]
    end

    subgraph SERVICES["Microservices Layer"]
        direction TB
        IS["👤 Identity Service\nPort: 8081\nDB: identity_db"]
        MS["🎬 Movie Service\nPort: 8084\nDB: movie_db"]
        CS["🏟️ Cinema Service\nPort: 8085\nDB: cinema_db\n(rạp, phòng, ghế, combo)"]
        SS["🪑 Showtime Service\nPort: 8083\nDB: showtime_db\n+ Redis Seat Hold\ngRPC: 9083"]
        BS["📋 Booking Service\nPort: 8082\nDB: booking_db\n[SAGA Orchestrator]"]
        PS["💳 Payment Service\nPort: 8086\nDB: payment_db\ngRPC: 9086"]
        PROS["🎟️ Promotion Service\nPort: 8088\nDB: promotion_db\ngRPC: 9088"]
        TS["🎫 Ticket Service\nPort: 8087\nDB: ticket_db"]
        NS["📧 Notification Service\nPort: 8089\nDB: notif_db"]
        CHS["💬 Chat Service\nPort: 8090\nDB: chat_db"]
    end

    subgraph INFRA["Infrastructure Layer"]
        RMQ["🐇 RabbitMQ\nTopic Exchange: cinetix.events\nPort: 5672"]
        REDIS["🔴 Redis\nSeat Hold TTL (SET NX EX)\nRate limit counter\nPort: 6379"]
        PG["🐘 PostgreSQL 16\n10 service DB + keycloak_db\nPort: 5432"]
    end

    subgraph OBS["Observability"]
        PROM["📊 Prometheus\nMetrics Collection"]
        GRAF["📈 Grafana\nDashboards\nPort: 3001"]
    end

    B -- "HTTPS REST /api/v1/*" --> GW
    B -- "OAuth2 PKCE Login" --> KC
    B -- "SockJS + STOMP\n/ws/showtime/ws" --> GW
    B -- "SockJS + STOMP\n/ws/chat/**" --> GW

    GW -- "Route /api/v1/users/*" --> IS
    GW -- "Route /api/v1/movies/*" --> MS
    GW -- "Route /api/v1/cinemas/*" --> CS
    GW -- "Route /api/v1/showtimes/*" --> SS
    GW -- "Route /api/v1/bookings/*" --> BS
    GW -- "Route /api/v1/payments/*" --> PS
    GW -- "Route /api/v1/promotions/*" --> PROS
    GW -- "Route /api/v1/tickets/*" --> TS
    GW -- "Route /api/v1/conversations/*" --> CHS
    GW -- "Route /ws/showtime/** (StripPrefix=2)" --> SS
    GW -- "Route /ws/chat/**" --> CHS

    BS -- "gRPC: HoldSeats\nReleaseSeats\nConfirmSeats" --> SS
    BS -- "gRPC: InitiatePayment\nRefundPayment" --> PS
    BS -- "gRPC: ValidateVoucher\nRedeemVoucher\nVoidVoucher" --> PROS
    BS -- "REST: GET /api/v1/cinemas/combos\n(giá combo)" --> CS

    BS -- "Publish Events\n(Outbox Pattern)" --> RMQ
    PS -- "Publish Events\n(Outbox Pattern)" --> RMQ

    RMQ -- "booking.events.#" --> TS
    RMQ -- "booking.events.#" --> NS
    RMQ -- "payment.events.#" --> BS

    SS -- "STOMP push /topic/showtime/{id}/seats\n(simple broker, không qua RabbitMQ)" --> B

    SS -- "Seat Hold TTL (SET NX EX)" --> REDIS
    GW -- "Rate Limit Counter" --> REDIS

    IS --> PG
    MS --> PG
    CS --> PG
    SS --> PG
    BS --> PG
    PS --> PG
    PROS --> PG
    TS --> PG
    NS --> PG
    CHS --> PG

    PROM -- "Scrape /actuator/prometheus" --> SERVICES
    GRAF --> PROM

    style CLIENT fill:#e3f2fd
    style GATEWAY fill:#fff3e0
    style AUTH fill:#fce4ec
    style SERVICES fill:#e8f5e9
    style INFRA fill:#f3e5f5
    style OBS fill:#fff8e1
```

---

## Danh sách Microservices

Port trong bảng là port **bên trong container** (cũng là port khi chạy local bằng `spring-boot:run`). Cột "Host (compose)" chỉ ghi khi docker-compose map ra port khác.

| Service | Port REST | Port gRPC | Host (compose) | Database | Vai trò |
|---------|-----------|-----------|----------------|----------|---------|
| **api-gateway** | 8080 | — | | Redis | Định tuyến, rate limit theo IP, CORS |
| **identity-service** | 8081 | — | | identity_db | Hồ sơ người dùng, tự tạo từ JWT claims |
| **movie-service** | 8084 | — | | movie_db | Danh mục phim |
| **cinema-service** | 8085 | — | 18085 | cinema_db | Rạp, phòng chiếu, sơ đồ ghế, combo (nguồn giá combo) |
| **showtime-service** | 8083 | 9083 | | showtime_db | Suất chiếu, seat hold Redis, WebSocket, nguồn giá ghế |
| **booking-service** | 8082 | ⚠️ 9082 (khai báo, chưa có gRPC server) | | booking_db | **Saga Orchestrator**, Outbox, Inbox |
| **payment-service** | 8086 | 9086 | | payment_db | Thanh toán (PSP giả lập), refund, webhook |
| **promotion-service** | 8088 | 9088 | | promotion_db | Khuyến mãi, voucher (redeem/void race-safe) |
| **ticket-service** | 8087 | — | 18086 | ticket_db | Tạo vé QR (1 vé/ghế), validate tại rạp |
| **notification-service** | 8089 | — | | notif_db | Email xác nhận đặt vé (⚠️ chưa có REST dù gateway có route) |
| **chat-service** | 8090 | — | ⚠️ 8099 | chat_db | Chat real-time khách hàng & support |

> ⚠️ chat-service chạy ở 8090 (gateway cũng trỏ 8090) nhưng compose map `8099:8099`, nên gọi thẳng từ host không được; đi qua gateway thì vẫn chạy.

---

## Luồng hệ thống chi tiết

### Luồng đặt vé (Booking Saga)

> Đây là luồng phức tạp nhất, áp dụng **Saga Orchestration Pattern**. Booking Service là orchestrator, gọi các service khác qua gRPC (sync) và nhận kết quả thanh toán qua RabbitMQ (async).

```mermaid
sequenceDiagram
    actor User as 👤 User
    participant FE as 🌐 Frontend
    participant GW as 🔀 API Gateway
    participant BS as 📋 Booking Service
    participant CS as 🏟️ Cinema Service
    participant SS as 🪑 Showtime Service
    participant PROS as 🎟️ Promotion Service
    participant PS as 💳 Payment Service
    participant RMQ as 🐇 RabbitMQ
    participant TS as 🎫 Ticket Service
    participant NS as 📧 Notification Service
    participant REDIS as 🔴 Redis

    Note over User,REDIS: ═══ PHASE 1: KHỞI TẠO ĐẶT VÉ ═══

    User->>FE: Chọn phim → rạp → suất chiếu → ghế → combo → voucher
    FE->>GW: POST /api/v1/bookings\n{showtimeId, seats[], combos[{comboId, quantity}], voucherCode?}
    GW->>BS: Route (service tự validate JWT)

    opt Có combo
        BS->>CS: REST GET /api/v1/cinemas/combos
        CS-->>BS: Bảng giá combo đang bán
        Note over BS: Combo không tồn tại → COMBO_NOT_AVAILABLE\n(chưa tạo gì, không cần compensation)
    end

    Note over BS: Tạo Booking aggregate\nStatus: INITIATED, expires = now + 10 phút\n+ saga_states + outbox (cùng transaction)

    Note over User,REDIS: ═══ PHASE 2: GIỮ GHẾ ═══

    BS->>SS: gRPC HoldSeats(seatIds, TTL=600s)
    SS->>REDIS: SET NX EX cinetix:seat:{showtimeId}:{seatId} = bookingId
    REDIS-->>SS: OK
    SS-->>FE: STOMP push: ghế → HELD (mọi client đang xem)
    SS-->>BS: HeldSeats + giá từng ghế (unit_price từ DB)
    Note over BS: Thay giá ghế client gửi bằng giá server\nStatus: SEATS_HELD

    Note over User,REDIS: ═══ PHASE 3: VOUCHER (tuỳ chọn) ═══

    opt Có voucherCode
        BS->>PROS: gRPC ValidateVoucher(code, amount theo giá server)
        PROS-->>BS: Valid + discountAmount
        Note over BS: finalAmount = ghế + combo - discount\nStatus: VOUCHER_APPLIED
        BS->>PROS: gRPC RedeemVoucher (giữ chỗ voucher ngay)
        Note over PROS: UPDATE ... WHERE status='ACTIVE'\n+ current_uses < max_uses (atomic)
        PROS-->>BS: Redeemed / Rejected
    end

    Note over User,REDIS: ═══ PHASE 4: KHỞI TẠO THANH TOÁN ═══

    BS->>PS: gRPC InitiatePayment(bookingId, finalAmount, method)
    PS-->>BS: {paymentId, paymentUrl}
    Note over BS: Status: PAYMENT_PENDING

    BS-->>GW: 202 Accepted {bookingId, paymentUrl, expiresAt}
    GW-->>FE: Response
    Note over FE: ⚠️ Chưa có trang thanh toán thật,\ntrang Confirmation poll trạng thái mỗi 3s

    Note over User,REDIS: ═══ PHASE 5: THANH TOÁN (PSP giả lập) ═══

    PS->>PS: POST /api/v1/payments/{id}/confirm (webhook giả lập)\n⚠️ chưa có PSP secret/chữ ký
    Note over PS: Payment COMPLETED\nOutbox: payment.events.completed.v1

    Note over User,REDIS: ═══ PHASE 6: XỬ LÝ SAU THANH TOÁN (ASYNC) ═══

    PS-->>RMQ: Relay publish payment.events.completed.v1
    RMQ->>BS: Queue booking-svc.payment.events
    Note over BS: Inbox: bỏ qua nếu messageId đã xử lý

    alt Booking đang PAYMENT_PENDING
        BS->>SS: gRPC ConfirmSeats(seatIds, bookingId)
        SS->>REDIS: DEL hold keys, seat_status = BOOKED
        SS-->>BS: OK
        Note over BS: Status: CONFIRMED\nOutbox: booking.events.confirmed.v1
    else Booking đã CANCELLED/FAILED (payment đến muộn)
        BS->>PS: gRPC RefundPayment(finalAmount)
    else Booking đã CONFIRMED
        Note over BS: Event trùng → bỏ qua
    end

    Note over User,REDIS: ═══ PHASE 7: PHÁT SINH VÉ & THÔNG BÁO (ASYNC) ═══

    BS-->>RMQ: Relay publish booking.events.confirmed.v1
    RMQ->>TS: Queue ticket-svc.booking.events
    Note over TS: Tạo 1 ticket + QR cho mỗi ghế\nStatus: ACTIVE
    RMQ->>NS: Queue notification-svc.events
    NS->>User: 📧 Email xác nhận (plain text)

    Note over User,REDIS: ═══ PHASE 8: SỬ DỤNG VÉ ═══

    User->>GW: GET /api/v1/tickets/my
    GW->>TS: Route
    TS-->>User: Danh sách vé + QR codes

    User->>GW: POST /api/v1/tickets/{id}/validate (quét QR tại rạp)
    GW->>TS: Route
    Note over TS: ACTIVE → USED, ghi used_at
    TS-->>User: ✅ Vào rạp OK
```

---

### Luồng xác thực (Auth Flow)

```mermaid
sequenceDiagram
    actor User as 👤 User
    participant FE as 🌐 Frontend (Vue 3)
    participant KC as 🔐 Keycloak
    participant GW as 🔀 API Gateway
    participant IS as 👤 Identity Service
    participant SVC as ⚙️ Any Microservice

    Note over User,SVC: ═══ ĐĂNG NHẬP LẦN ĐẦU ═══

    User->>FE: Click "Đăng nhập"
    FE->>KC: Redirect OAuth2 Authorization\n(PKCE flow, realm=cinetix)
    User->>KC: Nhập username/password
    KC-->>FE: Authorization Code
    FE->>KC: Exchange Code → Tokens\n(access_token, refresh_token, id_token)
    Note over FE: keycloak-js (check-sso, PKCE S256)\nToken trong memory (Pinia auth store)\nsetInterval refresh mỗi 30s

    Note over User,SVC: ═══ GỌI API ═══

    FE->>GW: HTTP Request\nHeader: Authorization: Bearer {JWT}
    Note over GW: ⚠️ Gateway không kiểm tra JWT\n(anyExchange().permitAll()), chỉ forward
    GW->>SVC: Forward request + JWT
    SVC->>KC: Lấy public key (jwk-set-uri, cache)
    SVC->>SVC: Spring Security Resource Server:\nverify chữ ký RS256, lấy user_id từ sub\nMọi GET là public, còn lại cần authenticated

    alt Lần đầu truy cập Identity Service
        SVC->>IS: GET /api/v1/users/me
        Note over IS: User chưa có profile\nAuto-create từ JWT claims\n(email, full_name)
        IS-->>SVC: User profile created
    end

    SVC-->>FE: Response data

    Note over User,SVC: ═══ TOKEN HẾT HẠN ═══

    FE->>KC: POST /realms/cinetix/protocol/openid-connect/token\n(grant_type=refresh_token)
    KC-->>FE: New access_token
    Note over FE: Axios interceptor tự động\nretry request với token mới
```

---

### Luồng real-time chọn ghế

```mermaid
sequenceDiagram
    actor UserA as 👤 User A
    participant FE_A as 🌐 Frontend A
    participant FE_B as 🌐 Frontend B
    participant GW as 🔀 API Gateway
    participant BS as 📋 Booking Service
    participant SS as 🪑 Showtime Service
    participant REDIS as 🔴 Redis

    Note over FE_A,REDIS: ═══ KẾT NỐI WEBSOCKET ═══

    FE_A->>GW: SockJS /ws/showtime/ws
    FE_B->>GW: SockJS /ws/showtime/ws
    GW->>SS: StripPrefix=2 → /ws (SockJS + STOMP)
    Note over SS: 2 client subscribe\n/topic/showtime/{id}/seats\n(simple broker in-memory)

    Note over FE_A,REDIS: ═══ TẢI SƠ ĐỒ GHẾ ═══

    FE_A->>GW: GET /api/v1/showtimes/{id}/seats
    GW->>SS: Route
    SS-->>FE_A: AVAILABLE / BOOKED / UNAVAILABLE (đọc DB)
    Note over SS: ⚠️ HELD chỉ có trong Redis, nên client mới vào\nthấy ghế đang được giữ là AVAILABLE

    Note over FE_A,REDIS: ═══ USER A ĐẶT VÉ ═══

    UserA->>FE_A: Chọn ghế A1, A2 → Đặt vé
    FE_A->>GW: POST /api/v1/bookings
    GW->>BS: Route
    BS->>SS: gRPC HoldSeats([A1, A2], bookingId)
    SS->>REDIS: SET NX EX từng ghế (TTL 600s)\n+ reverse index theo booking
    SS-->>FE_A: STOMP push {A1, A2: HELD}
    SS-->>FE_B: STOMP push {A1, A2: HELD}
    Note over FE_B: A1, A2 hiển thị đang được giữ

    Note over FE_A,REDIS: ═══ HẾT HẠN THANH TOÁN (10 PHÚT) ═══

    Note over BS: BookingExpiryJob (booking-service) chạy mỗi 60s\nlấy booking PAYMENT_PENDING đã hết hạn
    BS->>SS: gRPC ReleaseSeats
    SS->>REDIS: DEL hold keys
    SS-->>FE_A: STOMP push {A1, A2: AVAILABLE}
    SS-->>FE_B: STOMP push {A1, A2: AVAILABLE}
```

> ⚠️ Simple broker chạy in-memory nên chưa scale được qua nhiều replica showtime-service (cần relay STOMP qua RabbitMQ). STOMP chưa có auth.

---

### Luồng Event-Driven (Outbox → RabbitMQ)

```mermaid
flowchart TD
    subgraph BS_TX["Booking Service - Database Transaction"]
        direction LR
        AGG["📦 Booking Aggregate\n.confirm()"] -->|"same TX"| OUTBOX["📤 outbox_events\nstatus: PENDING\npayload: JSON"]
        AGG -->|"same TX"| BOOKING_DB["bookings\nstatus: CONFIRMED"]
    end

    subgraph RELAY["Outbox Relay (@Scheduled 500ms)"]
        POLL["🔄 Lấy tối đa 100 event PENDING"] --> PUB["📡 Publish raw JSON bytes\nexchange: cinetix.events\nrouting key = eventType\nmessageId = outbox id"]
        PUB --> MARK["✅ PROCESSED\nhoặc ❌ FAILED sau 5 lần lỗi"]
    end

    subgraph RMQ_ROUTING["RabbitMQ"]
        EXCHANGE["🐇 cinetix.events (topic)"]
        Q1["ticket-svc.booking.events\nbinding: booking.events.#"]
        Q2["notification-svc.events\nbinding: booking.events.#"]
        Q3["booking-svc.payment.events\nbinding: payment.events.#"]
        DLX["☠️ cinetix.dlx → *.dlq\n(message bị nack)"]
    end

    subgraph CONSUMERS["Consumers (manual ack + inbox processed_events)"]
        TS_HANDLER["🎫 Ticket Service\n→ Tạo QR tickets"]
        NS_HANDLER["📧 Notification Service\n→ Gửi email"]
        BS_HANDLER["📋 Booking Service\n→ onPaymentConfirmed / onPaymentFailed"]
    end

    OUTBOX --> RELAY
    RELAY --> EXCHANGE
    EXCHANGE --> Q1 --> TS_HANDLER
    EXCHANGE --> Q2 --> NS_HANDLER
    EXCHANGE --> Q3 --> BS_HANDLER
    Q1 -. nack .-> DLX
    Q2 -. nack .-> DLX
    Q3 -. nack .-> DLX

    style BS_TX fill:#e8f5e9
    style RELAY fill:#fff3e0
    style RMQ_ROUTING fill:#fce4ec
    style CONSUMERS fill:#e3f2fd
```

- Routing key có version: `booking.events.{initiated,confirmed,cancelled,failed}.v1`, `payment.events.{initiated,completed,failed,cancelled}.v1`.
- Consumer: trong một transaction, `INSERT INTO processed_events ... ON CONFLICT DO NOTHING` rồi mới xử lý. Message trùng (redelivery) bị bỏ qua; lỗi → rollback + nack → DLQ.
- ⚠️ Showtime có outbox relay nhưng chưa phát event nào. Chưa có retry có backoff cho DLQ, chưa có job dọn `processed_events`.

---

### Luồng bù trừ lỗi (Compensation Flow)

```mermaid
flowchart TD
    START(["🚀 POST /bookings"]) --> COMBO

    COMBO["Step 0: Định giá combo\nREST → Cinema Service"]
    COMBO -->|"✅ OK / không có combo"| HOLD
    COMBO -->|"❌ Combo không bán / catalog lỗi"| REJECT(["❌ Từ chối, chưa tạo booking"])

    HOLD["Step 1: HoldSeats\ngRPC → Showtime\n(trả kèm giá ghế)"]
    HOLD -->|"✅ Success"| VOUCHER
    HOLD -->|"❌ Ghế đã bị giữ / gRPC lỗi"| FAIL_HOLD
    HOLD -->|"❌ Thiếu giá ghế"| FAIL_PRICE

    FAIL_HOLD["Không cần rollback\n(chưa giữ được ghế)"] --> F1(["❌ FAILED"])
    FAIL_PRICE["💥 ReleaseSeats"] --> F1

    VOUCHER["Step 2: ValidateVoucher + RedeemVoucher\ngRPC → Promotion (nếu có voucher)"]
    VOUCHER -->|"✅ Redeemed / không có voucher"| PAYMENT
    VOUCHER -->|"❌ Invalid"| FAIL_VOUCHER
    VOUCHER -->|"❌ Redeem bị từ chối"| FAIL_REDEEM

    FAIL_VOUCHER["💥 ReleaseSeats"] --> F2(["❌ FAILED"])
    FAIL_REDEEM["💥 VoidVoucher (phòng khi redeem đã chạy)\n+ ReleaseSeats"] --> F2

    PAYMENT["Step 3: InitiatePayment\ngRPC → Payment"]
    PAYMENT -->|"✅ paymentUrl"| WAIT_PAYMENT
    PAYMENT -->|"❌ Lỗi"| FAIL_PAYMENT

    FAIL_PAYMENT["💥 VoidVoucher + ReleaseSeats"] --> F3(["❌ FAILED"])

    WAIT_PAYMENT["⏳ PAYMENT_PENDING\nchờ event qua RabbitMQ\n(hết hạn sau 10 phút)"]
    WAIT_PAYMENT -->|"✅ payment.events.completed"| CONFIRM
    WAIT_PAYMENT -->|"❌ payment.events.failed\nhoặc BookingExpiryJob"| FAIL_ASYNC

    FAIL_ASYNC["💥 COMPENSATING:\nVoidVoucher + ReleaseSeats\n(chưa thu tiền nên không refund)"] --> C4(["⛔ CANCELLED"])

    C4 -.->|"payment completed đến muộn"| LATE["💥 RefundPayment\n(lỗi → exception → DLQ)"]

    CONFIRM["Step 4: ConfirmSeats\ngRPC → Showtime"]
    CONFIRM -->|"✅ Success"| SUCCESS
    CONFIRM -->|"❌ Lỗi"| FAIL_CONFIRM

    FAIL_CONFIRM["💥 COMPENSATING:\nRefundPayment + VoidVoucher\n(ghế tự hết TTL)"] --> F5(["❌ FAILED"])

    SUCCESS(["✅ CONFIRMED\nbooking.events.confirmed.v1\n→ Ticket + Notification"])

    style FAIL_HOLD fill:#ffcdd2
    style FAIL_PRICE fill:#ffcdd2
    style FAIL_VOUCHER fill:#ffcdd2
    style FAIL_REDEEM fill:#ffcdd2
    style FAIL_PAYMENT fill:#ffcdd2
    style FAIL_ASYNC fill:#ffcdd2
    style FAIL_CONFIRM fill:#ffcdd2
    style LATE fill:#ffcdd2
    style SUCCESS fill:#c8e6c9
```

> Các bước compensation `try*` (release, void) chỉ log khi lỗi. Refund cho payment đến muộn thì ném exception khi lỗi để message vào DLQ, không nuốt lỗi khi đang giữ tiền của khách. ⚠️ Chưa có job reconciliation cho refund thất bại.

---

## Cơ sở dữ liệu

### Sơ đồ quan hệ tổng thể

```mermaid
erDiagram
    %% Identity
    USER_PROFILES {
        uuid id PK
        string email
        string full_name
        string phone
        string avatar_url
        string status
        timestamp created_at
    }

    %% Movie Service
    MOVIES {
        uuid id PK
        string title
        string original_title
        int duration_minutes
        decimal imdb_score
        string status "COMING_SOON|NOW_SHOWING|ENDED"
        date release_date
        string poster_url
    }
    MOVIE_GENRES {
        uuid movie_id FK
        string genre
    }
    MOVIES ||--o{ MOVIE_GENRES : has

    %% Cinema Service
    CINEMAS {
        uuid id PK
        string name
        string address
        string city
        string district
        decimal latitude
        decimal longitude
    }
    SCREENS {
        uuid id PK
        uuid cinema_id FK
        string name
        string type "STANDARD|IMAX|4DX|SCREENX"
        int total_seats
    }
    SEATS {
        uuid id PK
        uuid screen_id FK
        string seat_code
        int row_num
        int col_num
        string category "STANDARD|VIP|COUPLE"
    }
    COMBOS {
        uuid id PK
        string name
        bigint price
        boolean active
    }
    CINEMAS ||--o{ SCREENS : has
    SCREENS ||--o{ SEATS : has

    %% Showtime Service
    SHOWTIMES {
        uuid id PK
        uuid movie_id
        uuid cinema_id
        uuid screen_id
        timestamp start_time
        timestamp end_time
        string status "SCHEDULED|ON_SALE|FULL|CANCELLED|COMPLETED"
        bigint base_price
        bigint vip_price
        bigint couple_price
        int available_seats
        int version
    }
    SEAT_STATUS {
        uuid id PK
        uuid showtime_id FK
        uuid seat_id
        string seat_code
        string category
        bigint unit_price
        string status "AVAILABLE|BOOKED|UNAVAILABLE (HELD chỉ ở Redis)"
        uuid booking_id
    }
    SHOWTIMES ||--o{ SEAT_STATUS : tracks

    %% Booking Service
    BOOKINGS {
        uuid id PK
        uuid customer_id
        uuid showtime_id
        string status "INITIATED|SEATS_HELD|VOUCHER_APPLIED|PAYMENT_PENDING|CONFIRMING|CONFIRMED|COMPENSATING|CANCELLED|FAILED"
        bigint subtotal
        bigint combo_total
        bigint discount_amount
        bigint final_amount
        string voucher_code
        uuid payment_id
        timestamp expires_at
        int version
    }
    BOOKING_ITEMS {
        uuid id PK
        uuid booking_id FK
        uuid seat_id
        string seat_code
        string seat_category
        bigint unit_price "giá server"
    }
    SAGA_STATES {
        uuid booking_id PK
        string current_step
        jsonb step_history
        string compensation_reason
        timestamp started_at
    }
    BOOKINGS ||--o{ BOOKING_ITEMS : contains
    BOOKINGS ||--|| SAGA_STATES : tracks

    %% Payment Service
    PAYMENTS {
        uuid id PK
        uuid booking_id
        uuid customer_id
        decimal amount
        string status "PENDING|COMPLETED|FAILED|REFUNDED"
        string method
        string payment_url
        string idempotency_key
        timestamp expires_at
    }
    REFUNDS {
        uuid id PK
        uuid payment_id FK
        decimal amount
        string status
        string reason
    }
    PAYMENTS ||--o{ REFUNDS : has

    %% Promotion Service
    PROMOTIONS {
        uuid id PK
        string name
        string discount_type "PERCENT|FIXED"
        decimal discount_percent
        decimal discount_amount
        decimal max_discount
        int max_uses
        int current_uses
        boolean active
    }
    VOUCHERS {
        uuid id PK
        string code UK
        uuid promotion_id FK
        string status "ACTIVE|REDEEMED|EXPIRED|VOIDED"
        uuid assigned_customer_id
        uuid booking_id
        uuid redemption_id
        timestamp expires_at
    }
    PROMOTIONS ||--o{ VOUCHERS : generates

    %% Ticket Service
    TICKETS {
        uuid id PK
        uuid booking_id
        uuid customer_id
        uuid seat_id
        string seat_code
        uuid showtime_id
        string movie_title
        string cinema_name
        bigint unit_price
        string qr_code
        string qr_data
        string status "ACTIVE|USED|CANCELLED|EXPIRED"
        timestamp issued_at
        timestamp used_at
    }
```

Ngoài ra:
- `outbox_events` (booking, payment, showtime) cho Transactional Outbox.
- `processed_events (event_id, consumer_group)` (booking, ticket, notification) cho Inbox / idempotent consumer.
- Tiền lưu dạng `BIGINT` (VND).

---

## API Endpoints

### API Gateway — `http://localhost:8080`

Quy tắc auth chung (`cinetix-security`): **mọi `GET` đều public**, các method khác cần JWT hợp lệ. `ADMIN` = có `@PreAuthorize("hasRole('ADMIN')")`, role đọc từ claim `roles`.

#### Booking Service — `/api/v1/bookings`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `POST` | `/` | Tạo booking, trả `202 Accepted` + paymentUrl. Giá do server tính. | ✅ USER |
| `GET` | `/{bookingId}` | Chi tiết booking | ❌ Public (GET) |
| `GET` | `/my` | Booking của tôi (paginated) | ✅ USER (cần token để biết user) |
| `DELETE` | `/{bookingId}` | Huỷ booking | ✅ USER |

Body `POST /bookings`:
```json
{
  "showtimeId": "uuid", "cinemaId": "uuid", "movieId": "uuid",
  "seats":  [{ "seatId": "uuid", "seatCode": "A1", "category": "STANDARD", "price": 0 }],
  "combos": [{ "comboId": "uuid", "quantity": 2 }],
  "paymentMethod": "VNPAY",
  "voucherCode": "SUMMER50"
}
```
`seats[].price`, `combos[].name`, `combos[].unitPrice` chỉ để hiển thị, server bỏ qua.

#### Identity Service — `/api/v1/users`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/me` | Hồ sơ của tôi (tự tạo từ JWT nếu chưa có) | ✅ USER (cần token) |
| `PUT` | `/me` | Cập nhật hồ sơ | ✅ USER |
| `GET` | `/{id}` | Hồ sơ theo id | ❌ Public (GET) |

#### Movie Service — `/api/v1/movies`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/` | Danh sách phim đang chiếu | ❌ Public |
| `GET` | `/coming-soon` | Phim sắp chiếu | ❌ Public |
| `GET` | `/{id}` | Chi tiết phim | ❌ Public |
| `GET` | `/search?q=` | Tìm kiếm theo tên | ❌ Public |
| `POST` | `/` | Thêm phim mới | ✅ ADMIN |
| `PUT` | `/{id}` | Cập nhật phim | ✅ ADMIN |

#### Showtime Service — `/api/v1/showtimes`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/` | Danh sách suất chiếu | ❌ Public |
| `GET` | `/{id}` | Chi tiết suất chiếu | ❌ Public |
| `GET` | `/{id}/seats` | Sơ đồ ghế + trạng thái | ❌ Public |
| `POST` | `/` | Tạo suất chiếu | ✅ ADMIN |
| `PATCH` | `/{id}/open-for-sale` | Mở bán vé | ✅ ADMIN |
| WS | `/ws/showtime/ws` (SockJS) → `/topic/showtime/{id}/seats` | Real-time seat updates | ⚠️ chưa có auth |

#### Cinema Service — `/api/v1/cinemas`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/` | Danh sách rạp (`?city=`) | ❌ Public |
| `GET` | `/{id}` | Chi tiết rạp | ❌ Public |
| `GET` | `/{id}/screens` | Danh sách phòng chiếu | ❌ Public |
| `GET` | `/combos` | Combo đang bán (booking-service dùng làm nguồn giá) | ❌ Public |
| `POST` | `/` | Thêm rạp | ✅ ADMIN |
| `POST` | `/{id}/screens` | Thêm phòng chiếu | ✅ ADMIN |

#### Ticket Service — `/api/v1/tickets`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/booking/{bookingId}` | Vé theo booking | ❌ Public (GET) |
| `GET` | `/my` | Tất cả vé của tôi | ✅ USER (cần token) |
| `POST` | `/{id}/validate` | Xác thực vé tại cổng rạp | ⚠️ mọi user đã đăng nhập (chưa giới hạn ADMIN/staff) |

#### Payment Service — `/api/v1/payments`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/{id}` | Chi tiết thanh toán | ❌ Public (GET) |
| `GET` | `/booking/{bookingId}` | Thanh toán theo booking | ❌ Public (GET) |
| `POST` | `/{id}/confirm` | Webhook giả lập: thanh toán thành công | ⚠️ chỉ cần JWT bất kỳ, chưa có PSP secret/chữ ký |
| `POST` | `/{id}/fail` | Webhook giả lập: thanh toán thất bại | ⚠️ như trên |

#### Promotion Service — `/api/v1/promotions`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/` | Khuyến mãi đang hoạt động | ❌ Public |
| `POST` | `/` | Tạo chương trình KM | ✅ ADMIN |
| `POST` | `/vouchers` | Tạo voucher codes | ✅ ADMIN |

#### Chat Service — `/api/v1/conversations`
| Method | Endpoint | Mô tả | Auth |
|--------|----------|-------|------|
| `GET` | `/` | Danh sách cuộc hội thoại | ❌ Public (GET) |
| `POST` | `/` | Tạo cuộc hội thoại | ✅ USER |
| `GET` | `/{id}/messages` | Tin nhắn của hội thoại | ❌ Public (GET) |
| `PATCH` | `/{id}/close` | Đóng hội thoại | ✅ USER |
| WS | `/ws/chat/**` | Chat real-time (STOMP) | ⚠️ route gateway `StripPrefix=0` chưa khớp endpoint `/ws` |

> ⚠️ "Public (GET)" nghĩa là không cần token vì quy tắc `GET permitAll`, kể cả với dữ liệu cá nhân (booking, payment, ticket theo id). Đây là lỗ hổng đã ghi trong `docs/03`.

#### gRPC (nội bộ, chỉ booking-service gọi)
| Service | RPC |
|---------|-----|
| showtime `:9083` | `GetShowtime`, `HoldSeats`, `ReleaseSeats`, `ConfirmSeats`, `ForceReleaseByBooking` |
| payment `:9086` | `InitiatePayment`, `RefundPayment`, `GetPaymentStatus`, `CancelPayment` |
| promotion `:9088` | `ValidateVoucher`, `RedeemVoucher`, `VoidVoucher`, `ListActivePromotions` |

---

## Cài đặt & Chạy local

### Yêu cầu
- Docker & Docker Compose v2+
- **JDK 21** (nếu build từ source; `JAVA_HOME` phải trỏ JDK 21)
- Node.js 20+ (cho frontend dev)
- Không cần cài Maven: dùng `./mvnw` ở thư mục gốc

### Khởi động toàn bộ hệ thống với Docker Compose

```bash
git clone <repo-url>
cd cinema

# 1. Khởi động infrastructure trước và chờ healthy
docker compose -f infrastructure/docker/docker-compose.yml up -d postgres redis rabbitmq keycloak

# 2. Cấu hình Keycloak (repo chưa có realm export, phải tạo tay tại http://localhost:8180, admin/admin):
#    - Realm: cinetix
#    - Client: cinetix-frontend (public, PKCE S256)
#      Redirect URIs: http://localhost:3000/*   Web origins: http://localhost:3000
#    - Muốn dùng ADMIN: tạo realm role ADMIN + mapper đưa role vào claim top-level "roles"

# 3. Build và khởi động tất cả services + frontend
docker compose -f infrastructure/docker/docker-compose.yml up -d --build

# Dữ liệu mẫu: infrastructure/docker/seed/*.sql (không tự chạy, import tay vào DB tương ứng)

# Kiểm tra logs
docker compose -f infrastructure/docker/docker-compose.yml logs -f booking-service
```

> Nếu app service khởi động trước khi DB sẵn sàng và bị crash, chạy `docker compose ... restart <service>` sau khi infra đã healthy.

### Chạy frontend dev mode

```bash
cd frontend
npm install
npm run dev
# → http://localhost:3000
```

### Chạy từng service (development)

Chạy từ **thư mục gốc** (không có `mvnw` trong từng service):

```bash
# Build tất cả modules (kể cả libs/)
./mvnw clean install -DskipTests

# Chạy một service
./mvnw -pl services/booking-service spring-boot:run
```

### Chạy test

```bash
# Toàn bộ
./mvnw -B -fae test

# Một service / một test class (-am để build kèm libs/)
./mvnw -B -pl services/booking-service -am test -Dtest=BookingSagaOrchestratorTest -Dsurefire.failIfNoSpecifiedTests=false
```

Các test dùng Testcontainers (`ProcessedEventStoreTest`, `VoucherRedeemConcurrencyTest`) **tự skip khi không có Docker**.

### Truy cập services

| Service | URL |
|---------|-----|
| Frontend | http://localhost:3000 |
| API Gateway | http://localhost:8080 |
| Keycloak Admin | http://localhost:8180 (admin/admin) |
| RabbitMQ Management | http://localhost:15672 (cinetix/cinetix_secret) |
| Grafana | http://localhost:3001 |
| Prometheus | http://localhost:9090 |

---

## Biến môi trường

### Backend Services (giá trị trong docker-compose)

```env
# Database (mỗi service có DB_NAME riêng, vd booking_db)
DB_HOST=postgres
DB_NAME=booking_db
DB_USER=postgres
DB_PASS=postgres

# Redis
REDIS_HOST=redis
REDIS_PASSWORD=redis_secret

# RabbitMQ (booking, payment, showtime, ticket, notification)
RABBITMQ_HOST=rabbitmq
RABBITMQ_USER=cinetix
RABBITMQ_PASS=cinetix_secret

# Keycloak (dùng để dựng jwk-set-uri)
KEYCLOAK_URL=http://keycloak:8180

# Booking service: địa chỉ các service nó gọi
SHOWTIME_GRPC_ADDRESS=static://showtime-service:9083
PAYMENT_GRPC_ADDRESS=static://payment-service:9086
PROMOTION_GRPC_ADDRESS=static://promotion-service:9088
CINEMA_SERVICE_URL=http://cinema-service:8085

# API Gateway: host của từng service (mặc định = tên service)
# IDENTITY_HOST, MOVIE_HOST, CINEMA_HOST, SHOWTIME_HOST, BOOKING_HOST,
# PAYMENT_HOST, PROMOTION_HOST, TICKET_HOST, NOTIFICATION_HOST, CHAT_HOST

# Email (Notification Service)
MAIL_HOST=smtp.gmail.com
MAIL_PORT=587
MAIL_USERNAME=your-email@gmail.com
MAIL_PASSWORD=your-app-password
```

### Frontend (`frontend/.env.development`, `.env.production`)

```env
VITE_KEYCLOAK_URL=http://localhost:8180
VITE_KEYCLOAK_REALM=cinetix
VITE_KEYCLOAK_CLIENT=cinetix-frontend
VITE_API_BASE=/api/v1
```

---

## Cấu trúc thư mục

```
cinema/
├── frontend/                   # Vue 3 + TypeScript + Vite SPA (nginx khi chạy compose)
│   └── src/
│       ├── pages/              # Home, MovieDetail, SeatSelection, BookingCheckout...
│       ├── components/         # UI components
│       ├── layouts/
│       ├── stores/             # Pinia: auth.ts, booking.ts
│       ├── api/                # Axios clients per service
│       ├── composables/        # useSeatMap.ts, useCountdown.ts, useToast.ts
│       ├── types/
│       └── router/             # Vue Router
│
├── services/                   # 11 Microservices (Spring Boot)
│   ├── api-gateway/
│   ├── identity-service/
│   ├── movie-service/
│   ├── cinema-service/
│   ├── showtime-service/
│   ├── booking-service/        # ← Core: Saga Orchestrator (hexagonal + DDD)
│   ├── payment-service/
│   ├── promotion-service/
│   ├── ticket-service/
│   ├── notification-service/
│   └── chat-service/
│
├── libs/                       # Shared Libraries
│   ├── cinetix-common/         # ApiResponse, Money, AggregateRoot, exceptions
│   ├── cinetix-security/       # JWT resource server auto-config, CurrentUserResolver
│   ├── cinetix-outbox/         # OutboxEvent entity + repository + migration
│   └── cinetix-grpc-stubs/     # Generate gRPC stubs từ proto/
│
├── proto/                      # Protobuf definitions
│   ├── common/v1/common.proto
│   ├── showtime/v1/showtime.proto
│   ├── payment/v1/payment.proto
│   └── promotion/v1/promotion.proto
│
├── infrastructure/
│   ├── docker/
│   │   ├── docker-compose.yml  # Local dev environment
│   │   ├── init-scripts/       # Tạo database cho từng service
│   │   ├── seed/               # Dữ liệu mẫu (import tay)
│   │   └── observability/      # Prometheus, Grafana
│   ├── helm/
│   │   ├── microservice/       # 1 chart generic (Deployment, HPA, PDB)
│   │   └── values/             # Values cho từng service
│   └── argocd/                 # ApplicationSet + AppProject (⚠️ repoURL còn placeholder)
│
├── docs/                       # Audit, known bugs, roadmap, interview prep
├── mvnw                        # Maven Wrapper
└── pom.xml                     # Maven parent POM
```

---

## Luồng trạng thái Booking

Theo `BookingStatus.TRANSITIONS` (riêng `fail()` được gọi từ mọi trạng thái chưa kết thúc).

```mermaid
stateDiagram-v2
    [*] --> INITIATED: POST /api/v1/bookings
    INITIATED --> SEATS_HELD: HoldSeats OK (áp giá server)
    INITIATED --> FAILED: HoldSeats fail

    SEATS_HELD --> VOUCHER_APPLIED: Validate + Redeem voucher OK
    SEATS_HELD --> PAYMENT_PENDING: Không có voucher, InitiatePayment OK
    SEATS_HELD --> FAILED: Voucher invalid / thiếu giá / payment fail

    VOUCHER_APPLIED --> PAYMENT_PENDING: InitiatePayment OK
    VOUCHER_APPLIED --> FAILED: Redeem bị từ chối / InitiatePayment fail

    PAYMENT_PENDING --> CONFIRMING: payment.events.completed
    PAYMENT_PENDING --> COMPENSATING: payment.events.failed / hết hạn

    CONFIRMING --> CONFIRMED: ConfirmSeats OK
    CONFIRMING --> COMPENSATING: ConfirmSeats fail

    COMPENSATING --> CANCELLED: payment fail / hết hạn (VoidVoucher + ReleaseSeats)
    COMPENSATING --> FAILED: ConfirmSeats fail (Refund + VoidVoucher)

    CONFIRMED --> [*]
    CANCELLED --> [*]: payment đến muộn → Refund, vẫn CANCELLED
    FAILED --> [*]
```

---

## Kiến trúc Domain Events

```mermaid
graph LR
    subgraph BOOKING["📋 Booking Service (outbox)"]
        B1["booking.events.initiated.v1"]
        B2["booking.events.confirmed.v1"]
        B3["booking.events.cancelled.v1"]
        B4["booking.events.failed.v1"]
    end

    subgraph PAYMENT["💳 Payment Service (outbox)"]
        P0["payment.events.initiated.v1"]
        P1["payment.events.completed.v1"]
        P2["payment.events.failed.v1"]
        P3["payment.events.cancelled.v1"]
    end

    subgraph EXCHANGE["🐇 RabbitMQ cinetix.events"]
        EX["Topic Exchange"]
    end

    subgraph CONSUMERS["Consumers"]
        TS["🎫 Ticket Service ← booking.events.#"]
        NS["📧 Notification Service ← booking.events.#"]
        BS_C["📋 Booking Service ← payment.events.#"]
    end

    subgraph WS["Không qua RabbitMQ"]
        SS["🪑 Showtime Service"] -- "STOMP HELD/BOOKED/AVAILABLE" --> FE["🌐 Frontend"]
    end

    B1 --> EX
    B2 --> EX
    B3 --> EX
    B4 --> EX
    P0 --> EX
    P1 --> EX
    P2 --> EX
    P3 --> EX

    EX --> TS
    EX --> NS
    EX --> BS_C

    style BOOKING fill:#e8f5e9
    style PAYMENT fill:#e3f2fd
    style EXCHANGE fill:#fce4ec
    style CONSUMERS fill:#f3e5f5
    style WS fill:#fff3e0
```

> ⚠️ Showtime chưa phát domain event nào lên RabbitMQ. Notification chưa nhận `payment.events.*`.

---

*CineTix — Built with ❤️ using Java 21, Spring Boot 3, Vue 3, and modern cloud-native patterns.*
