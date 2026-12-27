import { isAbsolute, resolve } from 'node:path'

export type Settings = {
  url: string
  token: string
  codex: string
  heartbeatMs: number
  maxBytes: number
  stateDir?: string
}
export type Claim = {
  job: {
    jobId: string
    instruction: string
    inputArtifactIds?: string[]
    outputMode: 'RESULT_ONLY' | 'FILES_REQUIRED'
    requiredFiles?: string[]
    deadlineAt: string
  }
  attemptId: string
  leaseToken: string
  leaseUntil: string
}
export type Ticket = Pick<Claim, 'attemptId' | 'leaseToken' | 'leaseUntil'> & { job: Pick<Claim['job'], 'jobId' | 'deadlineAt'> }
export type Delivery = { outcome: 'DONE' | 'FAILED' | 'BLOCKED', text: string, files: string[] }

// Only fixed, operator-safe error messages cross the HTTP or log boundary.
export class TaskError extends Error {
  code: string
  constructor(code: string, message: string) {
    super(message)
    this.code = code
  }
}

export function settings(env: NodeJS.ProcessEnv): Settings {
  const url = new URL(env.AGENTSTART_CODEX_URL || '')
  const loopback = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)
  if (url.username || url.password || url.search || url.hash ||
      (url.protocol !== 'https:' && !(loopback && url.protocol === 'http:'))) {
    throw new Error('AGENTSTART_CODEX_URL must be HTTPS or local HTTP')
  }
  const token = env.AGENTSTART_WORKER_TOKEN
  const stateDir = env.AGENTSTART_STATE_DIR
  if (stateDir && !isAbsolute(stateDir)) throw new Error('Expected an absolute state directory')
  const codex = env.CODEX_BIN || 'codex'
  const heartbeatMs = Number(env.AGENTSTART_HEARTBEAT_MS || '15000')
  const maxBytes = Number(env.AGENTSTART_MAX_BYTES || String(16 * 1024 * 1024))
  if (!token || !/^[!-~]+$/.test(token) || (env.CODEX_BIN && !isAbsolute(codex)) ||
      !Number.isInteger(heartbeatMs) || heartbeatMs < 100 || heartbeatMs > 15000 ||
      !Number.isInteger(maxBytes) || maxBytes <= 0 || maxBytes > 16 * 1024 * 1024) {
    throw new Error('Invalid Worker configuration')
  }
  return { stateDir: stateDir ? resolve(stateDir) : undefined, url: url.href.replace(/\/+$/, '') + '/worker', token, codex, heartbeatMs, maxBytes }
}

export function segment(value: string) {
  if (typeof value !== 'string' || !value || value.length > 128 || value === '.' || value === '..' ||
      /[/\\\x00-\x1F\x7F]/u.test(value)) {
    throw new TaskError('INVALID_CLAIM', '任务标识不合法')
  }
  return encodeURIComponent(value)
}

export function validName(name: string): boolean {
  return typeof name === 'string' && name.length <= 180 && Buffer.byteLength(name) <= 255 &&
    /^[^./\\:*?"<>|\s\x00-\x1F\x7F]([^/\\:*?"<>|\x00-\x1F\x7F]*[^./\\:*?"<>|\s\x00-\x1F\x7F])?$/u.test(name)
}

const allowedTypes = {
  txt: 'text/plain', md: 'text/markdown', csv: 'text/csv', json: 'application/json',
  png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', pdf: 'application/pdf',
  xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  patch: 'text/plain', diff: 'text/plain',
}

export function mediaType(name: string) {
  const extension = name.slice(name.lastIndexOf('.') + 1).toLowerCase()
  if (!validName(name) || !name.includes('.') || !Object.hasOwn(allowedTypes, extension)) {
    throw new TaskError('INVALID_OUTPUT', '输出文件名或类型不受支持')
  }
  return allowedTypes[extension as keyof typeof allowedTypes]
}

export function validateJob(job: Claim['job']) {
  const required = job.requiredFiles ?? []
  const inputs = job.inputArtifactIds ?? []
  if (typeof job.instruction !== 'string' || !job.instruction.trim() ||
      !Array.isArray(required) || !Array.isArray(inputs) ||
      job.outputMode !== (required.length ? 'FILES_REQUIRED' : 'RESULT_ONLY') ||
      required.some(name => !validName(name)) ||
      new Set(required.map(name => name.normalize('NFC').toLowerCase())).size !== required.length) {
    throw new TaskError('INVALID_CLAIM', '任务约定不合法')
  }
  inputs.forEach(segment)
  required.forEach(mediaType)
}

export function parseDelivery(value: string, files: string[]): Delivery {
  const invalid = new TaskError('INVALID_RESULT', 'Codex 未返回符合约定的结果')
  let result: Delivery
  try { result = JSON.parse(value) } catch { throw invalid }
  if (!result || Object.keys(result).length !== 3 || !['DONE', 'BLOCKED', 'FAILED'].includes(result.outcome) ||
      typeof result.text !== 'string' || !result.text.trim() || result.text.includes('\0') || result.text.length > 64000 ||
      !Array.isArray(result.files)) throw invalid
  const expected = result.outcome === 'DONE' ? files : []
  if (result.files.length !== expected.length || expected.some(name => !result.files.includes(name))) {
    throw new TaskError('MISSING_OUTPUT', '返回的交付清单与要求不符')
  }
  return result
}
