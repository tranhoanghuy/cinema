<template>
  <div class="max-w-xl mx-auto px-4 py-8">
    <h1 class="text-2xl font-bold mb-6">Hồ sơ cá nhân</h1>

    <Spinner v-if="loading" wrap />

    <form v-else @submit.prevent="save" class="card p-6 space-y-4">
      <!-- Avatar -->
      <div class="flex items-center gap-4 mb-2">
        <div class="w-16 h-16 rounded-full bg-brand flex items-center justify-center text-2xl font-bold">
          {{ auth.fullName.charAt(0).toUpperCase() }}
        </div>
        <div>
          <p class="font-semibold text-lg">{{ auth.fullName }}</p>
          <p class="text-sm text-gray-400">{{ auth.username }}</p>
        </div>
      </div>

      <div class="grid gap-4 sm:grid-cols-2">
        <div>
          <label class="block text-xs text-gray-500 mb-1">Họ và tên</label>
          <input v-model="form.displayName" type="text" class="input" />
        </div>
        <div>
          <label class="block text-xs text-gray-500 mb-1">Số điện thoại</label>
          <input v-model="form.phoneNumber" type="tel" class="input" />
        </div>
        <div class="sm:col-span-2">
          <label class="block text-xs text-gray-500 mb-1">Địa chỉ</label>
          <input v-model="form.address" type="text" class="input" />
        </div>
        <div>
          <label class="block text-xs text-gray-500 mb-1">Ngày sinh</label>
          <input v-model="form.dateOfBirth" type="date" class="input" />
        </div>
        <div>
          <label class="block text-xs text-gray-500 mb-1">Giới tính</label>
          <select v-model="form.gender" class="input">
            <option value="">Không xác định</option>
            <option value="MALE">Nam</option>
            <option value="FEMALE">Nữ</option>
            <option value="OTHER">Khác</option>
          </select>
        </div>
      </div>

      <div class="flex items-center justify-end pt-2">
        <button type="submit" :disabled="saving" class="btn-primary">
          {{ saving ? 'Đang lưu...' : 'Lưu thay đổi' }}
        </button>
      </div>
    </form>

    <!-- Stats -->
    <div class="grid grid-cols-3 gap-3 mt-4">
      <RouterLink to="/my/bookings"
                  class="card p-3 text-center hover:border-brand/40 transition-colors">
        <p class="text-2xl font-bold text-brand">{{ stats.bookings }}</p>
        <p class="text-xs text-gray-500 mt-0.5">Đặt vé</p>
      </RouterLink>
      <RouterLink to="/my/tickets"
                  class="card p-3 text-center hover:border-brand/40 transition-colors">
        <p class="text-2xl font-bold text-brand">{{ stats.tickets }}</p>
        <p class="text-xs text-gray-500 mt-0.5">Vé đã dùng</p>
      </RouterLink>
      <div class="card p-3 text-center">
        <p class="text-xl font-bold text-brand leading-tight">{{ stats.savedAmount }}</p>
        <p class="text-xs text-gray-500 mt-0.5">Đã tiết kiệm</p>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { userApi }    from '@/api/users'
import { bookingApi } from '@/api/bookings'
import { ticketApi }  from '@/api/tickets'
import { useAuthStore } from '@/stores/auth'
import { useToast }     from '@/composables/useToast'
import Spinner from '@/components/common/Spinner.vue'
import type { UserProfile, PagedResponse, Booking, Ticket } from '@/types'

const auth    = useAuthStore()
const toast   = useToast()
const loading = ref(true)
const saving  = ref(false)

const form  = ref<UserProfile>({ displayName: '', phoneNumber: '', address: '', dateOfBirth: '', gender: '' })
const stats = ref({ bookings: 0, tickets: 0, savedAmount: '0₫' })

onMounted(async () => {
  try {
    const [profile, myBookings, myTickets] = await Promise.allSettled([
      userApi.getMe(),
      bookingApi.listMine(0, 100),
      ticketApi.listMine()
    ])
    if (profile.status === 'fulfilled' && profile.value) {
      const p = profile.value
      form.value = {
        displayName: p.displayName || auth.fullName,
        phoneNumber: p.phoneNumber || '',
        address:     p.address     || '',
        dateOfBirth: p.dateOfBirth || '',
        gender:      p.gender      || ''
      }
    }
    if (myBookings.status === 'fulfilled') {
      const r = myBookings.value
      const bookingList: Booking[] = Array.isArray(r)
        ? r
        : (r as PagedResponse<Booking>).content

      stats.value.bookings = Array.isArray(r)
        ? r.length
        : (r as PagedResponse<Booking>).totalElements

      const totalSaved = bookingList.reduce((sum, b) => sum + (b.discountAmount ?? 0), 0)
      stats.value.savedAmount = new Intl.NumberFormat('vi-VN', {
        style: 'currency', currency: 'VND', notation: 'compact'
      }).format(totalSaved)
    }
    if (myTickets.status === 'fulfilled') {
      stats.value.tickets = (myTickets.value as Ticket[]).filter(t => t.status === 'USED').length
    }
  } finally {
    loading.value = false
  }
})

async function save(): Promise<void> {
  saving.value = true
  try {
    await userApi.updateMe(form.value)
    toast.success('Đã lưu thay đổi thành công')
  } catch (e) {
    toast.error((e as Error).message)
  } finally {
    saving.value = false
  }
}
</script>
