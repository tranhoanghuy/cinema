<template>
  <div class="max-w-lg mx-auto px-4 py-12 text-center">
    <Spinner v-if="loading" wrap />

    <div v-else-if="booking" class="space-y-6 animate-slide-up">
      <!-- Status icon -->
      <div :class="['mx-auto w-20 h-20 rounded-full flex items-center justify-center text-4xl',
                    statusColor]">
        {{ statusIcon }}
      </div>

      <div>
        <h1 class="text-2xl font-bold">{{ statusTitle }}</h1>
        <p class="text-gray-400 mt-1">{{ statusDesc }}</p>
      </div>

      <!-- Seat hold countdown (shown while waiting for payment) -->
      <div v-if="showCountdown"
           class="card p-4 flex flex-col items-center gap-1"
           :class="holdCountdown.isWarning.value
             ? 'border-red-700 bg-red-900/20'
             : 'border-yellow-700/50 bg-yellow-900/10'">
        <p class="text-xs text-gray-500 uppercase tracking-wide">Ghế được giữ trong</p>
        <span class="font-mono text-4xl font-bold tabular-nums"
              :class="holdCountdown.isWarning.value ? 'text-red-400' : 'text-yellow-300'">
          {{ holdCountdown.display.value }}
        </span>
        <p class="text-xs text-gray-500 mt-0.5">
          {{ holdCountdown.isWarning.value ? 'Vui lòng thanh toán ngay!' : 'Hoàn tất thanh toán trước khi hết giờ' }}
        </p>
      </div>
      <div v-else-if="holdExpired" class="card p-3 border-red-700 bg-red-900/20 text-red-400 text-sm">
        ⏰ Thời gian giữ ghế đã hết. Đặt vé có thể bị hủy tự động.
      </div>

      <!-- Booking details card -->
      <div class="card p-5 text-left space-y-2 text-sm">
        <div class="flex justify-between">
          <span class="text-gray-500">Mã đặt vé</span>
          <span class="font-mono font-medium">{{ booking.bookingId?.slice(-12).toUpperCase() }}</span>
        </div>
        <div v-if="booking.movieTitle" class="flex justify-between gap-4">
          <span class="text-gray-500">Phim</span>
          <span class="font-medium text-right">{{ booking.movieTitle }}</span>
        </div>
        <div v-if="showtimeLine(booking)" class="flex justify-between gap-4">
          <span class="text-gray-500">Suất chiếu</span>
          <span class="text-right">{{ showtimeLine(booking) }}<template v-if="booking.screenName"> · {{ booking.screenName }}</template></span>
        </div>
        <div v-if="booking.seats?.length" class="flex justify-between gap-4">
          <span class="text-gray-500">Ghế</span>
          <span class="font-mono text-right">{{ booking.seats.map(s => s.seatCode).join(', ') }}</span>
        </div>
        <div class="flex justify-between">
          <span class="text-gray-500">Trạng thái</span>
          <span :class="statusTextColor">{{ statusLabel(booking.status) }}</span>
        </div>
        <div class="flex justify-between">
          <span class="text-gray-500">Tổng tiền</span>
          <span class="font-bold text-brand">{{ formatPrice(booking.finalAmount ?? booking.totalAmount ?? 0) }}</span>
        </div>
      </div>

      <!-- Payment redirect info -->
      <div v-if="booking.paymentUrl && awaitingPayment(booking.status)" class="card p-4 space-y-3">
        <p class="text-sm text-gray-400">Nhấn nút bên dưới để thanh toán</p>
        <!-- An in-app path (the mock PSP) stays in this tab so it can return here; a real PSP opens in a new one. -->
        <RouterLink v-if="payTarget?.kind === 'route'" :to="payTarget.path" class="btn-primary w-full">
          Thanh toán ngay →
        </RouterLink>
        <a v-else-if="payTarget?.kind === 'external'" :href="payTarget.url" rel="noopener" class="btn-primary w-full">
          Thanh toán ngay →
        </a>
      </div>

      <!-- Waiting message for pending without URL -->
      <div v-else-if="inProgress(booking.status)" class="text-sm text-yellow-400">
        ⏳ Đang chờ xác nhận thanh toán...
      </div>

      <!-- Actions -->
      <div class="flex flex-col sm:flex-row gap-3 justify-center">
        <RouterLink :to="{ name: 'MyBookings' }" class="btn-ghost">
          Xem lịch sử đặt vé
        </RouterLink>
        <!-- Tickets only exist once the booking is paid and confirmed (F-20). -->
        <RouterLink v-if="booking.status === 'CONFIRMED'" :to="{ name: 'MyTickets' }" class="btn-primary">
          Xem E-Ticket
        </RouterLink>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRoute } from 'vue-router'
