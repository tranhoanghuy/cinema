import { describe, expect, it } from 'vitest'
import { awaitingPayment, BOOKING_STATUSES, inProgress, isTerminal, statusLabel } from './bookingStatus'

describe('booking status helpers', () => {
  it('mirrors every status the booking service can return', () => {
    expect(BOOKING_STATUSES).toEqual([
      'INITIATED', 'SEATS_HELD', 'VOUCHER_APPLIED', 'PAYMENT_PENDING',
      'CONFIRMING', 'CONFIRMED', 'COMPENSATING', 'CANCELLED', 'FAILED'
    ])
  })

  it('only PAYMENT_PENDING waits for the customer to pay', () => {
    expect(BOOKING_STATUSES.filter(awaitingPayment)).toEqual(['PAYMENT_PENDING'])
  })

  it('every non-terminal status is still in progress and worth polling', () => {
    for (const s of BOOKING_STATUSES) expect(inProgress(s)).toBe(!isTerminal(s))
    expect(BOOKING_STATUSES.filter(isTerminal)).toEqual(['CONFIRMED', 'CANCELLED', 'FAILED'])
  })

  it('gives every status a Vietnamese label instead of the enum name', () => {
    for (const s of BOOKING_STATUSES) expect(statusLabel(s)).not.toMatch(/^[A-Z_]+$/)
    expect(statusLabel('PAYMENT_PENDING')).toBe('Chờ thanh toán')
  })
})
