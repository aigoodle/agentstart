import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { mkdtemp, readFile, readdir, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test, type TestContext } from 'node:test'
import { setTimeout as sleep } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { openJournal } from '../src/journal.ts'
import { poll } from '../src/worker.ts'
import { parseDelivery, settings, TaskError, validateJob, type Claim } from '../src/protocol.ts'

const config = settings({
  AGENTSTART_CODEX_URL: 'https://unit.invalid/agent-start/codex/v1/',
  AGENTSTART_WORKER_TOKEN: 'test-device',
  AGENTSTART_HEARTBEAT_MS: '100',
  CODEX_BIN: fileURLToPath(new URL('./fixtures/fake-codex.mjs', import.meta.url)),
})
const later = (ms = 60000) => new Date(Date.now() + ms).toISOString()
const attempt = '/jobs/job01/attempts/attempt01/'
const delivery = (instruction: string, requiredFiles: string[] = []): Claim => ({
  job: {
    jobId: 'job01', instruction, requiredFiles, deadlineAt: later(),
    outputMode: requiredFiles.length ? 'FILES_REQUIRED' : 'RESULT_ONLY',
  },
  leaseToken: 'test-lease', attemptId: 'attempt01', leaseUntil: later(),
})

type RequestLog = { path: string, headers: Headers, body: any }

function mock(t: TestContext, task: Claim | null, reply?: (call: RequestLog) => Response | Promise<Response | void> | void) {
  const log: RequestLog[] = []
  t.mock.method(globalThis, 'fetch', async (url: string, init: RequestInit) => {
    if (!url.startsWith(config.url) || init.redirect !== 'error') throw new Error('invalid endpoint')
    const path = url.slice(config.url.length)
    const headers = new Headers(init.headers)
    const body = typeof init.body === 'string' ? JSON.parse(init.body) : init.body
    const call = { path, headers, body }
    log.push(call)
    const response = await reply?.(call)
    if (response) return response
    if (path === '/claim') return task ? Response.json(task) : new Response(null, { status: 204 })
    if (path === attempt + 'heartbeat') return Response.json({ leaseUntil: later() })
    if (path === attempt + 'artifacts') {
      return Response.json({ artifactId: 'art01', slot: body.get('slot'), sha256: body.get('sha256') })
    }
    if (path === attempt + 'complete') return Response.json({ jobId: 'job01', status: 'SUCCEEDED' })
    if (path === attempt + 'fail') return Response.json({ jobId: 'job01', status: 'FAILED' })
    return new Response(null, { status: 404 })
  })
  return log
}

function once() { return poll(config, true, new AbortController().signal) }

test('empty queue has no follow-up requests', async t => {
  const calls = mock(t, null)
  assert.equal(await once(), 'idle')
  assert.equal(calls.length, 1)
  assert.equal(calls[0].body.waitSeconds, 0)
})

test('text delivery replays one claim and one completion key without leaking credentials', async t => {
  const task = delivery('文字结论')
  let lostClaim = true
  let lostAck = true
  const calls = mock(t, task, ({ path }) => {
    if (path === '/claim' && lostClaim) {
      lostClaim = false
      throw new TypeError('lost response')
    }
    if (path.endsWith('/complete') && lostAck) {
      lostAck = false
      return new Response(null, { status: 503 })
    }
  })
  const old = process.env.UNRELATED_KEY
  process.env.UNRELATED_KEY = 'not-for-agent'
  t.after(() => { if (old !== undefined) process.env.UNRELATED_KEY = old; else delete process.env.UNRELATED_KEY })
  assert.equal(await once(), 'completed')
  assert.deepEqual(calls[0].body, calls[1].body)
  const receipts = calls.filter(c => c.path.endsWith('/complete'))
  assert.equal(receipts.length, 2)
  assert.deepEqual(receipts[0].body, receipts[1].body)
  assert.equal(receipts[0].body.text, 'mock-ok')
  assert.deepEqual(receipts[0].body.artifactIds, [])
  for (const call of calls) {
    assert.equal(call.headers.get('authorization'), 'Bearer test-device')
    assert.equal(call.headers.get('x-lease-token'), call.path === '/claim' ? null : task.leaseToken)
    assert.doesNotMatch(JSON.stringify(call.body), /test-device|test-lease/)
    assert.ok(!call.path.endsWith('/artifacts'))
  }
})

