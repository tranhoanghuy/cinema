<template>
  <div class="max-w-5xl mx-auto px-4 py-8">
    <Spinner v-if="loading" wrap />

    <div v-else-if="loadError" class="flex flex-col items-center justify-center py-24 gap-4 text-center">
      <svg class="w-12 h-12 text-red-500" fill="none" viewBox="0 0 24 24" stroke="currentColor">
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.5"
              d="M12 9v2m0 4h.01M10.29 3.86L1.82 18a2 2 0 001.71 3h16.94a2 2 0 001.71-3L13.71 3.86a2 2 0 00-3.42 0z"/>
      </svg>
      <p class="text-gray-300 font-medium">Không thể tải thông tin suất chiếu</p>
      <p class="text-gray-500 text-sm">{{ loadError }}</p>
      <button @click="reload" class="btn-primary text-sm mt-2">Thử lại</button>
    </div>

    <div v-else-if="showtime">
      <!-- Show info header -->
      <div class="flex flex-col sm:flex-row gap-4 mb-6 card p-4">
        <img v-if="posterUrl" :src="posterUrl" alt="" class="w-16 rounded-lg object-cover self-start" />
        <div class="flex-1 space-y-1 min-w-0">
          <h1 class="text-lg font-bold truncate">{{ showtime.movieTitle }}</h1>
          <p class="text-sm text-gray-400">
            {{ showtime.cinemaName }} · {{ showtime.screenName }}
          </p>
          <p class="text-sm text-brand font-medium">
            {{ dayjs(showtime.startTime).format('HH:mm — dddd, DD/MM/YYYY') }}
          </p>
          <div class="flex gap-2 text-xs">
            <span class="badge bg-surface-hover text-gray-400">{{ showtime.format }}</span>
            <span class="text-gray-500">{{ showtime.availableSeats }} ghế trống</span>
          </div>
        </div>

        <!-- Selection countdown -->
        <div class="shrink-0 flex flex-col items-center justify-center px-3 py-2 rounded-lg"
             :class="selectionCountdown.isWarning.value
               ? 'bg-red-900/40 border border-red-700'
               : 'bg-surface-hover border border-surface-border'">
          <span class="text-[10px] uppercase tracking-wide text-gray-500 mb-0.5">Thời gian chọn</span>
          <span class="font-mono text-xl font-bold"
                :class="selectionCountdown.isWarning.value ? 'text-red-400' : 'text-gray-300'">
            {{ selectionCountdown.display.value }}
          </span>
        </div>
      </div>

      <!-- WebSocket error banner -->
      <div v-if="seatMap.wsError.value"
           class="mb-4 px-4 py-2.5 rounded-lg bg-yellow-900/40 border border-yellow-700 text-yellow-300 text-sm flex items-center gap-2">
        <svg class="w-4 h-4 shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2"
                d="M12 9v2m0 4h.01M10.29 3.86L1.82 18a2 2 0 001.71 3h16.94a2 2 0 001.71-3L13.71 3.86a2 2 0 00-3.42 0z"/>
        </svg>
        Kết nối thời gian thực không khả dụng. Trạng thái ghế có thể chưa cập nhật mới nhất.
      </div>

      <!-- Seat map -->
      <div class="card p-6 mb-6">
        <SeatMap
          :seats-by-row="seatMap.seatsByRow()"
          :selected-ids="bookingStore.selected"
          @toggle="handleToggleSeat"
        />
      </div>

      <!-- Pricing legend -->
      <div class="grid grid-cols-3 gap-2 mb-6 text-xs text-center text-gray-400">
        <div class="card p-2">
          <div class="text-gray-300 font-medium">Thường</div>
          <div class="text-brand">{{ formatPrice(showtime.basePrice ?? 0) }}</div>
        </div>
        <div class="card p-2 border-seat-vip/30">
          <div class="text-seat-vip font-medium">VIP</div>
          <div class="text-brand">{{ formatPrice(showtime.vipPrice ?? 0) }}</div>
        </div>
        <div class="card p-2 border-seat-couple/30">
          <div class="text-seat-couple font-medium">Couple</div>
          <div class="text-brand">{{ formatPrice(showtime.couplePrice ?? 0) }}</div>
        </div>
      </div>

      <!-- Selection summary + CTA -->
      <Transition name="slide-up">
        <div v-if="bookingStore.seatCount > 0"
             class="sticky bottom-4 card p-4 flex flex-col sm:flex-row items-center justify-between gap-3 shadow-2xl border-brand/40">
          <div>
            <p class="text-sm text-gray-400">
              Đã chọn {{ bookingStore.seatCount }}/{{ MAX_SEATS }} ghế
            </p>
            <p class="font-bold text-lg">{{ formatPrice(bookingStore.totalPrice) }}</p>
            <p class="text-xs text-gray-500">
              {{ bookingStore.selectedList.map(s => s.seatCode).join(', ') }}
            </p>
          </div>
          <RouterLink :to="{ name: 'Checkout' }" class="btn-primary w-full sm:w-auto">
            Tiếp tục đặt vé →
          </RouterLink>
        </div>
      </Transition>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, watchEffect, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import dayjs from 'dayjs'
