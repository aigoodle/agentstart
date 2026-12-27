import { useModuleStorage } from '@shell'
import { isInventory, seedInventory } from './model'

export function useInventory() {
  return useModuleStorage('inventory', 'stock-v1', seedInventory, isInventory)
}
