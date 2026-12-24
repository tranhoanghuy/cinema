import { describe, expect, it } from 'vitest'
import { paymentTarget } from './paymentRedirect'

describe('paymentTarget (F-20)', () => {
  it('keeps the mock PSP page inside the app', () => {
    expect(paymentTarget('/mock-psp/booking/b1')).toEqual({ kind: 'route', path: '/mock-psp/booking/b1' })
  })

  it('sends a real PSP to its https page', () => {
    expect(paymentTarget('https://psp.example/pay?x=1')).toEqual({ kind: 'external', url: 'https://psp.example/pay?x=1' })
  })

  it('ignores missing, protocol-relative and non-https URLs', () => {
    expect(paymentTarget(undefined)).toBeNull()
    expect(paymentTarget('')).toBeNull()
    expect(paymentTarget('//evil.example')).toBeNull()
    expect(paymentTarget('javascript:alert(1)')).toBeNull()
    expect(paymentTarget('http://psp.example')).toBeNull()
  })
})
