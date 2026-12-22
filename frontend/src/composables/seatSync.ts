import type { SeatStatus, SeatStatusValue } from '@/types'

/** Payload broadcast on /topic/showtime/{id}/seats. `timestamp` is server epoch ms. */
export interface SeatUpdate {
  seatIds: string[]
  status: SeatStatusValue
  timestamp?: number
  expiresAt?: number
}

/**
 * Keeps the seat map consistent across live updates and reconnects.
 *
 * - Per seat, an update older than the last one applied is dropped (messages from different
 *   connections/replicas can arrive out of order).
 * - On (re)connect the caller subscribes first, then calls beginResync() and fetches a snapshot.
 *   Updates arriving meanwhile are buffered and replayed on top of the snapshot, so nothing
 *   published during the fetch is lost or overwritten by the (possibly older) snapshot.
 */
export class SeatStateSync {
  seats: SeatStatus[] = []

  private lastApplied = new Map<string, number>()
  private buffer: SeatUpdate[] | null = null
  private generation = 0

  setSnapshot(snapshot: SeatStatus[]): void {
    this.seats = snapshot.map(s => ({ ...s }))
    this.lastApplied.clear()
  }

  /** Starts buffering. Returns a token; only the latest resync may complete. */
  beginResync(): number {
    this.buffer ??= []
    return ++this.generation
  }

  /** Returns true if this snapshot was applied (false if superseded by a newer resync). */
  completeResync(snapshot: SeatStatus[], token = this.generation): boolean {
    if (token !== this.generation) return false
    const buffered = this.takeBuffer()
    this.setSnapshot(snapshot)
    // Replayed in arrival order; the per-seat timestamp check drops any that arrived out of order.
    buffered.forEach(u => this.apply(u))
    return true
  }

  /** The snapshot could not be loaded: keep the current seats and apply what was buffered. */
  abortResync(token = this.generation): void {
    if (token !== this.generation) return
    this.takeBuffer().forEach(u => this.apply(u))
  }

  /** Returns true if the seat map changed. */
  receive(update: SeatUpdate): boolean {
    if (this.buffer) {
      this.buffer.push(update)
      return false
    }
    return this.apply(update)
  }

  private takeBuffer(): SeatUpdate[] {
    const buffered = this.buffer ?? []
    this.buffer = null
    return buffered
  }

  private apply(update: SeatUpdate): boolean {
    const targets = new Set(update.seatIds)
    let changed = false
    const next = this.seats.map(seat => {
      if (!targets.has(seat.seatId)) return seat
      const last = this.lastApplied.get(seat.seatId)
      if (update.timestamp !== undefined) {
        if (last !== undefined && update.timestamp < last) return seat
        this.lastApplied.set(seat.seatId, update.timestamp)
      }
      if (seat.status === update.status) return seat
      changed = true
      return { ...seat, status: update.status }
    })
    if (changed) this.seats = next
    return changed
  }
}

/** Selected seat ids that someone else has taken (or that vanished from the map). */
export function takenSelections(seats: SeatStatus[], selectedIds: Iterable<string>): string[] {
  const byId = new Map(seats.map(s => [s.seatId, s]))
  return [...selectedIds].filter(id => byId.get(id)?.status !== 'AVAILABLE')
}
