import { setTimeout as sleep } from 'node:timers/promises'
import { ApiError } from './api.ts'
import { TaskError, settings } from './protocol.ts'
import { poll } from './worker.ts'

const options = process.argv.slice(2)
const once = options.includes('--once')
const lifecycle = new AbortController()
for (const name of ['SIGINT', 'SIGTERM']) process.once(name, () => lifecycle.abort())

async function main() {
  if (process.platform !== 'linux' || options.some(arg => arg !== '--once')) {
    console.error('Usage (Linux, Node.js 24+): node src/cli.ts [--once]')
    return 2
  }
  const config = settings(process.env)
  while (!lifecycle.signal.aborted) {
    try {
      const status = await poll(config, once, lifecycle.signal)
      if (once || status !== 'idle') console.info('AgentStart Worker:', status)
      if (once) return 0
    } catch (error) {
      if (lifecycle.signal.aborted) break
      const conflict = error instanceof ApiError && error.status === 409
      const lost = error instanceof TaskError && error.code === 'LEASE_LOST'
      console.error('AgentStart Worker:', error instanceof ApiError ? error.message :
        error instanceof TaskError ? error.code : 'unexpected failure')
      if (once) return lost || conflict ? 0 : 1
      await sleep(2000, undefined, { signal: lifecycle.signal }).catch(() => {})
    }
  }
  return 0
}

process.exitCode = await main().catch(() => {
  console.error('Check AGENTSTART_CODEX_URL, AGENTSTART_WORKER_TOKEN and Worker settings')
  return 2
})
