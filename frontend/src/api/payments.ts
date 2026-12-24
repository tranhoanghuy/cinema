import http from './index'

export interface Payment {
  id: string
  bookingId: string
  amount: number
  currency: string
  status: 'PENDING' | 'COMPLETED' | 'FAILED' | 'CANCELLED' | 'REFUNDED' | 'PARTIALLY_REFUNDED'
  method: string
  paymentUrl?: string
  /** When the checkout session closes (ISO instant), a minute before the booking expires. */
  expiresAt?: string
}

export type MockOutcome = 'SUCCESS' | 'FAILED'

export const paymentApi = {
  getByBooking: (bookingId: string): Promise<Payment> =>
    http.get(`/payments/booking/${bookingId}`).then(r => r.data),

  /** Demo only: payment-service signs and delivers the PSP webhook for this outcome. */
  mockCheckout: (paymentId: string, outcome: MockOutcome): Promise<void> =>
    http.post(`/payments/${paymentId}/mock-checkout`, { outcome }).then(() => undefined)
}
