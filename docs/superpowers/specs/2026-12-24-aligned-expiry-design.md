# G4: one clock for booking, seat hold and payment

Fixes B-45. The booking lived 10 min, the seat hold 10 min (a separate `600` in the saga, started a few
hundred ms later), and the payment 15 min with nothing enforcing it. A customer paying in minute 10 to 15
was charged, then refunded because the booking had expired. The seat hold could also end while the
booking was still waiting for payment.

## Deadlines

All derive from `booking.expiresAt` (created + 10 min), in `Booking`:

| Deadline | Value | Why |
|---|---|---|
| Payment session | `expiresAt - 1 min` (`paymentDeadline()`) | a last-second payment still travels through the outbox to booking before the expiry job runs |
| Seat hold | until `expiresAt + 2 min` (`seatHoldTtlSeconds(clock)`) | the expiry job runs every 60 s; seats are not freed while the booking is still live |

## Flow

- The saga passes `seatHoldTtlSeconds(clock)` to `holdSeats` and `paymentDeadline()` to `initiatePayment`.
- `InitiatePaymentRequest.expires_at` (new field 9). payment-service stores it as `Payment.expiresAt`;
  without it (older caller) it uses 9 min.
- `POST /payments/{id}/mock-checkout` refuses an expired session with `PAYMENT_EXPIRED` and sends no
  webhook, like a real PSP closing its hosted page.
- A success webhook that arrives late is still recorded: the money was taken, and the saga refunds it
  as before.
- `GET /payments/booking/{id}` returns `expiresAt`; the mock PSP page shows the time left and locks
  the buttons at the deadline.

## Out of scope

Cancelling the payment when the booking expires or is cancelled (B-22, D5).

## Tests

- `BookingTest`: payment deadline < booking expiry < seat hold end; the hold TTL counts from now.
- `BookingSagaOrchestratorTest`: hold TTL 720 s and payment deadline 10:09 for a booking at 10:00.
- `PaymentTest`, `PaymentWebhookTest`: the given deadline is stored; 9 min without one.
- `MockCheckoutControllerTest`: expired session gives `PAYMENT_EXPIRED` and no webhook.
- FE `paymentSession.test.ts`.
