<template>
  <div class="max-w-2xl mx-auto px-4 py-8 space-y-4">

    <!-- No context guard -->
    <div v-if="!bookingStore.showtime || bookingStore.seatCount === 0"
         class="text-center py-16 text-gray-500">
      <p>Không có thông tin ghế.
        <RouterLink to="/" class="text-brand">Quay lại trang chủ</RouterLink>
      </p>
    </div>

    <template v-else>
      <!-- ── Section 1: Tóm tắt đơn hàng ─────────────────────────── -->
      <div class="card p-5 space-y-4">
        <h2 class="font-semibold text-sm uppercase tracking-wide text-gray-500">Thông tin đặt vé</h2>

        <!-- Movie & showtime row -->
        <div class="flex gap-4">
          <img v-if="posterUrl" :src="posterUrl" alt=""
               class="w-14 h-20 rounded-lg object-cover shrink-0" />
          <div class="min-w-0 space-y-1">
            <p class="font-bold truncate">{{ bookingStore.showtime.movieTitle }}</p>
            <p class="text-sm text-gray-400">
              {{ bookingStore.showtime.cinemaName }}
            </p>
            <p class="text-sm text-gray-400">{{ bookingStore.showtime.screenName }}</p>
            <p class="text-sm text-brand font-medium">
              {{ dayjs(bookingStore.showtime.startTime).format('HH:mm — dddd, DD/MM/YYYY') }}
            </p>
            <div class="flex gap-2 text-xs">
              <span class="badge bg-surface-hover text-gray-400">{{ bookingStore.showtime.format }}</span>
            </div>
          </div>
        </div>

        <!-- Seat breakdown -->
        <div class="border-t border-surface-border pt-3 space-y-1.5">
          <p class="text-xs uppercase tracking-wide text-gray-500 mb-2">🪑 Ghế đã chọn</p>
          <div v-for="s in bookingStore.selectedList" :key="s.seatId"
               class="flex justify-between text-sm">
            <span class="text-gray-300">
              {{ s.seatCode }}
              <span class="text-xs text-gray-500 ml-1">({{ formatCategory(s.category) }})</span>
            </span>
            <span class="font-medium">{{ formatPrice(s.unitPrice) }}</span>
          </div>
        </div>
      </div>

      <!-- ── Section 2: Combo ──────────────────────────────────────── -->
      <div class="card p-5 space-y-4">
        <h2 class="font-semibold text-sm uppercase tracking-wide text-gray-500">
          🍿 Thêm combo <span class="normal-case font-normal text-gray-600">(tuỳ chọn)</span>
        </h2>

        <div v-if="combosLoading" class="flex justify-center py-4">
          <div class="w-5 h-5 border-2 border-brand border-t-transparent rounded-full animate-spin" />
        </div>

        <div v-else class="grid grid-cols-1 sm:grid-cols-2 gap-2">
          <div v-for="combo in combos" :key="combo.id"
               class="flex items-center gap-3 p-3 rounded-lg border transition-colors"
               :class="comboCount(combo.id) > 0
                 ? 'border-brand/60 bg-brand/5'
                 : 'border-surface-border hover:border-surface-hover'">

            <span class="text-2xl shrink-0">{{ combo.icon }}</span>

            <div class="flex-1 min-w-0">
              <p class="text-sm font-medium truncate">{{ combo.name }}</p>
              <p class="text-xs text-gray-500 truncate">{{ combo.description }}</p>
              <p class="text-sm text-brand font-semibold mt-0.5">{{ formatPrice(combo.price) }}</p>
            </div>

            <!-- Quantity control -->
            <div class="flex items-center gap-1 shrink-0">
              <button v-if="comboCount(combo.id) > 0"
                      @click="decrementCombo(combo)"
                      class="w-7 h-7 rounded-full border border-surface-border flex items-center justify-center
                             text-gray-400 hover:text-white hover:border-gray-500 transition-colors text-lg">
                −
              </button>
              <span v-if="comboCount(combo.id) > 0"
                    class="w-6 text-center text-sm font-bold tabular-nums">
                {{ comboCount(combo.id) }}
              </span>
              <button @click="incrementCombo(combo)"
                      class="w-7 h-7 rounded-full border flex items-center justify-center
                             text-sm font-bold transition-colors"
                      :class="comboCount(combo.id) > 0
                        ? 'border-brand text-brand hover:bg-brand hover:text-white'
                        : 'border-surface-border text-gray-400 hover:text-white hover:border-gray-500'">
                +
              </button>
            </div>
          </div>
        </div>

        <!-- Combo subtotal -->
        <div v-if="comboTotal > 0" class="flex justify-between text-sm border-t border-surface-border pt-3">
          <span class="text-gray-400">Tổng combo</span>
          <span class="font-medium text-brand">{{ formatPrice(comboTotal) }}</span>
        </div>
      </div>

      <!-- ── Section 3: Mã giảm giá ───────────────────────────────── -->
      <div class="card p-5 space-y-3">
        <h2 class="font-semibold text-sm uppercase tracking-wide text-gray-500">🎟️ Mã giảm giá</h2>

        <div class="flex gap-2">
          <input v-model="voucherCode" type="text" placeholder="Nhập mã voucher"
                 class="input flex-1 uppercase tracking-widest"
                 :disabled="voucherApplied"
                 @keyup.enter="applyVoucher" />
          <button @click="voucherApplied ? removeVoucher() : applyVoucher()"
                  :disabled="applyingVoucher || (!voucherApplied && !voucherCode.trim())"
                  class="btn-ghost shrink-0 min-w-[80px]">
            <span v-if="applyingVoucher"
                  class="w-4 h-4 border-2 border-current border-t-transparent rounded-full animate-spin inline-block" />
            <span v-else-if="voucherApplied" class="text-green-400">✓ Bỏ</span>
            <span v-else>Áp dụng</span>
          </button>
        </div>

        <p v-if="voucherError" class="text-red-400 text-xs flex items-center gap-1">
          <span>⚠</span> {{ voucherError }}
        </p>
        <div v-if="voucherApplied && discount > 0"
             class="flex justify-between text-sm text-green-400">
          <span>Giảm giá</span>
          <span>−{{ formatPrice(discount) }}</span>
        </div>
        <p v-else-if="voucherApplied && discount === 0"
           class="text-yellow-400 text-xs">
          Mã sẽ được xác nhận khi thanh toán
        </p>
      </div>

      <!-- ── Section 4: Phương thức thanh toán ────────────────────── -->
      <div class="card p-5 space-y-3">
        <h2 class="font-semibold text-sm uppercase tracking-wide text-gray-500">💳 Phương thức thanh toán</h2>

        <div class="grid grid-cols-2 gap-2">
          <label v-for="m in paymentMethods" :key="m.value"
                 :class="['flex items-center gap-3 p-3 rounded-xl border cursor-pointer transition-all',
                          paymentMethod === m.value
                            ? 'border-brand bg-brand/10 shadow-[0_0_0_1px_rgba(229,9,20,0.3)]'
                            : 'border-surface-border hover:border-surface-hover']">
            <input type="radio" v-model="paymentMethod" :value="m.value" class="sr-only" />
            <div :class="['w-9 h-9 rounded-lg flex items-center justify-center text-lg shrink-0', m.bg]">
              {{ m.icon }}
            </div>
            <div>
              <p class="text-sm font-medium">{{ m.label }}</p>
              <p class="text-xs text-gray-500">{{ m.sub }}</p>
            </div>
          </label>
        </div>
      </div>

      <!-- ── Section 5: Tổng hợp & Submit ─────────────────────────── -->
      <div class="card p-5 space-y-3">
        <div class="space-y-2 text-sm">
          <div class="flex justify-between text-gray-400">
            <span>Vé ({{ bookingStore.seatCount }} ghế)</span>
            <span>{{ formatPrice(bookingStore.totalPrice) }}</span>
          </div>
          <div v-if="comboTotal > 0" class="flex justify-between text-gray-400">
            <span>Combo</span>
            <span>{{ formatPrice(comboTotal) }}</span>
          </div>
          <div v-if="discount > 0" class="flex justify-between text-green-400">
            <span>Giảm giá</span>
            <span>−{{ formatPrice(discount) }}</span>
          </div>
          <div class="flex justify-between font-bold text-lg border-t border-surface-border pt-3 mt-1">
            <span>Tổng cộng</span>
            <span class="text-brand">{{ formatPrice(grandTotal) }}</span>
          </div>
        </div>

        <button @click="submitBooking" :disabled="submitting || !paymentMethod"
                class="btn-primary w-full py-3.5 text-base font-semibold">
          <span v-if="submitting" class="flex items-center justify-center gap-2">
            <span class="w-4 h-4 border-2 border-white border-t-transparent rounded-full animate-spin" />
            Đang xử lý...
          </span>
          <span v-else>Đặt vé — {{ formatPrice(grandTotal) }}</span>
        </button>

        <p v-if="submitError" class="text-red-400 text-xs text-center">{{ submitError }}</p>

        <p class="text-xs text-gray-600 text-center">
          Bằng cách đặt vé, bạn đồng ý với điều khoản sử dụng của CineTix.
        </p>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { paymentTarget } from '@/domain/paymentRedirect'
