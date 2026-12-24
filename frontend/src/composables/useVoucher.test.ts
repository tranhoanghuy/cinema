import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope, nextTick, ref } from 'vue'
import { useVoucher, type VoucherCheck } from './useVoucher'

/** A validate() whose answers the test releases by hand, to control response order. */
function controllableValidate() {
  const calls: { code: string; amount: number; resolve: (r: VoucherCheck) => void; reject: (e: Error) => void }[] = []
  const fn = (code: string, amount: number) =>
    new Promise<VoucherCheck>((resolve, reject) => calls.push({ code, amount, resolve, reject }))
  return { fn, calls }
}

const tenPercent = (amount: number): VoucherCheck => ({ valid: true, discount: amount / 10 })

async function settle() {
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

describe('useVoucher (discount follows the order total)', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('recomputes the discount when combos change after the code was applied', async () => {
    const base = ref(520_000)
    const { fn, calls } = controllableValidate()
    const v = useVoucher(fn, base, 300)
    v.code.value = 'TEN'

    const applying = v.apply()
    calls[0].resolve(tenPercent(calls[0].amount))
    await applying
    expect(v.discount.value).toBe(52_000)

    base.value = 599_000          // a 79.000 combo added
    await settle()
    expect(v.checking.value).toBe(true)   // checkout must wait for the new figure
    vi.advanceTimersByTime(300)
    await settle()
    expect(calls[1].amount).toBe(599_000)
    calls[1].resolve(tenPercent(599_000))
    await settle()

    expect(v.discount.value).toBe(59_900)
    expect(v.checking.value).toBe(false)
  })

  it('ignores a slower answer for an older total', async () => {
    const base = ref(100_000)
    const { fn, calls } = controllableValidate()
    const v = useVoucher(fn, base, 300)
    v.code.value = 'TEN'
    const applying = v.apply()
    calls[0].resolve(tenPercent(100_000))
    await applying

    base.value = 200_000
    await settle(); vi.advanceTimersByTime(300); await settle()
    base.value = 300_000
    await settle(); vi.advanceTimersByTime(300); await settle()

    calls[2].resolve(tenPercent(300_000))
    await settle()
    calls[1].resolve(tenPercent(200_000))   // late answer for the superseded total
    await settle()

    expect(v.discount.value).toBe(30_000)
  })

  it('drops the code when the new total no longer qualifies', async () => {
    const base = ref(500_000)
    const { fn, calls } = controllableValidate()
    const v = useVoucher(fn, base, 300)
    v.code.value = 'MIN400K'
    const applying = v.apply()
    calls[0].resolve({ valid: true, discount: 50_000 })
    await applying

    base.value = 300_000           // combo removed, below the minimum order
    await settle(); vi.advanceTimersByTime(300); await settle()
    calls[1].resolve({ valid: false, discount: 0, message: 'Đơn hàng chưa đủ giá trị tối thiểu' })
    await settle()

    expect(v.applied.value).toBe(false)
    expect(v.discount.value).toBe(0)
    expect(v.error.value).toContain('Đơn hàng chưa đủ giá trị tối thiểu')
  })

  it('drops the code instead of keeping a stale discount when the recheck fails', async () => {
    const base = ref(500_000)
    const { fn, calls } = controllableValidate()
    const v = useVoucher(fn, base, 300)
    v.code.value = 'TEN'
    const applying = v.apply()
    calls[0].resolve(tenPercent(500_000))
    await applying

    base.value = 400_000
    await settle(); vi.advanceTimersByTime(300); await settle()
    calls[1].reject(new Error('network down'))
    await settle()

    expect(v.applied.value).toBe(false)
    expect(v.discount.value).toBe(0)
    expect(v.checking.value).toBe(false)
  })

  it('a total change while the first apply is still in flight is not lost', async () => {
    const base = ref(520_000)
    const { fn, calls } = controllableValidate()
    const v = useVoucher(fn, base, 300)
    v.code.value = 'TEN'

    const applying = v.apply()
    base.value = 599_000                    // combo added before the first answer
    await settle(); vi.advanceTimersByTime(300); await settle()
    calls[0].resolve(tenPercent(520_000))  // answer for the old total
    await settle()

    expect(v.checking.value).toBe(true)     // still not a current figure
    expect(calls.at(-1)!.amount).toBe(599_000)
    calls.at(-1)!.resolve(tenPercent(599_000))
    await applying
    await settle()

    expect(v.discount.value).toBe(59_900)
    expect(v.checking.value).toBe(false)
  })

  it('stops pending checks when the owning component goes away', async () => {
    const base = ref(500_000)
    const { fn, calls } = controllableValidate()
    const scope = effectScope()
    const v = scope.run(() => useVoucher(fn, base, 300))!
    v.code.value = 'TEN'
    const applying = v.apply()
    calls[0].resolve(tenPercent(500_000))
    await applying

    base.value = 0                          // bookingStore.reset() after a successful booking
    await settle()
    scope.stop()
    vi.advanceTimersByTime(300); await settle()

    expect(calls).toHaveLength(1)
  })

  it('does nothing on total changes while no code is applied', async () => {
    const base = ref(500_000)
    const { fn, calls } = controllableValidate()
    useVoucher(fn, base, 300)
    base.value = 600_000
    await settle(); vi.advanceTimersByTime(300); await settle()
    expect(calls).toHaveLength(0)
  })
})
