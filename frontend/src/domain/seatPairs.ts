import type { SeatStatus } from '@/types'

/**
 * Couple seats are sold as a pair: columns 1-2, 3-4, ... of the same row (F-19). The same
 * numbering drives the pair gaps in SeatMap, and booking-service enforces the rule on its side.
 */
function parse(code: string): { row: string; col: number } | null {
  const m = /^([A-Za-z]+)(\d+)$/.exec(code)
  return m ? { row: m[1], col: Number(m[2]) } : null
}

export function partnerOf(seat: SeatStatus, seats: SeatStatus[]): SeatStatus | undefined {
  if (seat.category !== 'COUPLE') return undefined
  const p = parse(seat.seatCode)
  if (!p) return undefined
  const partnerCode = `${p.row}${p.col % 2 === 1 ? p.col + 1 : p.col - 1}`
  return seats.find(s => s.seatCode === partnerCode && s.category === 'COUPLE')
}

export type PairToggle = { add: string[]; remove: string[] } | { error: string }

/** What clicking `seat` should do to the selection. */
export function pairToggle(seat: SeatStatus, seats: SeatStatus[], selected: Set<string>): PairToggle {
  const partner = partnerOf(seat, seats)
  // Left seat first, so callers and messages see the pair in seat order.
  const group = (partner ? [seat, partner] : [seat])
    .sort((a, b) => (parse(a.seatCode)?.col ?? 0) - (parse(b.seatCode)?.col ?? 0))
  if (selected.has(seat.seatId)) {
    return { add: [], remove: group.filter(s => selected.has(s.seatId)).map(s => s.seatId) }
  }
  if (seat.category === 'COUPLE' && !partner) {
    // e.g. the last couple seat of a row with an odd number of columns; booking-service rejects it.
    return { error: `Ghế đôi ${seat.seatCode} không có ghế cặp nên không bán lẻ được` }
  }
  if (partner && partner.status !== 'AVAILABLE' && !selected.has(partner.seatId)) {
    return { error: `Ghế đôi ${seat.seatCode} phải mua cùng ${partner.seatCode}, nhưng ${partner.seatCode} đã có người giữ` }
  }
  return { add: group.filter(s => !selected.has(s.seatId)).map(s => s.seatId), remove: [] }
}

/** Expands seat ids with their couple partners, so a half-taken pair is dropped whole. */
export function withPartners(seatIds: string[], seats: SeatStatus[]): string[] {
  const byId = new Map(seats.map(s => [s.seatId, s]))
  const out = new Set(seatIds)
  for (const id of seatIds) {
    const s = byId.get(id)
    const partner = s && partnerOf(s, seats)
    if (partner) out.add(partner.seatId)
  }
  return [...out]
}