import { useRouter } from 'vue-router'
import dayjs from 'dayjs'
import 'dayjs/locale/vi'
dayjs.locale('vi')

import { bookingApi }    from '@/api/bookings'
import { comboApi }      from '@/api/combos'
import { promotionApi }  from '@/api/promotions'
import { movieApi }      from '@/api/movies'
import { useBookingStore } from '@/stores/booking'
import { useToast }        from '@/composables/useToast'
import type { Combo } from '@/types'

const router       = useRouter()
const bookingStore = useBookingStore()
const toast        = useToast()

// ── Movie poster ─────────────────────────────────────────────────────────
const posterUrl = ref<string | null>(null)

// ── Combo state ───────────────────────────────────────────────────────────
const combos        = ref<Combo[]>([])
const combosLoading = ref(true)
const comboQuantity = ref<Map<string, number>>(new Map())

function comboCount(id: string): number {
  return comboQuantity.value.get(id) ?? 0
}

function incrementCombo(combo: Combo) {
  comboQuantity.value.set(combo.id, (comboQuantity.value.get(combo.id) ?? 0) + 1)
}

function decrementCombo(combo: Combo) {
  const cur = comboQuantity.value.get(combo.id) ?? 0
  if (cur <= 1) comboQuantity.value.delete(combo.id)
  else comboQuantity.value.set(combo.id, cur - 1)
}

