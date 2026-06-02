<template>
  <div class="max-w-5xl mx-auto px-4 py-8">
    <RouterLink to="/cinemas" class="inline-flex items-center gap-1 text-sm text-gray-400 hover:text-white mb-6 transition-colors">
      <svg class="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor">
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7"/>
      </svg>
      Tất cả rạp
    </RouterLink>

    <Spinner v-if="loading" wrap />

    <div v-else-if="cinema">
      <!-- Cinema header -->
      <div class="card p-5 mb-8 space-y-2">
        <h1 class="text-2xl font-bold">{{ cinema.name }}</h1>
        <p class="text-gray-400 text-sm flex items-start gap-1.5">
          <svg class="w-4 h-4 mt-0.5 shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2"
                  d="M17.657 16.657L13.414 20.9a1.998 1.998 0 01-2.827 0l-4.244-4.243a8 8 0 1111.314 0z"/>
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2"
                  d="M15 11a3 3 0 11-6 0 3 3 0 016 0z"/>
          </svg>
          {{ cinema.address }}, {{ cinema.city }}
        </p>
        <p v-if="cinema.phone" class="text-gray-500 text-sm">📞 {{ cinema.phone }}</p>
      </div>

      <!-- Date tabs -->
      <div v-if="availableDates.length" class="flex gap-2 overflow-x-auto pb-1 mb-6 scrollbar-hide">
        <button
          v-for="date in availableDates"
          :key="date"
          @click="selectedDate = date"
          :class="['shrink-0 px-4 py-2 rounded-lg text-sm font-medium transition-all',
                   selectedDate === date
                     ? 'bg-brand text-white'
                     : 'bg-surface-card border border-surface-border text-gray-400 hover:border-gray-500']"
        >
          <span class="block font-semibold">{{ dayjs(date).format('DD/MM') }}</span>
          <span class="block text-xs opacity-75">{{ dayjs(date).format('ddd') }}</span>
        </button>
      </div>

      <!-- Showtimes grouped by movie -->
      <h2 class="text-xl font-bold mb-4">Phim đang chiếu</h2>
      <Spinner v-if="loadingShowtimes" />
      <div v-else-if="groupedByMovie.size" class="space-y-6">
        <div v-for="[movieTitle, times] in groupedByMovie" :key="movieTitle" class="card p-4">
          <h3 class="font-semibold mb-3 text-white">{{ movieTitle }}</h3>
          <div class="flex flex-wrap gap-2">
            <RouterLink
              v-for="st in times"
              :key="st.id"
              :to="{ name: 'SeatSelection', params: { id: st.id } }"
              class="px-4 py-2 rounded-lg border border-surface-border hover:border-brand hover:bg-brand/10 transition-all text-center"
            >
              <p class="font-semibold text-sm">{{ dayjs(st.startTime).format('HH:mm') }}</p>
              <p class="text-xs text-gray-500 mt-0.5">{{ st.format }} · {{ st.availableSeats }} ghế</p>
            </RouterLink>
          </div>
        </div>
      </div>
      <p v-else class="text-gray-500 py-8 text-center">Không có lịch chiếu nào cho ngày này.</p>
    </div>

    <div v-else class="text-center py-16 text-gray-500">
      Không tìm thấy rạp.
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import dayjs from 'dayjs'
import 'dayjs/locale/vi'
dayjs.locale('vi')

import { cinemaApi }   from '@/api/cinemas'
import { showtimeApi } from '@/api/showtimes'
import Spinner from '@/components/common/Spinner.vue'
import type { Cinema, Showtime } from '@/types'

const route            = useRoute()
const cinema           = ref<Cinema | null>(null)
const showtimes        = ref<Showtime[]>([])
const loading          = ref(true)
const loadingShowtimes = ref(true)
const selectedDate     = ref('')

const availableDates = computed(() => {
  const dates = new Set(showtimes.value.map(st => dayjs(st.startTime).format('YYYY-MM-DD')))
  return [...dates].sort()
})

watch(availableDates, dates => {
  if (!selectedDate.value && dates.length) selectedDate.value = dates[0]
}, { immediate: true })

const groupedByMovie = computed(() => {
  const map = new Map<string, Showtime[]>()
  for (const st of showtimes.value) {
    if (selectedDate.value && dayjs(st.startTime).format('YYYY-MM-DD') !== selectedDate.value) continue
    const key = st.movieTitle
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(st)
  }
  map.forEach(times => times.sort((a, b) => dayjs(a.startTime).diff(dayjs(b.startTime))))
  return map
})

onMounted(async () => {
  const id = route.params.id as string
  try {
    const [cinemaData, allShowtimes] = await Promise.all([
      cinemaApi.getById(id),
      showtimeApi.list({ cinemaId: id })
    ])
    cinema.value    = cinemaData
    showtimes.value = allShowtimes
  } finally {
    loading.value          = false
    loadingShowtimes.value = false
  }
})
</script>

<style scoped>
.scrollbar-hide::-webkit-scrollbar { display: none; }
.scrollbar-hide { -ms-overflow-style: none; scrollbar-width: none; }
</style>
