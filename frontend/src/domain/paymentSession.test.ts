import { describe, expect, it } from 'vitest'
import { paymentSessionOpen } from './paymentSession'

const deadline = '2026-12-24T10:09:00Z'
const at = (iso: string) => new Date(iso).getTime()

describe('paymentSessionOpen', () => {
  it('is open for a pending payment before its deadline', () => {
    expect(paymentSessionOpen({ status: 'PENDING', expiresAt: deadline }, at('2026-12-24T10:08:59Z'))).toBe(true)
  })

  it('closes at the deadline', () => {
    expect(paymentSessionOpen({ status: 'PENDING', expiresAt: deadline }, at(deadline))).toBe(false)
  })

  it('is closed once the payment is no longer pending', () => {
    expect(paymentSessionOpen({ status: 'COMPLETED', expiresAt: deadline }, at('2026-12-24T10:00:00Z'))).toBe(false)
  })

  it('stays open without a deadline and leaves the check to the server', () => {
    expect(paymentSessionOpen({ status: 'PENDING' }, at('2030-01-01T00:00:00Z'))).toBe(true)
  })
})
