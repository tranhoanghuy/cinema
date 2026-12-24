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

const LABEL: Record<BookingStatus, string> = {
  INITIATED:       'Đang xử lý',
  SEATS_HELD:      'Đang xử lý',
  VOUCHER_APPLIED: 'Đang xử lý',
  PAYMENT_PENDING: 'Chờ thanh toán',
  CONFIRMING:      'Đang xác nhận',
  CONFIRMED:       'Đã xác nhận',
  COMPENSATING:    'Đang hoàn tác',
  CANCELLED:       'Đã hủy',
  FAILED:          'Thất bại'
}

/** Customer-facing label; never the raw enum name. */
export const statusLabel = (s: BookingStatus): string => LABEL[s] ?? 'Đang xử lý'
