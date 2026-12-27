import { createAgentStartClient } from 'vue-agent-start/client'

export interface User {
  id: string
  username: string
  realName: string
  avatar?: string
  tenantId: string
  roles: string[]
}
export interface Session { user: User; codes: string[] }
export interface AuthAdapter {
  restore(): Promise<Session | null>
  login(username: string, password: string): Promise<Session>
  logout(): Promise<void>
  headers(): Record<string, string>
}

// DemoAuthController only returns a marker. Customer authentication belongs in product/.
export function demoAuth(baseUrl: string, productId: string): AuthAdapter {
  const key = productId + ':demo-session'
  const headers = (): Record<string, string> => {
    const token = sessionStorage.getItem(key)
    return token ? { Authorization: 'Bearer ' + token } : {}
  }
  const api = createAgentStartClient({ baseUrl, namespace: '', headers })
  async function profile() {
    const [user, codes] = await Promise.all([
      api.request<User>('/user/info'), api.request<string[]>('/auth/codes'),
    ])
    return { user, codes }
  }
  return {
    headers,
    async restore() {
      if (!sessionStorage.getItem(key)) return null
      try { return await profile() }
      catch { sessionStorage.removeItem(key); return null }
    },
    async login(username, password) {
      const result = await api.request<{ accessToken: string }>('/auth/login', {
        method: 'POST', body: JSON.stringify({ username, password }),
      })
      sessionStorage.setItem(key, result.accessToken)
      try { return await profile() }
      catch (error) { sessionStorage.removeItem(key); throw error }
    },
    async logout() {
      try { await api.request('/auth/logout', { method: 'POST' }) }
      finally { sessionStorage.removeItem(key) }
    },
  }
}
