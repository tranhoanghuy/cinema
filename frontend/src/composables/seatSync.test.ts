import { describe, it, expect, beforeEach } from 'vitest'
import { SeatStateSync, takenSelections, type SeatUpdate } from './seatSync'
import type { SeatStatus, SeatStatusValue } from '@/types'

function seat(seatId: string, status: SeatStatusValue = 'AVAILABLE'): SeatStatus {
  return { seatId, seatCode: seatId.toUpperCase(), status, category: 'STANDARD', unitPrice: 100_000 }
}

function update(seatIds: string[], status: SeatStatusValue, timestamp?: number): SeatUpdate {
  return { seatIds, status, timestamp }
}

const statusOf = (sync: SeatStateSync, id: string) => sync.seats.find(s => s.seatId === id)?.status

describe('SeatStateSync', () => {
  let sync: SeatStateSync

  beforeEach(() => {
    sync = new SeatStateSync()
    sync.setSnapshot([seat('a1'), seat('a2'), seat('a3')])
  })

  it('applies a live update to the listed seats', () => {
    expect(sync.receive(update(['a1', 'a2'], 'HELD', 100))).toBe(true)

    expect(statusOf(sync, 'a1')).toBe('HELD')
    expect(statusOf(sync, 'a2')).toBe('HELD')
    expect(statusOf(sync, 'a3')).toBe('AVAILABLE')
  })

  it('replaces the seats array so Vue sees the change', () => {
    const before = sync.seats
    sync.receive(update(['a1'], 'HELD', 100))
    expect(sync.seats).not.toBe(before)
  })

  it('drops an update older than the last one applied to that seat', () => {
    sync.receive(update(['a1'], 'BOOKED', 200))

    expect(sync.receive(update(['a1'], 'HELD', 100))).toBe(false)
    expect(statusOf(sync, 'a1')).toBe('BOOKED')
  })

  it('applies updates with an equal timestamp in arrival order', () => {
    sync.receive(update(['a1'], 'HELD', 100))
    sync.receive(update(['a1'], 'AVAILABLE', 100))

    expect(statusOf(sync, 'a1')).toBe('AVAILABLE')
  })

  it('tracks staleness per seat', () => {
    sync.receive(update(['a1'], 'HELD', 200))
    sync.receive(update(['a2'], 'HELD', 100))

    expect(statusOf(sync, 'a2')).toBe('HELD')
  })

  it('applies an update without a timestamp', () => {
    sync.receive(update(['a1'], 'BOOKED', 200))
    sync.receive(update(['a1'], 'AVAILABLE'))

    expect(statusOf(sync, 'a1')).toBe('AVAILABLE')
  })

  it('ignores seats it does not know', () => {
    expect(sync.receive(update(['zz'], 'HELD', 100))).toBe(false)
    expect(sync.seats).toHaveLength(3)
  })

  describe('resync after reconnect', () => {
    it('buffers updates while the snapshot is loading, then replays them on top of it', () => {
      sync.beginResync()
      expect(sync.receive(update(['a1'], 'HELD', 300))).toBe(false)
      expect(statusOf(sync, 'a1')).toBe('AVAILABLE')

      sync.completeResync([seat('a1'), seat('a2', 'BOOKED'), seat('a3')])

      expect(statusOf(sync, 'a1')).toBe('HELD')
      expect(statusOf(sync, 'a2')).toBe('BOOKED')
    })

    it('replaying out-of-order buffered updates ends on the newest one', () => {
      sync.beginResync()
      sync.receive(update(['a1'], 'AVAILABLE', 400))
      sync.receive(update(['a1'], 'HELD', 300))

      sync.completeResync([seat('a1', 'HELD'), seat('a2'), seat('a3')])

      expect(statusOf(sync, 'a1')).toBe('AVAILABLE')
    })

    it('takes the snapshot over pre-disconnect state, even for seats with newer old timestamps', () => {
      sync.receive(update(['a1'], 'HELD', 900))

      sync.beginResync()
      sync.completeResync([seat('a1'), seat('a2'), seat('a3')])

      expect(statusOf(sync, 'a1')).toBe('AVAILABLE')
      expect(sync.receive(update(['a1'], 'HELD', 500))).toBe(true)
    })

    it('replays buffered updates onto the current seats if the snapshot fails', () => {
      sync.beginResync()
      sync.receive(update(['a2'], 'BOOKED', 100))

      sync.abortResync()

      expect(statusOf(sync, 'a2')).toBe('BOOKED')
      expect(sync.receive(update(['a3'], 'HELD', 100))).toBe(true)
    })

    it('a newer resync supersedes one still in flight', () => {
      const first = sync.beginResync()
      const second = sync.beginResync()

      expect(sync.completeResync([seat('a1', 'BOOKED'), seat('a2'), seat('a3')], first)).toBe(false)
      expect(statusOf(sync, 'a1')).toBe('AVAILABLE')
      expect(sync.completeResync([seat('a1', 'HELD'), seat('a2'), seat('a3')], second)).toBe(true)
      expect(statusOf(sync, 'a1')).toBe('HELD')
    })
  })
})

describe('takenSelections', () => {
  it('returns selected seats that are no longer available', () => {
    const seats = [seat('a1', 'HELD'), seat('a2'), seat('a3', 'BOOKED'), seat('a4', 'HELD')]

    expect(takenSelections(seats, new Set(['a1', 'a2', 'a3']))).toEqual(['a1', 'a3'])
  })

  it('treats a selected seat missing from the map as taken', () => {
    expect(takenSelections([seat('a1')], new Set(['gone']))).toEqual(['gone'])
  })
})