test('binary transport checks uploaded slot, digest, and retries only the lost upload', async t => {
  const task = delivery('分析数据', ['日报.md'])
  task.job.inputArtifactIds = ['input-1']
  let lost = true
  const calls = mock(t, task, ({ path }) => {
    if (path.endsWith('/inputs/input-1')) return new Response('输入', {
      headers: { 'Content-Disposition': "attachment; filename=x; filename*=UTF-8''%E6%95%B0%E6%8D%AE.txt" },
    })
    if (path.endsWith('/artifacts') && lost) {
      lost = false
      throw new TypeError('lost response')
    }
  })
  assert.equal(await once(), 'completed')
  const uploads = calls.filter(c => c.path.endsWith('/artifacts'))
  assert.equal(uploads.length, 2)
  for (const { body } of uploads) {
    const file = body.get('file')
    assert.equal(file.name, '日报.md')
    assert.equal(body.get('slot'), file.name)
    assert.equal(await file.text(), 'mock-report\n输入')
    assert.equal(body.get('sha256'), createHash('sha256').update(await file.text()).digest('hex'))
  }
  assert.equal(calls.filter(c => c.path.endsWith('/inputs/input-1')).length, 1)
  assert.ok(calls.some(c => c.body?.phase === 'UPLOADING'))
  assert.deepEqual(calls.at(-1)?.body.artifactIds, ['art01'])
})

for (const [marker, expected] of Object.entries({
  missing: 'MISSING_OUTPUT', symlink: 'INVALID_OUTPUT', hardlink: 'INVALID_OUTPUT', swap: 'INVALID_OUTPUT',
  extra: 'EXTRA_OUTPUT', crash: 'CODEX_FAILED', partial: 'CODEX_FAILED', blocked: 'BLOCKED', fail: 'EXECUTION_FAILED',
})) {
  test('rejects ' + marker + ' without uploading or completing', async t => {
    const calls = mock(t, delivery('[' + marker + ']', ['report.md']))
    assert.equal(await once(), 'failed')
    assert.equal(calls.at(-1)?.path, attempt + 'fail')
    assert.equal(calls.at(-1)?.body.code, expected)
    assert.ok(!calls.some(c => c.path.endsWith('/artifacts') || c.path.endsWith('/complete')))
  })
}

test('HTTP 409 while executing stops Codex and its process group before cleanup', async t => {
  const parent = await mkdtemp(join(tmpdir(), 'worker-check-'))
  const old = process.env.TMPDIR
  process.env.TMPDIR = parent
  t.after(async () => {
    if (old !== undefined) process.env.TMPDIR = old
    else delete process.env.TMPDIR
    await rm(parent, { recursive: true, force: true })
  })
  const task = delivery('[wait]')
  const pids: number[] = []
  const calls = mock(t, task, async ({ path }) => {
    if (path.endsWith('/heartbeat')) {
      try {
        const [folder] = await readdir(parent)
        pids.push(...JSON.parse(await readFile(join(parent, folder, 'waiting'), 'utf8')))
        return new Response(null, { status: 409 })
      } catch { /* The child may not have written the marker yet. */ }
    }
  })
  await assert.rejects(poll(config, true, AbortSignal.timeout(5000)), { code: 'LEASE_LOST' })
  assert.deepEqual(await readdir(parent), [])
  assert.equal(pids.length, 2)
  for (const pid of pids) {
    // A container's PID 1 may defer collecting an already terminated grandchild.
    const status = await readFile('/proc/' + pid + '/status', 'utf8').catch(() => '')
    assert.ok(!status || /^State:\s+Z/m.test(status))
  }
  assert.ok(calls.every(c => c.path === '/claim' || c.path.endsWith('/heartbeat')))
})

test('a stalled heartbeat cannot extend the local lease', async t => {
  const task = delivery('[wait]')
  task.leaseUntil = later(350)
  const calls = mock(t, task, async ({ path }) => {
    if (path.endsWith('/heartbeat')) {
      await sleep(350)
      return Response.json({ leaseUntil: later() })
    }
  })
  await assert.rejects(poll(config, true, AbortSignal.timeout(2000)), { code: 'LEASE_LOST' })
  assert.equal(calls.filter(c => c.path.endsWith('/heartbeat')).length, 1)
})

