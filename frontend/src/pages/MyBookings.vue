<template>
  <div class="max-w-3xl mx-auto px-4 py-8">
    <h1 class="text-2xl font-bold mb-6">Lịch sử đặt vé</h1>

    <!-- Filter tabs -->
    <div class="flex gap-2 mb-6 border-b border-surface-border">
      <button v-for="tab in tabs" :key="tab.value"
              @click="activeTab = tab.value"
              :class="['px-4 py-2.5 text-sm font-medium -mb-px border-b-2 transition-colors',
                       activeTab === tab.value
                         ? 'border-brand text-white'
                         : 'border-transparent text-gray-500 hover:text-gray-300']">
        {{ tab.label }}
      </button>
    </div>

    <Spinner v-if="loading" wrap />

    <div v-else-if="bookings.length" class="space-y-3">
      <div v-for="b in bookings" :key="b.bookingId"
           class="card p-4 hover:border-surface-hover transition-colors">
        <div class="flex items-start justify-between gap-3">
          <div class="space-y-1 flex-1 min-w-0">
            <p class="font-semibold line-clamp-1">{{ b.movieTitle || 'Phim' }}</p>
            <p class="text-sm text-gray-400">
              {{ b.cinemaName }} · {{ dayjs(b.showtimeStart).format('HH:mm DD/MM/YYYY') }}
            </p>
            <p class="text-xs text-gray-500">
              {{ b.seats?.map(s => s.seatCode ?? s).join(', ') }}  ·  {{ b.seats?.length ?? b.itemCount }} ghế
            </p>
          </div>
          <div class="text-right shrink-0">
            <span :class="['badge', statusBadge(b.status)]">{{ statusLabel(b.status) }}</span>
            <p class="text-brand font-bold mt-1">{{ formatPrice(b.finalAmount ?? b.totalAmount ?? 0) }}</p>
          </div>
        </div>

        <div class="flex gap-2 mt-3 pt-3 border-t border-surface-border">
          <RouterLink :to="{ name: 'BookingConfirmation', params: { id: b.bookingId } }"
                      class="btn-ghost text-xs py-1.5 px-3">
            Chi tiết
          </RouterLink>
          <RouterLink v-if="b.status === 'CONFIRMED'"
                      :to="{ name: 'MyTickets' }"
                      class="btn-ghost text-xs py-1.5 px-3">
            E-Ticket
          </RouterLink>
          <button v-if="canCancel(b.status)"
                  @click="confirmCancel(b)"
                  class="ml-auto text-xs text-red-400 hover:text-red-300 transition-colors">
            Hủy đặt vé
          </button>
        </div>
      </div>

      <!-- Pagination -->
      <div class="flex justify-center gap-2 mt-6">
        <button @click="loadPage(page - 1)" :disabled="page === 0" class="btn-ghost px-3 py-1.5 text-sm">
          ← Trước
        </button>
        <span class="px-3 py-1.5 text-sm text-gray-400">Trang {{ page + 1 }}</span>
        <button @click="loadPage(page + 1)" :disabled="!hasMore" class="btn-ghost px-3 py-1.5 text-sm">
          Sau →
        </button>
      </div>
    </div>

    <div v-else class="text-center py-16 text-gray-500">
      <p class="text-4xl mb-3">🎬</p>
      <p>Bạn chưa có đặt vé nào.</p>
      <RouterLink to="/" class="btn-primary mt-4 inline-flex">Đặt vé ngay</RouterLink>
    </div>

    <!-- Cancel confirm modal -->
    <Modal v-model="showCancelModal" title="Hủy đặt vé" size="sm">
      <p class="text-gray-300 text-sm mb-4">
        Bạn có chắc chắn muốn hủy đặt vé này? Hành động này không thể hoàn tác.
      </p>
      <div class="flex gap-2">
        <button @click="showCancelModal = false" class="btn-ghost flex-1">Không</button>
        <button @click="doCancel" :disabled="cancelling" class="btn-primary flex-1 bg-red-600 hover:bg-red-500">
          {{ cancelling ? 'Đang hủy...' : 'Xác nhận hủy' }}
        </button>
      </div>
    </Modal>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, onMounted } from 'vue'
import dayjs from 'dayjs'
import { bookingApi } from '@/api/bookings'
import Modal          from '@/components/common/Modal.vue'
import Spinner        from '@/components/common/Spinner.vue'
import { useToast }   from '@/composables/useToast'
import type { Booking, BookingStatus, PagedResponse } from '@/types'
import { inProgress } from '@/domain/bookingStatus'

const toast = useToast()

const bookings      = ref<Booking[]>([])
const loading       = ref(true)
const page          = ref(0)
const hasMore       = ref(false)
const activeTab     = ref<BookingStatus | ''>('')
const showCancelModal = ref(false)
const cancelling      = ref(false)
const cancelTarget    = ref<Booking | null>(null)

const tabs: { label: string; value: BookingStatus | '' }[] = [
  { label: 'Tất cả',         value: '' },
  { label: 'Đã xác nhận',    value: 'CONFIRMED' },
  { label: 'Chờ thanh toán', value: 'PAYMENT_PENDING' },
  { label: 'Đã hủy',         value: 'CANCELLED' }
]

async function loadPage(p: number): Promise<void> {
  loading.value = true
  try {
    const result = await bookingApi.listMine(p, 10, activeTab.value || undefined)
    if (Array.isArray(result)) {
      bookings.value = result
      hasMore.value  = false
    } else {
      const paged = result as PagedResponse<Booking>
      bookings.value = paged.content
      hasMore.value  = paged.content.length === 10
      page.value     = p
    }
  } finally {
    loading.value = false
  }
}

watch(activeTab, () => loadPage(0))
onMounted(() => loadPage(0))

function confirmCancel(booking: Booking): void {
  cancelTarget.value = booking
  showCancelModal.value = true
}

async function doCancel(): Promise<void> {
  if (!cancelTarget.value) return
  cancelling.value = true
  try {
    await bookingApi.cancel(cancelTarget.value.bookingId)
    showCancelModal.value = false
    toast.success('Đã hủy đặt vé thành công')
    loadPage(page.value)
  } catch (e) {
    toast.error((e as Error).message)
  } finally {
    cancelling.value = false
  }
}

function canCancel(status: BookingStatus): boolean {
  return inProgress(status)
}

function statusLabel(s: string): string {
  return ({
    CONFIRMED: 'Đã xác nhận', PAYMENT_PENDING: 'Chờ thanh toán', CONFIRMING: 'Đang xác nhận',
    COMPENSATING: 'Đang hoàn tác', CANCELLED: 'Đã hủy', FAILED: 'Thất bại'
  } as Record<string, string>)[s] ?? 'Đang xử lý'
}

function statusBadge(s: string): string {
  return ({
    CONFIRMED:       'bg-green-900 text-green-300',
    PAYMENT_PENDING: 'bg-yellow-900 text-yellow-400',
    CANCELLED:       'bg-gray-700 text-gray-400',
    FAILED:          'bg-red-900 text-red-400'
  } as Record<string, string>)[s] ?? 'bg-blue-900 text-blue-300'
}

function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}
</script>
