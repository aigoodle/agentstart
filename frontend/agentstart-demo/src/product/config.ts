import { demoAuth, type Product } from '@shell'
import { modules } from './modules'

const apiBase = '/api'
const id = 'agentstart'
export default {
  id,
  name: 'AgentStart',
  apiBase,
  auth: demoAuth(apiBase, id),
  modules,
  overrides: {},
} satisfies Product
