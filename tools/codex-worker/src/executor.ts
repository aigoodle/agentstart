import { execFile, spawn } from 'node:child_process'
import { createHash } from 'node:crypto'
import { constants } from 'node:fs'
import { lstat, mkdir, open, readdir, readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { TaskError, mediaType, parseDelivery, type Claim, type Delivery, type Settings } from './protocol.ts'

const schema = fileURLToPath(new URL('../result.schema.json', import.meta.url))
const skill = new URL('../../codex-plugin/skills/deliver-task/SKILL.md', import.meta.url)

function childEnv(): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = {}
  for (const name of ['PATH', 'HOME', 'LANG', 'LC_ALL', 'CODEX_HOME', 'CODEX_API_KEY']) {
    if (process.env[name]) env[name] = process.env[name]
  }
  return env
}

export async function prepare(root: string, signal: AbortSignal) {
  await promisify(execFile)('git', ['init', '--quiet', '--template='], {
    cwd: root, env: { PATH: process.env.PATH, GIT_CONFIG_NOSYSTEM: '1', GIT_CONFIG_GLOBAL: '/dev/null' },
    signal, timeout: 10000,
  })
  await mkdir(join(root, 'in'))
  await mkdir(join(root, 'out'))
}

export async function saveInput(root: string, index: number, input: { name: string, bytes: Buffer }) {
  const relative = 'in/' + index + '-' + input.name
  await writeFile(join(root, relative), input.bytes, { flag: 'wx', mode: 0o400 })
  return relative
}

export async function execute(settings: Settings, root: string, job: Claim['job'], inputs: string[], signal: AbortSignal) {
  const requiredFiles = job.requiredFiles ?? []
  const task = { instruction: job.instruction, outputMode: job.outputMode, inputs, requiredFiles }
  const prompt = (await readFile(skill, 'utf8')) + '\n' + JSON.stringify(task)
  signal.throwIfAborted()
  return new Promise<Delivery>((resolve, reject) => {
    const child = spawn(settings.codex, [
      '--ask-for-approval', 'never', 'exec', '--json', '--ephemeral', '--ignore-user-config',
      '--sandbox', 'workspace-write', '--output-schema', schema, '-',
    ], { cwd: root, detached: true, env: childEnv(), stdio: ['pipe', 'pipe', 'ignore'] })

    function killGroup() {
      if (child.pid) {
        try { process.kill(-child.pid, 'SIGKILL') }
        catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ESRCH') child.kill('SIGKILL') }
      }
    }

    let lastMessage = ''
    let pending = ''
    let completed = false
    let failed = false
    const invalidStream = () => { failed = true; killGroup() }
    const readEvent = (line: string) => {
      if (!line.trim()) return
      try {
        const event = JSON.parse(line)
        if (event.type === 'item.completed' && event.item?.type === 'agent_message') lastMessage = event.item.text
        if (event.type === 'turn.completed') completed = true
        if (event.type === 'turn.failed') failed = true
      } catch { invalidStream() }
    }
    signal.addEventListener('abort', killGroup, { once: true })
    child.stdin.on('error', invalidStream)
    child.stdout.on('error', invalidStream)
    child.stdout.setEncoding('utf8')
    child.stdout.on('data', (chunk: string) => {
      pending += chunk
      let newline: number
      while ((newline = pending.indexOf('\n')) !== -1) {
        readEvent(pending.slice(0, newline))
        pending = pending.slice(newline + 1)
      }
      if (pending.length > 4 * 1024 * 1024) invalidStream()
    })
    child.once('error', () => { failed = true })
    // Stop descendants even if Codex exits with a background process holding stdout open.
    child.once('exit', killGroup)
    child.once('close', code => {
      signal.removeEventListener('abort', killGroup)
      readEvent(pending)
      if (signal.aborted) return reject(signal.reason)
      if (failed || code !== 0 || !completed || typeof lastMessage !== 'string') {
        return reject(new TaskError('CODEX_FAILED', 'Codex 执行失败或未正常结束'))
      }
      try { resolve(parseDelivery(lastMessage, requiredFiles)) } catch (error) { reject(error) }
    })
    child.stdin.end(prompt)
  })
}

// The output directory itself can be replaced. Open it without following links,
// then open each file relative to the pinned Linux descriptor, also without following links.
export async function* outputs(root: string, files: string[], limit: number) {
  const invalid = new TaskError('INVALID_OUTPUT', '交付物不是允许大小的普通文件，或包含链接')
  const flags = constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK
  const directory = await open(join(root, 'out'), flags | constants.O_DIRECTORY).catch(() => { throw invalid })
  try {
    const pinned = '/proc/self/fd/' + directory.fd
    const actual = await readdir(pinned)
    if (files.some(name => !actual.includes(name))) throw new TaskError('MISSING_OUTPUT', '缺少约定的交付文件')
    if (actual.length !== files.length) throw new TaskError('EXTRA_OUTPUT', '输出目录含未声明文件')
    for (const slot of files) {
      const type = mediaType(slot)
      const path = join(pinned, slot)
      if (!(await lstat(path)).isFile()) throw invalid
      const file = await open(path, flags)
      try {
        const before = await file.stat()
        if (!before.isFile() || before.nlink !== 1 || !before.size || before.size > limit) throw invalid
        const bytes = new Uint8Array(before.size)
        let offset = 0
        while (offset < bytes.length) {
          const { bytesRead } = await file.read(bytes, offset, bytes.length - offset, offset)
          if (!bytesRead) throw invalid
          offset += bytesRead
        }
        const after = await file.stat()
        if (after.size !== before.size || after.ctimeMs !== before.ctimeMs || after.nlink !== 1) throw invalid
        const sha256 = createHash('sha256').update(bytes).digest('hex')
        yield { slot, sha256, file: new Blob([bytes], { type }) }
      } finally { await file.close() }
    }
  } finally { await directory.close() }
}
