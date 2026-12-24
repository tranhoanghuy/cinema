<template>
  <div class="w-full overflow-x-auto">
    <!-- Screen indicator -->
    <div class="flex flex-col items-center mb-8 select-none">
      <div class="w-3/4 max-w-xs h-2 bg-gradient-to-b from-white/30 to-transparent rounded-t-full shadow-[0_0_16px_4px_rgba(255,255,255,0.08)]" />
      <p class="text-xs text-gray-500 mt-1.5 tracking-widest uppercase">Màn hình</p>
    </div>

    <!-- Seat grid. w-max + mx-auto centres it when it fits and lets it scroll from the first seat
         when it does not; items-center on the scroll box itself clipped the left side on phones (F-17). -->
    <div class="w-max mx-auto flex flex-col items-center gap-2 px-2">
      <div v-for="[row, rowSeats] in seatsByRow" :key="row" class="flex items-center gap-1.5">
        <!-- Row label -->
        <span class="w-5 text-center text-xs text-gray-600 shrink-0 select-none font-mono">{{ row }}</span>

        <!-- Seats with aisle / couple-pair spacers -->
        <div class="flex items-center gap-1">
          <template v-for="(seat, index) in rowSeats" :key="seat.seatId">
            <!-- Aisle gap after col 5 (non-couple rows) -->
            <div v-if="needsAisle(seat)" class="w-5 shrink-0" />
            <!-- Couple pair gap: before col 3,5,7,9 in couple rows -->
            <div v-else-if="needsPairGap(seat)" class="w-2 shrink-0" />

            <button
              :disabled="!isSelectable(seat)"
              :title="`${seat.seatCode} — ${formatCategory(seat.category)} — ${formatPrice(seat.unitPrice)}`"
              :class="['seat-btn shrink-0', seatClass(seat), seat.category === 'COUPLE' ? 'w-9' : 'w-7']"
              @click="$emit('toggle', seat)"
            >
              <span class="text-[9px] leading-none select-none font-mono">{{ colNum(seat.seatCode) }}</span>
            </button>
          </template>
        </div>
      </div>
    </div>

    <!-- Legend -->
    <div class="flex flex-wrap justify-center gap-x-5 gap-y-2 mt-8 text-xs text-gray-400">
      <div v-for="item in legend" :key="item.label" class="flex items-center gap-1.5">
        <div :class="['w-4 h-4 rounded-sm border', item.border, item.bg]" />
        <span>{{ item.label }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { SeatStatus } from '@/types'

const props = withDefaults(defineProps<{
  seatsByRow: [string, SeatStatus[]][]
  selectedIds?: Map<string, SeatStatus>
}>(), {
  selectedIds: () => new Map<string, SeatStatus>()
})

defineEmits<{ toggle: [seat: SeatStatus] }>()

const legend = [
  { label: 'Trống',     bg: 'bg-seat-available/20', border: 'border-seat-available' },
  { label: 'Đang chọn', bg: 'bg-seat-selected',     border: 'border-seat-selected' },
  { label: 'Đang giữ',  bg: 'bg-seat-held/70',      border: 'border-seat-held' },
  { label: 'Đã bán',    bg: 'bg-seat-booked',        border: 'border-gray-600' },
  { label: 'VIP',       bg: 'bg-seat-vip/20',        border: 'border-seat-vip' },
  { label: 'Couple',    bg: 'bg-seat-couple/20',     border: 'border-seat-couple' },
]

function colNumeric(code: string): number {
  return parseInt(code.replace(/\D/g, ''), 10)
}

function needsAisle(seat: SeatStatus): boolean {
  return seat.category !== 'COUPLE' && colNumeric(seat.seatCode) === 6
}

function needsPairGap(seat: SeatStatus): boolean {
  if (seat.category !== 'COUPLE') return false
  const col = colNumeric(seat.seatCode)
  return col % 2 === 1 && col > 1
}

function isSelectable(seat: SeatStatus): boolean {
  return seat.status === 'AVAILABLE'
}

function seatClass(seat: SeatStatus): string {
  if (props.selectedIds.has(seat.seatId)) {
    return 'bg-seat-selected text-white shadow-[0_0_8px_2px_rgba(59,130,246,0.4)]'
  }
  if (seat.status === 'HELD') {
    return 'bg-seat-held/70 text-black cursor-not-allowed animate-pulse'
  }
  if (seat.status === 'BOOKED' || seat.status === 'UNAVAILABLE') {
    return 'bg-seat-booked text-gray-600 cursor-not-allowed'
  }
  // AVAILABLE — style by category
  if (seat.category === 'VIP') {
    return 'bg-seat-vip/20 border border-seat-vip text-seat-vip hover:bg-seat-vip hover:text-white'
  }
  if (seat.category === 'COUPLE') {
    return 'bg-seat-couple/20 border border-seat-couple text-seat-couple hover:bg-seat-couple hover:text-white'
  }
  return 'bg-seat-available/20 border border-seat-available text-seat-available hover:bg-seat-available hover:text-black'
}

function colNum(code: string): string {
  return code.replace(/\D/g, '')
}

function formatCategory(cat: string): string {
  return ({ STANDARD: 'Thường', VIP: 'VIP', COUPLE: 'Couple' } as Record<string, string>)[cat] ?? cat
}

function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}
</script>

<style scoped>
.seat-btn {
  @apply h-7 rounded-sm flex items-center justify-center
         transition-all duration-150 cursor-pointer
         disabled:cursor-not-allowed;
}
</style>
