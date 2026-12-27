import { createApp, defineComponent, h, provide, shallowRef } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory, RouterView } from 'vue-router'
import { HomeOutlined } from '@ant-design/icons-vue'
import { createAgentStartClient } from 'vue-agent-start/client'
import { AgentStartPlugin, installAgentStartClient } from 'vue-agent-start/shell'
import type { Session } from './auth'
import { shellKey, type Product } from './context'
import { createRegistry } from './registry'
import { createModuleStorage } from './module-storage'
import Layout from './Layout.vue'

export function mountShell(product: Product) {
  const { auth, overrides } = product
  const registry = createRegistry([{
    id: 'shell',
    pages: [{
      name: 'Workspace', path: '/workspace', title: '主面板', group: '总控', icon: HomeOutlined,
      load: overrides?.home ?? (() => import('./Dashboard.vue')),
    }],
  }, ...product.modules])
  const session = shallowRef<Session | null>(null)
  const errorPage = () => import('./ErrorPage.vue')
  const router = createRouter({
    history: createWebHistory(import.meta.env.BASE_URL),
    routes: [
      { path: '/', redirect: '/workspace' },
      { path: '/login', component: overrides?.login ?? (() => import('./Login.vue')),
        props: { product, login }, meta: { title: '登录' } },
      ...[...registry.pages.values()].map(page => ({
        path: page.path, name: page.name, component: page.load,
        meta: { title: page.title, group: page.group, activePath: registry.pages.get(page.activeMenu ?? '')?.path },
      })),
      { path: '/403', component: errorPage, meta: { title: '无权访问' } },
      { path: '/:pathMatch(.*)*', component: errorPage, meta: { title: '页面不存在' } },
    ],
  })

  async function login(username: string, password: string) {
    const result = await auth.login(username, password)
    const redirect = router.currentRoute.value.query.redirect
    const target = typeof redirect === 'string' && /^\/[^/\\]/.test(redirect)
      ? router.resolve(redirect) : null
    session.value = result
    await router.replace(target?.name && registry.pages.has(String(target.name)) ? target.fullPath : '/workspace')
  }

  async function logout() {
    if (!session.value) return
    session.value = null
    try { await auth.logout() }
    catch (error) { console.warn('退出会话失败', error) }
    // A new app instance also drops module stores and outstanding requests from this identity.
    finally { window.location.replace(router.resolve('/login').href) }
  }

  const ready = auth.restore().then(user => { session.value = user }).catch(error => {
    console.warn('无法恢复会话，请重新登录', error)
  })
  router.beforeEach(async to => {
    await ready
    if (to.matched[0]?.path === '/login') return session.value ? '/workspace' : true
    if (!session.value) return { path: '/login', query: { redirect: to.fullPath } }
    const page = registry.pages.get(String(to.name))
    if (page && !registry.allowed(page, session.value.codes)) return '/403'
    return true
  })
  router.afterEach(to => { document.title = to.meta.title + ' · ' + product.name })

  const headers = () => auth.headers()
  const client = createAgentStartClient({
    baseUrl: product.apiBase, headers,
    getTenant: () => session.value?.user.tenantId,
    onUnauthorized: () => { void logout() },
  })
  const Workspace = defineComponent({
    setup() {
      const current = session.value!
      provide(shellKey, {
        ...current, product, client, logout,
        menuGroups: registry.menus(current.codes),
        dashboard: registry.dashboard(current.codes),
        can: code => current.codes.includes(code),
        canOpen: name => registry.canOpen(name, current.codes),
        storage: createModuleStorage(product.id ?? product.name, current.user.tenantId, current.user.id),
      })
      return registry.providers.reduceRight<() => ReturnType<typeof h>>(
        (render, provider) => () => h(provider, null, { default: render }),
        () => h(Layout),
      )
    },
  })
  const app = createApp({
    setup: () => () => router.currentRoute.value.matched[0]?.path === '/login'
      ? h(RouterView) : session.value ? h(Workspace) : null,
  })
  app.use(createPinia())
  app.use(AgentStartPlugin, { apiBase: product.apiBase, headers })
  app.use(installAgentStartClient, client)
  app.use(router)
  void router.isReady().then(() => app.mount('#app'))
}
