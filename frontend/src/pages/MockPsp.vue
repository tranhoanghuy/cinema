<template>
  <div class="max-w-md mx-auto px-4 py-12">
    <Spinner v-if="loading" wrap />

    <div v-else-if="loadError" class="card p-6 text-center space-y-3">
      <p class="text-red-400">{{ loadError }}</p>
      <RouterLink :to="{ name: 'MyBookings' }" class="text-brand">Xem lịch sử đặt vé</RouterLink>
    </div>

    <div v-else-if="payment" class="card p-6 space-y-5 animate-slide-up">
      <div class="text-center space-y-1">
        <p class="text-xs uppercase tracking-wide text-yellow-400">Cổng thanh toán giả lập (demo)</p>
        <h1 class="text-xl font-bold">Xác nhận thanh toán</h1>
      </div>

      <div class="text-sm space-y-2">
        <div class="flex justify-between">
          <span class="text-gray-500">Mã thanh toán</span>
          <span class="font-mono">{{ payment.id.slice(-12).toUpperCase() }}</span>
        </div>
        <div class="flex justify-between">
          <span class="text-gray-500">Số tiền</span>
          <span class="font-bold text-brand">{{ formatPrice(payment.amount) }}</span>
        </div>
      </div>

      <template v-if="canPay">
        <p v-if="payment.expiresAt" class="text-center text-sm"
           :class="countdown.isWarning.value ? 'text-yellow-400' : 'text-gray-400'">
          Phiên thanh toán còn <span class="font-mono font-semibold">{{ countdown.display.value }}</span>
        </p>
        <button class="btn-primary w-full" :disabled="submitting" @click="pay('SUCCESS')">
          Thanh toán thành công
        </button>
        <button class="btn-ghost w-full" :disabled="submitting" @click="pay('FAILED')">
          Thanh toán thất bại
        </button>
        <p class="text-xs text-gray-500 text-center">
          Máy chủ sẽ ký webhook bằng HMAC và gửi tới payment-service như một PSP thật.
        </p>
      </template>
      <p v-else-if="payment.status === 'PENDING'" class="text-center text-sm text-red-400">
        Phiên thanh toán đã hết hạn, bạn chưa bị trừ tiền.
        <RouterLink :to="confirmationRoute" class="text-brand">Xem đặt vé</RouterLink>
      </p>
      <p v-else class="text-center text-sm text-gray-400">
        Thanh toán này đã ở trạng thái {{ payment.status }}.
        <RouterLink :to="confirmationRoute" class="text-brand">Xem đặt vé</RouterLink>
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { paymentApi, type MockOutcome, type Payment } from '@/api/payments'
import { useToast } from '@/composables/useToast'
import Spinner from '@/components/common/Spinner.vue'
import { useCountdown } from '@/composables/useCountdown'
import { paymentSessionOpen } from '@/domain/paymentSession'

const route  = useRoute()
const router = useRouter()
const toast  = useToast()

const bookingId  = route.params.bookingId as string
const payment    = ref<Payment | null>(null)
const loading    = ref(true)
const loadError  = ref('')
const submitting = ref(false)

const countdown = useCountdown(() => payment.value?.expiresAt)
// Re-evaluated every tick through countdown.remaining, so the buttons lock at the deadline.
const canPay = computed(() => {
  void countdown.remaining.value
  return payment.value !== null && paymentSessionOpen(payment.value, Date.now())
})

const confirmationRoute = computed(() => ({ name: 'BookingConfirmation', params: { id: bookingId } }))

onMounted(async () => {
  try {
    payment.value = await paymentApi.getByBooking(bookingId)
    countdown.start()
  } catch (e) {
    loadError.value = (e as Error).message
  } finally {
    loading.value = false
  }
})

async function pay(outcome: MockOutcome): Promise<void> {
  if (!payment.value) return
  submitting.value = true
  try {
    await paymentApi.mockCheckout(payment.value.id, outcome)
    await router.push(confirmationRoute.value)
  } catch (e) {
    toast.error((e as Error).message)
    submitting.value = false
  }
}

function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}
</script>
