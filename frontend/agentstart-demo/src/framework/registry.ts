import type { Component } from 'vue'

export type ViewLoader = () => Promise<{ default: Component }>
export interface Page {
  name: string
  path: string
  title: string
  group: string
  load: ViewLoader
  icon?: Component
  hidden?: boolean
  activeMenu?: string
  permission?: string
}

export interface ShellModule {
  id: string
  pages: readonly Page[]
  dependsOn?: readonly string[]
  /** Summary for one of this module's visible pages. Shares its access rules. */
  dashboard?: { page: string; load: ViewLoader }
  /** Wraps authenticated pages only. Must render its default slot. */
  provider?: Component
}

export function defineModule(module: ShellModule) {
  return module
}

export function createRegistry(modules: readonly ShellModule[]) {
  const byId = new Map<string, ShellModule>()
  const pages = new Map<string, Page>()
  const paths = new Set(['/', '/login', '/403', '/404'])
  const summaries: { page: Page; load: ViewLoader }[] = []
  for (const mod of modules) {
    if (!mod.id || byId.has(mod.id)) throw new Error('Duplicate or empty module: ' + mod.id)
    byId.set(mod.id, mod)
    for (const page of mod.pages) {
      if (!page.name || pages.has(page.name)) throw new Error('Invalid or duplicate page: ' + page.name)
      const key = page.path.toLowerCase().replace(/:\w+/g, ':')
      if (!/^\/(?:[\w-]+|:\w+)(?:\/(?:[\w-]+|:\w+))*$/.test(page.path)
        || paths.has(key) || (key.includes(':') && !page.activeMenu && !page.hidden))
        throw new Error('Invalid or duplicate route: ' + page.path)
      paths.add(key)
      pages.set(page.name, page)
    }
    for (const page of mod.pages) {
      if (!page.activeMenu) continue
      const parent = mod.pages.find(item => item.name === page.activeMenu)
      if (!parent || parent.hidden || parent.activeMenu) throw new Error('Invalid parent menu: ' + page.name)
    }
    if (mod.dashboard) {
      const { page: target, load } = mod.dashboard
      const page = mod.pages.find(item => item.name === target)
      if (!page || page.activeMenu || page.hidden || typeof load !== 'function')
        throw new Error(`Invalid dashboard page in ${mod.id}: ${target}`)
      summaries.push({ page, load })
    }
  }
  const visiting = new Set<string>()
  const ordered = new Set<ShellModule>()
  function visit(id: string) {
    const mod = byId.get(id)
    if (!mod) throw new Error('Missing dependency: ' + id)
    if (ordered.has(mod)) return
    if (visiting.has(id)) throw new Error('Circular dependency: ' + id)
    visiting.add(id)
    mod.dependsOn?.forEach(visit)
    visiting.delete(id)
    ordered.add(mod)
  }
  byId.forEach(mod => visit(mod.id))

  function allowed(page: Page, codes: readonly string[]): boolean {
    return (!page.permission || codes.includes(page.permission))
      && (!page.activeMenu || allowed(pages.get(page.activeMenu)!, codes))
  }
  function menus(codes: readonly string[]) {
    const groups = new Map<string, Page[]>()
    for (const page of pages.values()) {
      if (page.hidden || page.activeMenu || !allowed(page, codes)) continue
      const items = groups.get(page.group) ?? []
      items.push(page)
      groups.set(page.group, items)
    }
    return Array.from(groups, ([group, items]) => ({ group, items }))
  }
  function canOpen(name: string, codes: readonly string[]) {
    const page = pages.get(name)
    return !!page && allowed(page, codes)
  }
  function dashboard(codes: readonly string[]) {
    return summaries.filter(item => allowed(item.page, codes))
  }
  return { pages, allowed, canOpen, menus, dashboard, providers: [...ordered].flatMap(mod => mod.provider ? [mod.provider] : []) }
}
