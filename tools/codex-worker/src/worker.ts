import { randomUUID } from 'node:crypto'
import { openJournal, type Pending } from './journal.ts'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { ApiError, attemptApi, claim } from './api.ts'
import { execute, outputs, prepare, saveInput } from './executor.ts'
import { TaskError, validateJob, type Ticket, type Settings } from './protocol.ts'

function lease(settings: Settings, task: Ticket, stopping: AbortSignal) {
  const expired = new AbortController()
  const signal = AbortSignal.any([expired.signal, stopping])
  const api = attemptApi(settings, task, signal)
  const deadline = Date.parse(task.job.deadlineAt)
  let watch: NodeJS.Timeout
  let next: NodeJS.Timeout
  let pending: Promise<void> | undefined
  let phase = 'RUNNING'
  const stop = () => expired.abort(new TaskError('LEASE_LOST', '执行权已失效'))

  function schedule(until: string) {
    const remaining = Math.min(Date.parse(until), deadline) - Date.now()
    if (!Number.isFinite(remaining) || remaining <= 0) return stop()
    task.leaseUntil = until
    clearTimeout(watch)
    watch = setTimeout(stop, remaining)
    // A slow or unreachable service must not disable the local expiration timer.
    next = setTimeout(() => { pending = renew() }, Math.min(settings.heartbeatMs, Math.ceil(remaining / 3)))
  }

  async function renew() {
    try {
      const receipt = await api.heartbeat(phase)
      if (!signal.aborted) schedule(receipt.leaseUntil)
    } catch { stop() }
  }

  async function pause() {
    clearTimeout(next)
    await pending
    clearTimeout(next)
    signal.throwIfAborted()
  }

  schedule(task.leaseUntil)
  return {
    signal, api,
    async uploading() {
      await pause()
      phase = 'UPLOADING'
      await renew()
      signal.throwIfAborted()
    },
    // A successful completion revokes the lease. Suppress racing heartbeats while
    // retrying a lost final response with the original idempotency key.
    pause,
    async dispose() {
      stop()
      clearTimeout(next)
      clearTimeout(watch)
      await pending
    },
  }
}

export async function poll(settings: Settings, once: boolean, stopping: AbortSignal) {
  const journal = await openJournal(settings)
  const task = await journal?.load() ?? await claim(settings, once, stopping)
  if (!task) return 'idle'
  if (!task.leaseToken) throw new TaskError('INVALID_CLAIM', '领取响应缺少租约')
  const current = lease(settings, task, stopping)
  const { api, signal } = current
  let root: string | undefined
  let saved = 'requestId' in task
  try {
    let delivery: Pending
    try {
      signal.throwIfAborted()
      if ('requestId' in task) {
        delivery = task
      } else {
        validateJob(task.job)
        root = await mkdtemp(join(tmpdir(), 'agentstart-codex-'))
        await prepare(root, signal)
        const inputs: string[] = []
        for (const id of task.job.inputArtifactIds ?? []) {
          inputs.push(await saveInput(root, inputs.length + 1, await api.download(id)))
        }
        const result = await execute(settings, root, task.job, inputs, signal)
        if (result.outcome !== 'DONE') {
          throw result.outcome === 'BLOCKED'
            ? new TaskError('BLOCKED', '任务缺少必要输入、工具或执行权限')
            : new TaskError('EXECUTION_FAILED', 'Codex 未能完成任务')
        }
        delivery = {
          job: { jobId: task.job.jobId, deadlineAt: task.job.deadlineAt },
          attemptId: task.attemptId, leaseToken: task.leaseToken, leaseUntil: task.leaseUntil,
          requestId: randomUUID(), text: result.text, files: result.files,
        }
        if (journal) {
          await journal.stage(delivery, outputs(root, result.files, settings.maxBytes), signal)
          saved = true
        }
      }

      if (!delivery.artifactIds) {
        if (delivery.files.length) await current.uploading()
        const snapshots = journal ? journal.snapshots(delivery) : outputs(root!, delivery.files, settings.maxBytes)
        const ids: string[] = []
        for await (const { slot, sha256, file } of snapshots) {
          signal.throwIfAborted()
          ids.push(await api.upload(slot, sha256, file))
          delivery.leaseUntil = task.leaseUntil
          await journal?.save(delivery)
        }
        delivery.artifactIds = ids
        delivery.leaseUntil = task.leaseUntil
        await journal?.save(delivery)
      }
    } catch (error) {
      signal.throwIfAborted()
      if (error instanceof ApiError && ([401, 403, 409].includes(error.status) ||
          (saved && ([0, 408, 429].includes(error.status) || error.status >= 500)))) throw error
      const failure = error instanceof TaskError ? error : error instanceof ApiError
        ? new TaskError('TRANSFER_FAILED', '文件传输失败')
        : new TaskError('WORKER_FAILED', '执行环境或文件处理异常')
      await current.pause()
      await api.fail(failure.code, failure.message)
      await journal?.clear()
      return 'failed'
    }
    await current.pause()
    await api.complete(delivery.requestId, delivery.text, delivery.artifactIds)
    await journal?.clear()
    return 'completed'
  } catch (error) {
    if ((error instanceof ApiError && error.status === 409) ||
        (error instanceof TaskError && error.code === 'LEASE_LOST')) await journal?.clear()
    throw error
  } finally {
    await current.dispose()
    if (root) await rm(root, { force: true, recursive: true })
  }
}
