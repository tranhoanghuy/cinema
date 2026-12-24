import { describe, expect, it } from 'vitest'
import { awaitingPayment, BOOKING_STATUSES, inProgress, isTerminal } from './bookingStatus'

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
})