const comboTotal = computed(() => {
  let total = 0
  for (const combo of combos.value) {
    const qty = comboQuantity.value.get(combo.id) ?? 0
    total += combo.price * qty
  }
  return total
})

const selectedCombos = computed(() =>
  combos.value
    .filter(c => (comboQuantity.value.get(c.id) ?? 0) > 0)
    .map(c => ({
      comboId:   c.id,
      name:      c.name,
      quantity:  comboQuantity.value.get(c.id)!,
      unitPrice: c.price
    }))
)

// ── Voucher state ─────────────────────────────────────────────────────────
const voucherCode    = ref('')
const voucherApplied = ref(false)
const applyingVoucher = ref(false)
const voucherError   = ref('')
const discount       = ref(0)

// ── Payment method ────────────────────────────────────────────────────────
const paymentMethod = ref('VNPAY')

const paymentMethods = [
  { value: 'MOMO',          label: 'MoMo',      sub: 'Ví điện tử',  icon: 'M', bg: 'bg-pink-600 text-white' },
  { value: 'VNPAY',         label: 'VNPay',     sub: 'QR / thẻ ATM', icon: '₫', bg: 'bg-blue-600 text-white' },
  { value: 'ZALOPAY',       label: 'ZaloPay',   sub: 'Ví điện tử',  icon: 'Z', bg: 'bg-sky-500 text-white' },
  { value: 'BANK_TRANSFER', label: 'Ngân hàng', sub: 'Chuyển khoản', icon: '🏦', bg: 'bg-surface-hover' }
]

