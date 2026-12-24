import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useBookingStore } from './booking'
import type { SeatStatus, Showtime } from '@/types'

function fakeSessionStorage() {
  const data = new Map<string, string>()
  return {
    getItem: (k: string) => data.get(k) ?? null,
    setItem: (k: string, v: string) => { data.set(k, v) },
    removeItem: (k: string) => { data.delete(k) }
  }
}

const showtime = (id: string) => ({ id, movieId: 'm1', movieTitle: 'Dune' }) as unknown as Showtime
const seat = (seatId: string): SeatStatus =>
  ({ seatId, seatCode: seatId.toUpperCase(), status: 'AVAILABLE', category: 'STANDARD', unitPrice: 100_000 })

describe('booking store (F-07)', () => {
  beforeEach(() => {
    Object.defineProperty(globalThis, 'sessionStorage', { value: fakeSessionStorage(), configurable: true })
    setActivePinia(createPinia())
  })

  it('keeps the selection when the seat page is reopened for the same showtime', () => {
    const store = useBookingStore()
    store.setContext(showtime('s1'), null)
    store.toggleSeat(seat('a1'))

    store.setContext(showtime('s1'), null)

    expect(store.selectedList.map(s => s.seatId)).toEqual(['a1'])
  })

  it('clears the selection for a different showtime', () => {
    const store = useBookingStore()
    store.setContext(showtime('s1'), null)
    store.toggleSeat(seat('a1'))

    store.setContext(showtime('s2'), null)

    expect(store.seatCount).toBe(0)
  })

  it('survives a page reload', () => {
    const first = useBookingStore()
    first.setContext(showtime('s1'), null)
    first.toggleSeat(seat('a1'))
    first.toggleSeat(seat('b2'))

    setActivePinia(createPinia())   // what a reload does to in-memory state
    const reloaded = useBookingStore()

    expect(reloaded.showtime?.id).toBe('s1')
    expect(reloaded.selectedList.map(s => s.seatId)).toEqual(['a1', 'b2'])
    expect(reloaded.totalPrice).toBe(200_000)
  })

  it('reset forgets the saved booking too', () => {
    const store = useBookingStore()
    store.setContext(showtime('s1'), null)
    store.toggleSeat(seat('a1'))
    store.reset()

    setActivePinia(createPinia())
    expect(useBookingStore().showtime).toBeNull()
  })
})
