import { describe, expect, it } from 'vitest'
import dayjs from 'dayjs'
import { showtimeLine } from './bookingDisplay'

describe('showtimeLine', () => {
  const start = '2026-12-24T12:30:00Z'
  const local = dayjs(start).format('HH:mm DD/MM/YYYY')

  it('joins cinema and local start time', () => {
    expect(showtimeLine({ cinemaName: 'CGV Vincom', showtimeStart: start })).toBe(`CGV Vincom · ${local}`)
  })

  it('never prints Invalid Date for old bookings without a snapshot', () => {
    expect(showtimeLine({ cinemaName: null, showtimeStart: null })).toBe('')
    expect(showtimeLine({ cinemaName: 'CGV', showtimeStart: 'garbage' })).toBe('CGV')
    expect(showtimeLine({ showtimeStart: start })).toBe(local)
  })
})
