# C4: signed payment webhook and mock PSP

Fixes B-10 (anyone signed in could confirm any payment) and half of B-21 (`Payment.fail()` had no state guard).

## Problem

- `POST /api/v1/payments/{id}/confirm` and `/{id}/fail` accepted any JWT and trusted the body.
  A customer could mark their own booking paid without paying.
- `paymentUrl` pointed to a fake VNPay sandbox URL that does nothing, so the booking flow could not be finished in a demo.
- `Payment.fail()` could move a COMPLETED payment to FAILED.

## Webhook

`POST /api/v1/payments/webhook`. It needs no JWT and is public in payment-service and at the gateway. The signature is the authentication.

Header: `X-PSP-Signature: t=<epoch seconds>,v1=<hex HMAC-SHA256(secret, t + "." + rawBody)>` (Stripe's scheme).

- The HMAC is computed over the raw request bytes, not over re-serialized JSON.
- Comparison uses `MessageDigest.isEqual` (constant time).
- `|now - t| > tolerance` (default 5 minutes) is rejected, which bounds replay of a captured request.
- A missing or malformed header, wrong signature, or stale timestamp gives 401. The body is not parsed before the check.

Body:

```json
{ "paymentId": "uuid", "status": "SUCCESS" | "FAILED", "amount": 100000,
  "pspTransactionId": "MOCK-...", "reason": "optional" }
```

Handling, in `PaymentApplicationService.handleWebhook`:

| Payment state | SUCCESS | FAILED |
|---|---|---|
| PENDING | complete, publish `PaymentCompletedEvent` | fail, publish `PaymentFailedEvent` |
| COMPLETED | 200, no-op (duplicate delivery) | 409 |
| FAILED | 409 | 200, no-op |
| other | 409 | 409 |

- An unknown payment gives 404.
- `amount` different from the stored amount gives 422 `AMOUNT_MISMATCH` and nothing changes.
- Two concurrent deliveries are serialized by the `@Version` column. The loser gets an optimistic-lock error, the PSP retries, and the retry is a no-op.

Config (`cinetix.payment.webhook`): `secret` from `PSP_WEBHOOK_SECRET` (dev default for now; C6 moves it to `.env`), `tolerance` (default `5m`).

The old `/confirm` and `/fail` endpoints are removed.

## Mock PSP (demo only)

The secret must not reach the browser, so signing happens server-side.

- `paymentUrl` comes from the `cinetix.payment.checkout-url` template, default `/mock-psp/booking/{bookingId}`, which is a frontend route.
- The FE page loads the payment via the existing `GET /payments/booking/{bookingId}` (owner check) and shows the amount with "pay" / "fail" buttons.
- The buttons call `POST /api/v1/payments/{id}/mock-checkout` with `{ "outcome": "SUCCESS" | "FAILED" }`.
  This endpoint needs a JWT and the payment's owner. It builds the webhook body, signs it, and POSTs it over HTTP to `cinetix.payment.mock-psp.webhook-url` (default: this service's own webhook). The demo therefore goes through the real signature check.
- The controller exists only when `cinetix.payment.mock-psp.enabled=true`. It is absent if the property is missing. `application.yml` sets `${MOCK_PSP_ENABLED:true}` because this project has no real PSP; a real deployment sets it to false.
- After the call the page navigates to the booking confirmation page, which already polls the booking status.

## Out of scope

- Refund publishing `PaymentFailedEvent` (rest of B-21).
- A real PSP integration and key rotation.
- Persisting processed webhook ids. The state table above makes redelivery safe without it.

## Tests

- `WebhookSignatureTest`: valid; tampered body; wrong secret; stale and future timestamp; missing, malformed and non-hex header.
- `PaymentWebhookTest` (service): each cell of the table, amount mismatch, unknown payment.
- `PaymentWebhookControllerTest`: bad signature is 401 and the service is not called; good signature reaches the service; conflict is 409.
- `MockCheckoutControllerTest`: the request it sends is accepted by the verifier; a non-owner gets 404.
- `PaymentTest`: `fail()` only from PENDING.
- Gateway `SecurityConfigTest`: webhook POST without a token is not 401; `mock-checkout` without a token is 401.
