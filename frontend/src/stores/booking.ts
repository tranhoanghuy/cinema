import { defineStore } from 'pinia'
import { ref, computed, watch } from 'vue'
import type { Showtime, Movie, SeatStatus } from '@/types'

/**
 * The in-progress selection is kept in sessionStorage (this tab only) so a reload on checkout
 * does not throw the customer back to Home (F-07). Seat availability is re-checked on the seat
 * page and by the booking saga, so a stale copy cannot sell a taken seat.
 */
const STORAGE_KEY = 'cinetix.booking'

interface Saved { showtime: Showtime; movie: Movie | null; seats: SeatStatus[] }

function storage(): Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> | null {
  return typeof sessionStorage === 'undefined' ? null : sessionStorage
}

function load(): Saved | null {
  try {
    const raw = storage()?.getItem(STORAGE_KEY)
    return raw ? JSON.parse(raw) as Saved : null
  } catch {
    return null
  }
}

export const useBookingStore = defineStore('booking', () => {
  const saved    = load()
  const showtime = ref<Showtime | null>(saved?.showtime ?? null)
  const movie    = ref<Movie | null>(saved?.movie ?? null)
  const selected = ref<Map<string, SeatStatus>>(new Map((saved?.seats ?? []).map(s => [s.seatId, s])))

  watch([showtime, movie, selected], () => {
    const store = storage()
    if (!store) return
    if (!showtime.value) { store.removeItem(STORAGE_KEY); return }
    const value: Saved = { showtime: showtime.value, movie: movie.value, seats: [...selected.value.values()] }
    store.setItem(STORAGE_KEY, JSON.stringify(value))
  }, { deep: true, flush: 'sync' })

  const selectedList = computed(() => [...selected.value.values()])
  const totalPrice   = computed(() =>
    selectedList.value.reduce((sum, s) => sum + Number(s.unitPrice), 0))
  const seatCount    = computed(() => selected.value.size)

  /** Coming back to the same showtime (Back from checkout) keeps the seats already picked. */
  function setContext(showtimeData: Showtime, movieData: Movie | null): void {
    const sameShowtime = showtime.value?.id === showtimeData.id
    showtime.value = showtimeData
    movie.value    = movieData ?? (sameShowtime ? movie.value : null)
    if (!sameShowtime) selected.value = new Map()
  }

  function toggleSeat(seat: SeatStatus): void {
    if (selected.value.has(seat.seatId)) {
      selected.value.delete(seat.seatId)
    } else {
      selected.value.set(seat.seatId, seat)
    }
  }

  /** Drops the given seats from the selection; returns the ones that were selected. */
  function removeSeats(seatIds: string[]): SeatStatus[] {
    const removed = seatIds.map(id => selected.value.get(id)).filter((s): s is SeatStatus => !!s)
    if (removed.length === 0) return []
    const next = new Map(selected.value)
    removed.forEach(s => next.delete(s.seatId))
    selected.value = next
    return removed
  }

  function clearSelection(): void {
    selected.value = new Map()
  }

  function reset(): void {
    showtime.value = null
    movie.value    = null
    selected.value = new Map()
  }

  return { showtime, movie, selected, selectedList, totalPrice, seatCount,
           setContext, toggleSeat, removeSeats, clearSelection, reset }
})
