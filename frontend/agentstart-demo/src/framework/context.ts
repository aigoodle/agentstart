import { inject, type Component, type InjectionKey } from 'vue'
import type { AgentStartClient } from 'vue-agent-start/client'
import type { AuthAdapter, Session } from './auth'
import type { Page, ShellModule, ViewLoader } from './registry'

export interface Product {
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

interface ShellContext extends Session {
  product: Product
  client: AgentStartClient
  menuGroups: { group: string; items: Page[] }[]
  logout(): Promise<void>
}
export const shellKey: InjectionKey<ShellContext> = Symbol('shell')
export function useShell() {
  const context = inject(shellKey)
  if (!context) throw new Error('useShell requires an authenticated page')
  return context
}
