import { useModuleStorage } from '@shell'
import { seedTickets, validTickets } from './model'

export function useTickets() {
  return useModuleStorage('tickets', 'board-v1', seedTickets, validTickets)
}
