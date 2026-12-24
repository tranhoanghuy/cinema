export interface Movie {
  id: string
  title: string
  originalTitle?: string
  description?: string
  posterUrl?: string
  backdropUrl?: string
  releaseDate?: string
  durationMinutes?: number
  language?: string
  ageRating?: string
  imdbScore?: number
  genres?: string[]
  director?: string
  castList?: string
}

export interface Showtime {
  id: string
  movieId: string
  movieTitle: string
  cinemaId?: string
  cinemaName: string
  screenName: string
  startTime: string
  endTime?: string
  format: string
  availableSeats: number
  basePrice?: number
  vipPrice?: number
  couplePrice?: number
}

export type SeatStatusValue = 'AVAILABLE' | 'HELD' | 'BOOKED' | 'UNAVAILABLE'
export type SeatCategory = 'STANDARD' | 'VIP' | 'COUPLE'

export interface SeatStatus {
  seatId: string
  seatCode: string
  status: SeatStatusValue
  category: SeatCategory
  unitPrice: number
}

export type { BookingStatus } from '@/domain/bookingStatus'
import type { BookingStatus } from '@/domain/bookingStatus'

export interface Booking {
  bookingId: string
  movieTitle?: string
  cinemaName?: string
  screenName?: string
  showtimeStart?: string
  seats?: BookingSeat[]
  itemCount?: number
  status: BookingStatus
  subtotal?: number
  comboTotal?: number
  discountAmount?: number
  finalAmount?: number
  /** @deprecated use finalAmount */
  totalAmount?: number
  currency?: string
  paymentUrl?: string
  paymentMethod?: string
  voucherCode?: string
  qrCodes?: string[]
  createdAt?: string
  expiresAt?: string
}

export interface BookingSeat {
  seatId: string
  seatCode: string
  category: string
  price: number
}

export interface PagedResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  size: number
  number: number
}

/** Mirrors com.cinetix.ticket.domain.model.TicketStatus. */
export type TicketStatus = 'ACTIVE' | 'USED' | 'CANCELLED' | 'EXPIRED'

/** Shape of the ticket-service Ticket entity as serialized by GET /tickets/my. */
export interface Ticket {
  id: string
  bookingId: string
  seatCode: string
  movieTitle: string
  cinemaName: string
  screenName: string
  showtimeStart: string
  /** Base64 PNG of the QR image. */
  qrCode?: string
  status: TicketStatus
  unitPrice: number
  currency?: string
  issuedAt?: string
  usedAt?: string
}

export interface Cinema {
  id: string
  name: string
  address: string
  city: string
  phone?: string
}

export interface Screen {
  id: string
  name: string
  cinemaId: string
}

export interface UserProfile {
  displayName?: string
  phoneNumber?: string
  address?: string
  dateOfBirth?: string
  gender?: string
}

export interface Promotion {
  id: string
  code?: string
  description?: string
  discountType?: 'PERCENTAGE' | 'FIXED'
  discountValue?: number
  minOrderAmount?: number
  cinemaId?: string
  movieId?: string
  validFrom?: string
  validTo?: string
}

export interface VoucherValidationResult {
  valid: boolean
  discount: number
  message?: string
}

export interface KeycloakUserInfo {
  preferred_username: string
  name?: string
  email?: string
  sub?: string
}

export interface Combo {
  id: string
  name: string
  description?: string
  icon: string
  price: number
  sortOrder?: number
}

export interface ComboOrderItem {
  comboId: string
  name: string
  quantity: number
  unitPrice: number
}

export interface BookingPayload {
  showtimeId: string
  cinemaId?: string
  movieId?: string
  seats: Array<{ seatId: string; seatCode: string; category: string; price: number }>
  paymentMethod: string
  voucherCode?: string
  combos?: ComboOrderItem[]
}
