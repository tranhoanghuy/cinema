import { ref, computed, onUnmounted } from 'vue'

export function useCountdown(getExpiresAt: () => string | number | null | undefined) {
  const remaining = ref(0)
  let timer: ReturnType<typeof setInterval> | null = null

  function update() {
    const raw = getExpiresAt()
    if (!raw) { remaining.value = 0; return }
    const expMs = typeof raw === 'number' ? raw : new Date(raw).getTime()
    const diff = Math.floor((expMs - Date.now()) / 1000)
    remaining.value = Math.max(0, diff)
    if (remaining.value === 0 && timer) { clearInterval(timer); timer = null }
  }

  function start() {
    stop()
    update()
    if (remaining.value > 0) {
      timer = setInterval(update, 1000)
    }
  }

  function stop() {
    if (timer) { clearInterval(timer); timer = null }
  }

  onUnmounted(stop)

  const display = computed(() => {
    const m = Math.floor(remaining.value / 60)
    const s = remaining.value % 60
    return `${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}`
  })

  const isExpired = computed(() => remaining.value === 0)
  const isWarning = computed(() => remaining.value > 0 && remaining.value <= 120)

  return { remaining, display, isExpired, isWarning, start, stop }
}
