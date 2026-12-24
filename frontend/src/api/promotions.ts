import http from './index'
import type { Promotion, VoucherValidationResult } from '@/types'

export const promotionApi = {
  listActive: ({ cinemaId, movieId }: { cinemaId?: string; movieId?: string } = {}): Promise<Promotion[]> =>
    http.get('/promotions', {
      params: { ...(cinemaId ? { cinemaId } : {}), ...(movieId ? { movieId } : {}) }
    }).then(r => r.data),

  /** Preview only; the booking saga re-validates against the server-side price. */
  validateVoucher: (req: { code: string; amount: number; cinemaId?: string; movieId?: string }): Promise<VoucherValidationResult> =>
    http.post('/promotions/validate', req).then(r => r.data)
}