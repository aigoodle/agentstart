import { demoAuth, type Product } from '@shell'
import { modules } from './modules'

const apiBase = '/api'
export default {
  name: 'AgentStart',
  apiBase,
  auth: demoAuth(apiBase, 'agentstart'),
  modules,
  overrides: {},
} satisfies Product
