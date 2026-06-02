import http from './index'
import type { Combo } from '@/types'

export const comboApi = {
  list: (): Promise<Combo[]> =>
    http.get('/cinemas/combos').then(r => r.data)
}
