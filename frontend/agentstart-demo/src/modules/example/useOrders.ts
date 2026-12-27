import { useModuleStorage } from '@shell'
import { isOrderList, sampleOrders } from './model'

export function useOrders() {
  return useModuleStorage('procurement', 'orders-v1', sampleOrders, isOrderList)
}
