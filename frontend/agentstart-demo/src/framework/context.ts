import { inject, type Component, type InjectionKey } from 'vue'
import type { AgentStartClient } from 'vue-agent-start/client'
import type { AuthAdapter, Session } from './auth'
import type { Page, ShellModule, ViewLoader } from './registry'
import type { createModuleStorage } from './module-storage'

export interface Product {
  /** Stable ID for local business data, independent of the display name. */
  id?: string
  name: string
  logo?: string
  apiBase: string
  auth: AuthAdapter
  modules: readonly ShellModule[]
  overrides?: {
    home?: ViewLoader
    login?: ViewLoader
    sidebarFooter?: Component
  }
}

export interface ShellContext extends Session {
  product: Product
  client: AgentStartClient
  menuGroups: { group: string; items: Page[] }[]
  dashboard: { page: Page; load: ViewLoader }[]
  can(permission: string): boolean
  canOpen(pageName: string): boolean
  storage: ReturnType<typeof createModuleStorage>
  logout(): Promise<void>
}
export const shellKey: InjectionKey<ShellContext> = Symbol('shell')
export function useShell() {
  const context = inject(shellKey)
  if (!context) throw new Error('useShell requires an authenticated page')
  return context
}

/** For non-sensitive JSON data only. Version the key when changing the record format. */
export function useModuleStorage<T>(moduleId: string, key: string, seed: () => T, validate: (value: unknown) => value is T) {
  return useShell().storage.use(moduleId, key, seed, validate)
}
