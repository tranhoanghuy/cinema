import http from './index'
import type { Promotion, VoucherValidationResult } from '@/types'

export const promotionApi = {
  listActive: ({ cinemaId, movieId }: { cinemaId?: string; movieId?: string } = {}): Promise<Promotion[]> =>
    http.get('/promotions', {
      params: { ...(cinemaId ? { cinemaId } : {}), ...(movieId ? { movieId } : {}) }
    }).then(r => r.data),

  validateVoucher: (code: string, showtimeId: string, amount: number): Promise<VoucherValidationResult> =>
    http.post('/promotions/validate', { code, showtimeId, amount }).then(r => r.data)
}