test('invalid output paths, malformed results and remote cleartext endpoints are rejected', () => {
  for (const files of [['../x.md'], ['.env'], ['a\\b.txt'], ['x.md', 'X.MD'], ['a.exe']]) {
    assert.throws(() => validateJob(delivery('test', files).job), TaskError)
  }
  for (const result of ['{}', '{"text":" ","outcome":"DONE","files":[]}', '{"text":"a","outcome":"DONE","files":["x"]}']) {
    assert.throws(() => parseDelivery(result, []), TaskError)
  }
  for (const url of ['http://host.example', 'https://user:pass@host.example', 'https://host.example?token=1']) {
    assert.throws(() => settings({ AGENTSTART_CODEX_URL: url, AGENTSTART_WORKER_TOKEN: 'test' }))
  }
})

for (const lost of ['artifacts', 'complete']) {
  test('restart replays ' + lost + ' without claiming or running the model again', async t => {
    const stateDir = await mkdtemp(join(tmpdir(), 'worker-state-'))
    t.after(() => rm(stateDir, { recursive: true, force: true }))
    const task = delivery('private-instruction', ['secret.md'])
    const shutdown = new AbortController()
    const calls = mock(t, task, ({ path }) => {
      if (path.endsWith('/' + lost) && !shutdown.signal.aborted) {
        shutdown.abort()
        throw new TypeError('disconnected')
      }
    })
    const withState = { ...config, stateDir }
    await assert.rejects(poll(withState, true, shutdown.signal), { name: 'AbortError' })
    const [folder] = await readdir(stateDir)
    const files = await readdir(join(stateDir, folder))
    assert.ok(files.includes('receipt'))
    for (const file of files) {
      const bytes = await readFile(join(stateDir, folder, file))
      assert.doesNotMatch(bytes.toString(), /private-instruction|mock-ok|mock-report|test-device|test-lease|secret.md/)
    }
    const restart = { ...withState, codex: '/non-existent/codex' }
    assert.equal(await poll(restart, true, new AbortController().signal), 'completed')
    assert.deepEqual(await readdir(stateDir), [])
    assert.equal(calls.filter(c => c.path === '/claim').length, 1)
    const uploads = calls.filter(c => c.path.endsWith('/artifacts'))
    const receipts = calls.filter(c => c.path.endsWith('/complete'))
    if (lost === 'artifacts') {
      assert.equal(uploads.length, 2)
      assert.equal(uploads[0].body.get('sha256'), uploads[1].body.get('sha256'))
    } else {
      assert.equal(uploads.length, 1)
      assert.equal(receipts.length, 2)
      assert.deepEqual(receipts[0].body, receipts[1].body)
    }
  })
}

test('expired local state is discarded without resending, a different credential cannot resume it', async t => {
  const stateDir = await mkdtemp(join(tmpdir(), 'worker-expiry-'))
  t.after(() => rm(stateDir, { recursive: true, force: true }))
  const journal = await openJournal({ ...config, stateDir })
  const other = await openJournal({ ...config, stateDir, token: 'other-device' })
  assert.ok(journal && other)
  const task = delivery('test')
  const record = {
    ...task, job: { jobId: task.job.jobId, deadlineAt: task.job.deadlineAt },
    files: [], requestId: 'receipt-id', text: 'test',
  }
  await journal.stage(record, (async function* () {})(), new AbortController().signal)
  assert.equal(await other.load(), undefined)
  assert.deepEqual(await journal.load(), record)
  await journal.save({ ...record, leaseUntil: later(-1000) })
  assert.equal(await journal.load(), undefined)
  assert.deepEqual(await readdir(stateDir), [])
})

test('a malformed completion response is never treated as success', async t => {
  mock(t, delivery('test'), ({ path }) => {
    if (path.endsWith('/complete')) return Response.json({ jobId: 'other', status: 'SUCCEEDED' })
  })
  await assert.rejects(once(), { code: 'INVALID_RECEIPT' })
})
