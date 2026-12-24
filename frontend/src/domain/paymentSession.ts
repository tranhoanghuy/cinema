/**
 * Whether the customer may still pay. The session closes at the deadline booking gave payment-service,
 * a minute before the booking itself expires (B-45). A payment without a deadline (older backend) stays
 * open: the server still refuses an expired session.
 */
export function paymentSessionOpen(
  payment: { status: string; expiresAt?: string | null },
  nowMs: number
): boolean {
  if (payment.status !== 'PENDING') return false
  if (!payment.expiresAt) return true
  return new Date(payment.expiresAt).getTime() > nowMs
}