import { bookingApi } from '@/api/bookings'
import { useCountdown } from '@/composables/useCountdown'
import Spinner from '@/components/common/Spinner.vue'
import type { Booking, BookingStatus } from '@/types'
import { awaitingPayment, inProgress, statusLabel } from '@/domain/bookingStatus'
import { showtimeLine } from '@/domain/bookingDisplay'
import { paymentTarget } from '@/domain/paymentRedirect'

const route   = useRoute()
const booking = ref<Booking | null>(null)
const payTarget = computed(() => paymentTarget(booking.value?.paymentUrl))
const loading = ref(true)
let pollTimer: ReturnType<typeof setInterval> | null = null

const holdCountdown = useCountdown(() => booking.value?.expiresAt)
const holdExpired   = ref(false)

const showCountdown = computed(() =>
  !holdCountdown.isExpired.value &&
  !!booking.value && inProgress(booking.value.status)
)

watch(() => holdCountdown.isExpired.value, expired => {
  if (expired && booking.value && awaitingPayment(booking.value.status)) holdExpired.value = true
})

onMounted(async () => {
  await loadBooking()
  if (booking.value?.expiresAt) holdCountdown.start()

  pollTimer = setInterval(async () => {
    if (booking.value && inProgress(booking.value.status)) {
      await loadBooking()
    } else {
      if (pollTimer) clearInterval(pollTimer)
    }
  }, 3000)
})

onUnmounted(() => { if (pollTimer) clearInterval(pollTimer) })

async function loadBooking(): Promise<void> {
  try {
    booking.value = await bookingApi.getById(route.params.id as string)
  } finally {
    loading.value = false
  }
}

type StatusInfo = { icon: string; color: string; title: string; desc: string; textColor: string }

const PROCESSING: StatusInfo = { icon: '⏳', color: 'bg-yellow-900/40', title: 'Đang xử lý...',        desc: 'Hệ thống đang xử lý đặt vé của bạn...',                     textColor: 'text-yellow-400' }

const statusMap: Record<BookingStatus, StatusInfo> = {
  CONFIRMED:       { icon: '✅', color: 'bg-green-900/40',  title: 'Đặt vé thành công!',  desc: 'Vé của bạn đã được xác nhận. Kiểm tra E-Ticket bên dưới.', textColor: 'text-green-400' },
  PAYMENT_PENDING: { icon: '⏳', color: 'bg-yellow-900/40', title: 'Đang chờ thanh toán', desc: 'Hoàn tất thanh toán trước khi ghế được giải phóng.',         textColor: 'text-yellow-400' },
  INITIATED:       PROCESSING,
  SEATS_HELD:      PROCESSING,
  VOUCHER_APPLIED: PROCESSING,
  CONFIRMING:      { icon: '⏳', color: 'bg-yellow-900/40', title: 'Đang xác nhận vé...', desc: 'Đã nhận thanh toán, đang xác nhận ghế của bạn.',             textColor: 'text-yellow-400' },
  COMPENSATING:    { icon: '↩️', color: 'bg-red-900/40',    title: 'Đang hoàn tác...',    desc: 'Đặt vé không thành công, đang giải phóng ghế và hoàn tiền.', textColor: 'text-red-400' },
  CANCELLED:       { icon: '❌', color: 'bg-red-900/40',    title: 'Đặt vé đã hủy',       desc: 'Đặt vé đã bị hủy. Ghế đã được giải phóng.',                 textColor: 'text-red-400' },
  FAILED:          { icon: '❌', color: 'bg-red-900/40',    title: 'Đặt vé thất bại',     desc: 'Đã có lỗi xảy ra. Vui lòng thử lại.',                       textColor: 'text-red-400' }
}

const currentStatus = computed<StatusInfo>(() =>
  booking.value?.status ? statusMap[booking.value.status] : statusMap.CONFIRMED)

const statusIcon      = computed(() => currentStatus.value.icon)
const statusColor     = computed(() => currentStatus.value.color)
const statusTitle     = computed(() => currentStatus.value.title)
const statusDesc      = computed(() => currentStatus.value.desc)
const statusTextColor = computed(() => currentStatus.value.textColor)

function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}
</script>
