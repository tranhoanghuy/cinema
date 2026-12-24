import { describe, expect, it } from 'vitest'
import { pairToggle, partnerOf, withPartners } from './seatPairs'
import type { SeatStatus } from '@/types'

const seat = (seatCode: string, category: SeatStatus['category'] = 'COUPLE', status: SeatStatus['status'] = 'AVAILABLE'): SeatStatus =>
  ({ seatId: seatCode.toLowerCase(), seatCode, category, status, unitPrice: 150_000 })

const row = [seat('H1'), seat('H2'), seat('H3'), seat('H4', 'COUPLE', 'BOOKED'), seat('A1', 'STANDARD')]

describe('couple seat pairs (F-19)', () => {
  it('pairs 1-2, 3-4 within the same row', () => {
    expect(partnerOf(row[0], row)?.seatCode).toBe('H2')
    expect(partnerOf(row[1], row)?.seatCode).toBe('H1')
    expect(partnerOf(row[2], row)?.seatCode).toBe('H4')
  })

  it('standard seats have no partner', () => {
    expect(partnerOf(row[4], row)).toBeUndefined()
  })

  it('selecting one couple seat selects both', () => {
    expect(pairToggle(row[0], row, new Set())).toEqual({ add: ['h1', 'h2'], remove: [] })
  })

  it('deselecting one couple seat deselects both', () => {
    expect(pairToggle(row[1], row, new Set(['h1', 'h2']))).toEqual({ add: [], remove: ['h1', 'h2'] })
  })

  it('a couple seat whose partner is taken cannot be selected', () => {
    expect(pairToggle(row[2], row, new Set())).toEqual({ error: 'Ghế đôi H3 phải mua cùng H4, nhưng H4 đã có người giữ' })
  })

  it('a couple seat with no partner in its row cannot be bought (server would reject it)', () => {
    const oddRow = [seat('K1'), seat('K2'), seat('K3')]
    expect(pairToggle(oddRow[2], oddRow, new Set())).toEqual({ error: 'Ghế đôi K3 không có ghế cặp nên không bán lẻ được' })
  })

  it('standard seats toggle alone', () => {
    expect(pairToggle(row[4], row, new Set())).toEqual({ add: ['a1'], remove: [] })
    expect(pairToggle(row[4], row, new Set(['a1']))).toEqual({ add: [], remove: ['a1'] })
  })

  it('when one seat of a selected pair is taken, both are dropped', () => {
    expect(withPartners(['h2'], row).sort()).toEqual(['h1', 'h2'])
    expect(withPartners(['a1'], row)).toEqual(['a1'])
  })
})
