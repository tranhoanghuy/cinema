import { ref, shallowRef, onUnmounted } from 'vue'
import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { showtimeApi } from '@/api/showtimes'
import { SeatStateSync, type SeatUpdate } from './seatSync'
import type { SeatStatus } from '@/types'

export function useSeatMap(showtimeId: string) {
  const seats    = shallowRef<SeatStatus[]>([])
  const loading  = ref(true)
  const error    = ref<string | null>(null)
  const wsError  = ref(false)
  const sync     = new SeatStateSync()
  let stompClient: Client | null = null

  const publish = () => { seats.value = sync.seats }

  async function load(): Promise<void> {
    try {
      loading.value = true
      error.value = null
      sync.setSnapshot(await showtimeApi.getSeatStatus(showtimeId))
      publish()
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      loading.value = false
    }
  }

  /** Re-reads the snapshot after (re)subscribing, so updates missed while disconnected are not lost. */
  async function resync(): Promise<void> {
    const token = sync.beginResync()
    try {
      const snapshot = await showtimeApi.getSeatStatus(showtimeId)
      sync.completeResync(snapshot, token)
    } catch {
      sync.abortResync(token)
    }
    publish()
  }

  function connectWs(): void {
    disconnect()
    // Callbacks of a replaced client (e.g. after "Thử lại") must not touch the current state.
    const current = () => stompClient === client
    const failed = () => { if (current()) wsError.value = true }
    const client: Client = new Client({
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      webSocketFactory: () => new SockJS('/ws/showtime/ws') as any,
      reconnectDelay: 5000,
      onConnect: () => {
        if (!current()) return
        wsError.value = false
        client.subscribe(`/topic/showtime/${showtimeId}/seats`, msg => {
          if (current() && sync.receive(JSON.parse(msg.body) as SeatUpdate)) publish()
        })
        void resync()
      },
      onStompError: failed,
      onWebSocketError: failed,
      onWebSocketClose: failed
    })
    stompClient = client
    client.activate()
  }

  function disconnect(): void {
    void stompClient?.deactivate()
    stompClient = null
  }

  function seatsByRow(): [string, SeatStatus[]][] {
    const map = new Map<string, SeatStatus[]>()
    for (const s of seats.value) {
      const row = s.seatCode.replace(/\d+$/, '')
      if (!map.has(row)) map.set(row, [])
      map.get(row)!.push(s)
    }
    map.forEach(row => row.sort((a, b) => {
      const na = parseInt(a.seatCode.replace(/\D/g, ''))
      const nb = parseInt(b.seatCode.replace(/\D/g, ''))
      return na - nb
    }))
    return [...map.entries()].sort(([a], [b]) => a.localeCompare(b))
  }

  onUnmounted(disconnect)

  return { seats, loading, error, wsError, load, connectWs, disconnect, seatsByRow }
}
