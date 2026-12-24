import dayjs from 'dayjs'

/**
 * "Cinema · HH:mm DD/MM/YYYY", dropping whichever part is missing. Bookings made before the
 * showtime snapshot existed have neither, and dayjs(undefined) would otherwise print "Invalid Date".
 */
export function showtimeLine(b: { cinemaName?: string | null; showtimeStart?: string | null }): string {
  const start = b.showtimeStart ? dayjs(b.showtimeStart) : null
  return [b.cinemaName, start?.isValid() ? start.format('HH:mm DD/MM/YYYY') : null]
    .filter(Boolean).join(' · ')
}
