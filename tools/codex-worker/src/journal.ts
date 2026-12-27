import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, randomUUID } from 'node:crypto'
import { lstat, mkdir, readFile, realpath, rename, rm, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { mediaType, type Settings, type Ticket } from './protocol.ts'

// One in-flight delivery per device. No prompt, input, device token or model key
// belongs in the journal. Files and lease metadata are sealed independently.
export type Pending = Ticket & {
  requestId: string
  text: string
  files: string[]
  artifactIds?: string[]
}

export async function openJournal(config: Settings) {
  if (!config.stateDir) return
  const key = createHmac('sha256', config.token).update('agentstart-delivery-v1:' + config.url).digest()
  const scope = createHash('sha256').update(key).digest('hex')
  const directory = join(config.stateDir, 'pending-' + scope)
  async function checkPrivate(path: string) {
    const info = await lstat(path)
    if (!info.isDirectory() || (info.mode & 0o777) !== 0o700 || info.uid !== process.getuid!() ||
        await realpath(path) !== path) throw new Error('Unsafe Worker state directory')
  }
  await mkdir(config.stateDir, { recursive: true, mode: 0o700 })
  await checkPrivate(config.stateDir)

  async function write(name: string, bytes: Uint8Array) {
    const iv = randomBytes(12)
    const cipher = createCipheriv('aes-256-gcm', key, iv)
    cipher.setAAD(Buffer.from(name))
    const body = Buffer.concat([cipher.update(bytes), cipher.final()])
    const tmp = join(directory, randomUUID())
    await writeFile(tmp, Buffer.concat([iv, cipher.getAuthTag(), body]), { mode: 0o600, flag: 'wx', flush: true })
    await rename(tmp, join(directory, name))
  }

  async function read(name: string, limit: number) {
    const path = join(directory, name)
    const info = await lstat(path)
    if (!info.isFile() || info.nlink !== 1 || info.size > limit + 28) throw new Error('Unsafe journal entry')
    const bytes = await readFile(path)
    const cipher = createDecipheriv('aes-256-gcm', key, bytes.subarray(0, 12))
    cipher.setAuthTag(bytes.subarray(12, 28))
    cipher.setAAD(Buffer.from(name))
    return Buffer.concat([cipher.update(bytes.subarray(28)), cipher.final()])
  }

  async function clear() {
    await rm(directory, { recursive: true, force: true })
  }

  return {
    clear,
    async load(): Promise<Pending | undefined> {
      try {
        await checkPrivate(directory)
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code === 'ENOENT') return
        throw error
      }
      try {
        const record: Pending = JSON.parse((await read('receipt', 1024 * 1024)).toString())
        if (Date.parse(record.leaseUntil) > Date.now() && Date.parse(record.job.deadlineAt) > Date.now()) return record
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error
      }
      // Also discard any incomplete snapshots from a crash before the commit marker.
      await clear()
    },
    async stage(record: Pending, snapshots: AsyncIterable<{file: Blob}>, signal: AbortSignal) {
      await mkdir(directory, { mode: 0o700 })
      let index = 0
      for await (const { file } of snapshots) {
        signal.throwIfAborted()
        await write(record.requestId + '-' + index++, new Uint8Array(await file.arrayBuffer()))
      }
      await this.save(record)
    },
    async save(record: Pending) {
      await write('receipt', Buffer.from(JSON.stringify(record)))
    },
    async *snapshots(record: Pending) {
      for (const [index, slot] of record.files.entries()) {
        const bytes = await read(record.requestId + '-' + index, config.maxBytes)
        const sha256 = createHash('sha256').update(bytes).digest('hex')
        yield { slot, sha256, file: new Blob([bytes], { type: mediaType(slot) }) }
      }
    },
  }
}
