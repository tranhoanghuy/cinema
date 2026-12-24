import { getCurrentScope, onScopeDispose, ref, watch, type Ref } from 'vue'

export interface VoucherCheck { valid: boolean; discount: number; message?: string }
export type ValidateVoucher = (code: string, amount: number) => Promise<VoucherCheck>

/**
 * Voucher state for checkout. The discount depends on the order total, so whenever the total
 * changes while a code is applied (combos added or removed) it is re-checked: debounced, with
 * answers for superseded totals ignored. If the code no longer qualifies, or the re-check fails,
 * the code is dropped rather than leaving a stale discount on screen. `checking` is true until the
 * figure is current, so checkout can wait for it.
 */
export function useVoucher(validate: ValidateVoucher, baseAmount: Ref<number>, debounceMs = 400) {
  const code     = ref('')
  const applied  = ref(false)
  const checking = ref(false)
  const error    = ref('')
  const discount = ref(0)

  let generation = 0
  let timer: ReturnType<typeof setTimeout> | null = null

  function cancelPending(): void {
    generation++
    if (timer) { clearTimeout(timer); timer = null }
  }

  function drop(reason: string): void {
    applied.value  = false
    discount.value = 0
    error.value    = reason
  }

  async function check(trimmed: string, recheck: boolean): Promise<void> {
    const mine = ++generation
    const sent = baseAmount.value
    checking.value = true
    try {
      const result = await validate(trimmed, sent)
      if (mine !== generation) return
      // The total moved while we waited (e.g. a combo added during the first apply, when the
      // watcher does not fire yet): this answer is for an old amount, so ask again.
      if (baseAmount.value !== sent) return await check(trimmed, recheck)
      if (result.valid) {
        applied.value  = true
        discount.value = result.discount
        error.value    = ''
      } else {
        const msg = result.message || 'Mã giảm giá không hợp lệ'
        drop(recheck ? `Mã không còn áp dụng cho đơn này: ${msg}` : msg)
      }
    } catch (e) {
      if (mine !== generation) return
      const msg = (e as Error).message
      drop(recheck ? `Không kiểm tra lại được mã, vui lòng áp dụng lại: ${msg}` : `Không kiểm tra được mã: ${msg}`)
    } finally {
      if (mine === generation) checking.value = false
    }
  }

  async function apply(): Promise<void> {
    const trimmed = code.value.trim()
    if (!trimmed) return
    cancelPending()
    error.value = ''
    await check(trimmed, false)
  }

  function remove(): void {
    cancelPending()
    code.value     = ''
    applied.value  = false
    checking.value = false
    error.value    = ''
    discount.value = 0
  }

  watch(baseAmount, () => {
    if (!applied.value) return
    cancelPending()
    checking.value = true
    const mine = generation
    timer = setTimeout(() => {
      timer = null
      if (mine === generation) void check(code.value.trim(), true)
    }, debounceMs)
  })

  // Leaving checkout (e.g. bookingStore.reset() after booking zeroes the total) must not fire
  // one more validate in the background.
  if (getCurrentScope()) onScopeDispose(cancelPending)

  return { code, applied, checking, error, discount, apply, remove }
}
