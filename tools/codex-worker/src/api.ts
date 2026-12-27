import { randomUUID } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'
import { TaskError, segment, validName, type Claim, type Ticket, type Settings } from './protocol.ts'

export class ApiError extends Error {
  status: number
  constructor(status: number) {
    super('AgentStart HTTP ' + status)
    this.status = status
  }
}

// Retry the same operation, never re-enter the model from an HTTP retry.
async function request<T>(
  settings: Settings, path: string, data: object | undefined,
  signal: AbortSignal, parse: (res: Response) => Promise<T>, lease?: string,
): Promise<T> {
  const headers = new Headers({ Authorization: 'Bearer ' + settings.token })
  if (lease) headers.set('X-Lease-Token', lease)
  if (data && !(data instanceof FormData)) headers.set('Content-Type', 'application/json')
  const body = data instanceof FormData ? data : JSON.stringify(data)
  for (let attempt = 0; ; attempt++) {
    signal.throwIfAborted()
    try {
      const response = await fetch(settings.url + path, {
        method: body ? 'POST' : 'GET', headers, body, redirect: 'error',
        signal: AbortSignal.any([signal, AbortSignal.timeout(path === '/claim' ? 35000 : 30000)]),
      })
      if (!response.ok) {
        await response.body?.cancel()
        throw new ApiError(response.status)
      }
      return await parse(response)
    } catch (error) {
      signal.throwIfAborted()
      if (error instanceof TaskError || (error instanceof ApiError &&
          error.status < 500 && ![408, 429].includes(error.status))) throw error
      if (attempt === 3) throw new ApiError(error instanceof ApiError ? error.status : 0)
      await sleep(250 * 2 ** attempt, undefined, { signal })
    }
  }
}

export function claim(settings: Settings, once: boolean, signal: AbortSignal) {
  return request<Claim | null>(settings, '/claim', { claimRequestId: randomUUID(), waitSeconds: once ? 0 : 25 },
    signal, async response => response.status === 204 ? null : await response.json() as Claim)
}

function inputName(disposition: string) {
  const encoded = /filename\*=UTF-8'[^']*'([^;]+)/i.exec(disposition)
  const simple = /filename=(?:"([^"]+)"|([^;]+))/i.exec(disposition)
  try {
    const name = encoded ? decodeURIComponent(encoded[1]) : simple?.[1] ?? simple?.[2]
    if (name && validName(name) && Buffer.byteLength(name) <= 240) return name
  } catch { /* A non-conformant header must never become a path. */ }
  return 'input.bin'
}

export function attemptApi(settings: Settings, claim: Ticket, signal: AbortSignal) {
  const prefix = '/jobs/' + segment(claim.job.jobId) + '/attempts/' + segment(claim.attemptId)
  const post = <T>(action: string, payload: object) => request<T>(
    settings, prefix + '/' + action, payload, signal, async res => await res.json() as T, claim.leaseToken,
  )
  const terminal = async (action: string, payload: object, allowed: string[]) => {
    const receipt = await post<{ jobId: string, status: string }>(action, payload)
    if (receipt?.jobId !== claim.job.jobId || !allowed.includes(receipt.status)) {
      throw new TaskError('INVALID_RECEIPT', '结单回执未通过校验')
    }
  }
  return {
    heartbeat: (phase: string) => post<{ leaseUntil: string }>('heartbeat', { phase }),
    download: (id: string) => request(settings, prefix + '/inputs/' + segment(id), undefined,
      signal, async res => {
        if (!res.body) throw new TaskError('INVALID_INPUT', '输入文件无内容')
        const buffers: Uint8Array[] = []
        let size = 0
        for await (const chunk of res.body) {
          size += chunk.byteLength
          if (size > settings.maxBytes) throw new TaskError('INPUT_TOO_LARGE', '输入文件超过限制')
          buffers.push(chunk)
        }
        return { name: inputName(res.headers.get('content-disposition') || ''), bytes: Buffer.concat(buffers) }
      }, claim.leaseToken),
    upload: async (slot: string, sha256: string, file: Blob) => {
      const data = new FormData()
      data.set('slot', slot)
      data.set('sha256', sha256)
      data.set('file', file, slot)
      const receipt = await post<{ artifactId: string, slot: string, sha256: string }>('artifacts', data)
      if (!receipt.artifactId || receipt.slot !== slot || receipt.sha256 !== sha256) {
        throw new TaskError('INVALID_RECEIPT', '归档回执未通过校验')
      }
      return receipt.artifactId
    },
    complete: (requestId: string, text: string, artifactIds: string[]) =>
      terminal('complete', { requestId, text, artifactIds }, ['SUCCEEDED']),
    fail: (code: string, message: string) =>
      terminal('fail', { requestId: randomUUID(), code, message }, ['FAILED', 'NEEDS_ATTENTION']),
  }
}