import 'dayjs/locale/vi'
dayjs.locale('vi')

import { showtimeApi }     from '@/api/showtimes'
import { movieApi }        from '@/api/movies'
import { useSeatMap }      from '@/composables/useSeatMap'
import { takenSelections } from '@/composables/seatSync'
import { pairToggle, withPartners } from '@/domain/seatPairs'
import { useCountdown }    from '@/composables/useCountdown'
import { useBookingStore } from '@/stores/booking'
import { useToast }        from '@/composables/useToast'
import SeatMap from '@/components/seat/SeatMap.vue'
import Spinner from '@/components/common/Spinner.vue'
import type { Showtime, SeatStatus } from '@/types'

const MAX_SEATS = 8
const SELECTION_MINUTES = 5

const route        = useRoute()
const showtime     = ref<Showtime | null>(null)
const posterUrl    = ref<string | null>(null)
const loading      = ref(true)
const loadError    = ref<string | null>(null)
const seatMap      = useSeatMap(route.params.id as string)
const bookingStore = useBookingStore()
const toast        = useToast()

const selectionDeadline = ref<string | null>(null)
const selectionCountdown = useCountdown(() => selectionDeadline.value)

async function loadData(): Promise<void> {
  loading.value  = true
  loadError.value = null
  expiredHandled = false
  try {
    showtime.value = await showtimeApi.getById(route.params.id as string)
    bookingStore.setContext(showtime.value, null)

    const [, movieData] = await Promise.all([
      seatMap.load(),
      movieApi.getById(showtime.value.movieId).catch(() => null)
    ])
    if (movieData) posterUrl.value = movieData.posterUrl ?? null

    seatMap.connectWs()

    selectionDeadline.value = new Date(Date.now() + SELECTION_MINUTES * 60 * 1000).toISOString()
    selectionCountdown.start()
  } catch (e) {
    loadError.value = (e as Error).message || 'Lỗi không xác định'
  } finally {
    loading.value = false
  }
}

function reload(): void { loadData() }

onMounted(loadData)

// A seat the user picked was held or booked by someone else (live update or resync): drop it.
// Holds are only taken at checkout, so on this page any non-AVAILABLE selected seat is not ours.
watch(seatMap.seats, seats => {
  // A couple seat cannot be kept without its partner, so a half-taken pair goes as a whole.
  const removed = bookingStore.removeSeats(withPartners(takenSelections(seats, bookingStore.selected.keys()), seats))
  if (removed.length > 0) {
    toast.error(`Ghế ${removed.map(s => s.seatCode).join(', ')} vừa được người khác chọn`)
  }
})

// When selection timer expires, clear selection
let expiredHandled = false
watchEffect(() => {
  if (selectionCountdown.isExpired.value && !expiredHandled && !loading.value) {
    expiredHandled = true
    bookingStore.clearSelection()
    toast.error('Hết thời gian chọn ghế. Vui lòng chọn lại.')
  }
})

function handleToggleSeat(seat: SeatStatus): void {
  const seats = seatMap.seats.value
  const change = pairToggle(seat, seats, new Set(bookingStore.selected.keys()))
  if ('error' in change) {
    toast.error(change.error)
    return
  }
  if (bookingStore.seatCount + change.add.length > MAX_SEATS) {
    toast.error(`Bạn chỉ có thể chọn tối đa ${MAX_SEATS} ghế`)
    return
  }
  bookingStore.removeSeats(change.remove)
  const byId = new Map(seats.map(s => [s.seatId, s]))
  change.add.forEach(id => { const s = byId.get(id); if (s) bookingStore.toggleSeat(s) })
}

function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}
</script>