// ── Grand total ───────────────────────────────────────────────────────────
const grandTotal = computed(() =>
  bookingStore.totalPrice + comboTotal.value - discount.value
)

// ── Submit state ──────────────────────────────────────────────────────────
const submitting  = ref(false)
const submitError = ref('')

// ── Init ──────────────────────────────────────────────────────────────────
onMounted(async () => {
  if (!bookingStore.showtime || bookingStore.seatCount === 0) {
    router.replace({ name: 'Home' })
    return
  }

  const [combosData, movieData] = await Promise.all([
    comboApi.list().catch(() => [] as Combo[]),
    bookingStore.showtime?.movieId
      ? movieApi.getById(bookingStore.showtime.movieId).catch(() => null)
      : Promise.resolve(null)
  ])

  combos.value = combosData
  combosLoading.value = false

  if (movieData) posterUrl.value = movieData.posterUrl ?? null
})

// ── Voucher ───────────────────────────────────────────────────────────────
async function applyVoucher(): Promise<void> {
  const code = voucherCode.value.trim()
  if (!code || !bookingStore.showtime) return
  applyingVoucher.value = true
  voucherError.value = ''
  try {
    const result = await promotionApi.validateVoucher({
      code,
      amount:   bookingStore.totalPrice + comboTotal.value,   // before any discount
      cinemaId: bookingStore.showtime.cinemaId,
      movieId:  bookingStore.showtime.movieId
    })
    if (result.valid) {
      discount.value = result.discount
      voucherApplied.value = true
      toast.success(
        discount.value > 0
          ? `Áp dụng thành công! Giảm ${formatPrice(discount.value)}`
          : 'Mã hợp lệ, sẽ được áp dụng khi thanh toán'
      )
    } else {
      voucherError.value = result.message || 'Mã giảm giá không hợp lệ'
    }
  } catch (e) {
    // Never accept a code we could not check: the old fallback let any string through (F-01).
    voucherError.value = `Không kiểm tra được mã: ${(e as Error).message}`
  } finally {
    applyingVoucher.value = false
  }
}

function removeVoucher(): void {
  voucherCode.value    = ''
  voucherApplied.value = false
  voucherError.value   = ''
  discount.value       = 0
}

// ── Submit ────────────────────────────────────────────────────────────────
async function submitBooking(): Promise<void> {
  if (!bookingStore.showtime) return
  submitting.value = true
  submitError.value = ''
  try {
    const payload = {
      showtimeId:    bookingStore.showtime.id,
      seats:         bookingStore.selectedList.map(s => ({
        seatId:   s.seatId,
        seatCode: s.seatCode,
        category: s.category,
        price:    s.unitPrice
      })),
      paymentMethod: paymentMethod.value,
      ...(voucherApplied.value && voucherCode.value ? { voucherCode: voucherCode.value } : {}),
      ...(selectedCombos.value.length > 0 ? { combos: selectedCombos.value } : {})
    }

    const booking = await bookingApi.create(payload)
    bookingStore.reset()
    // Not booked yet: seats are held until payment (F-20). Go straight to paying; the
    // confirmation page keeps a pay button as the way back.
    const target = paymentTarget(booking.paymentUrl)
    toast.success('Đã giữ ghế. Vui lòng thanh toán để hoàn tất đặt vé.')
    if (target?.kind === 'route') {
      await router.replace({ name: 'BookingConfirmation', params: { id: booking.bookingId } })
      router.push(target.path)
    } else if (target?.kind === 'external') {
      window.location.assign(target.url)
    } else {
      router.push({ name: 'BookingConfirmation', params: { id: booking.bookingId } })
    }
  } catch (e) {
    submitError.value = (e as Error).message
    toast.error((e as Error).message)
  } finally {
    submitting.value = false
  }
}

// ── Helpers ───────────────────────────────────────────────────────────────
function formatPrice(p: number): string {
  return new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(p)
}

function formatCategory(cat: string): string {
  return ({ STANDARD: 'Thường', VIP: 'VIP', COUPLE: 'Couple' } as Record<string, string>)[cat] ?? cat
}
</script>
