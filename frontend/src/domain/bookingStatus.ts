/** Mirrors com.cinetix.booking.domain.model.BookingStatus. Keep the order and names in sync with the backend. */
export const BOOKING_STATUSES = [
  'INITIATED', 'SEATS_HELD', 'VOUCHER_APPLIED', 'PAYMENT_PENDING',
  'CONFIRMING', 'CONFIRMED', 'COMPENSATING', 'CANCELLED', 'FAILED'
] as const

export type BookingStatus = typeof BOOKING_STATUSES[number]

const TERMINAL: readonly BookingStatus[] = ['CONFIRMED', 'CANCELLED', 'FAILED']

export const isTerminal      = (s: BookingStatus): boolean => TERMINAL.includes(s)
/** The saga is still running: keep polling, and the customer may still cancel. */
export const inProgress      = (s: BookingStatus): boolean => !isTerminal(s)
/** The customer has to pay now. */
export const awaitingPayment = (s: BookingStatus): boolean => s === 'PAYMENT_PENDING'
