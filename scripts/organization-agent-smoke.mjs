/**
 * Opt-in AgentScope test for an isolated loopback installation with the built-in openai-compatible provider.
 * Creates one test agent, one workflow, grants on test member d and example work, chat and evidence rows.
 * Use a disposable orgtest PostgreSQL container, empty provider credentials and a fresh d profile.
 * ORG_TEST_CONTAINER=agentstart-organization-test-... ORG_TEST_TOKENS_FILE=/tmp/.../sessions.json \
 *   node scripts/organization-agent-smoke.mjs
 * ORG_TEST_PORT and ORG_TEST_SECOND_PORT select the application instances (default 19381).
 */
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { createCipheriv, createHash, randomBytes, randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { setTimeout as sleep } from 'node:timers/promises'

const db = process.env.ORG_TEST_CONTAINER
assert.match(db || '', /^agentstart-organization-test-[a-zA-Z0-9_-]+$/)
const tokens = JSON.parse(process.env.ORG_TEST_TOKENS || readFileSync(process.env.ORG_TEST_TOKENS_FILE, 'utf8'))
const primary = process.env.ORG_TEST_PORT || '19381'
const secondary = process.env.ORG_TEST_SECOND_PORT || primary
for (const p of [primary, secondary]) assert.match(p, /^\d{4,5}$/)
for (const user of ['b', 'd', 'e']) assert.ok(tokens[user], 'Test identity not configured')

function sql(input) {
  return execFileSync('docker', ['exec', '-i', db, 'psql', '-XqAt', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres', '-d', 'orgtest'],
    { input, encoding: 'utf8' }).trim()
}

async function call(user, path, body, method = body ? 'POST' : 'GET', port = primary) {
  const response = await fetch('http://127.0.0.1:' + port + '/agent-start/organization/' + path, {
    headers: { Authorization: 'Bearer ' + tokens[user], 'Content-Type': 'application/json' },
    body: body && JSON.stringify(body), method, signal: AbortSignal.timeout(15000), redirect: 'error',
  })
  const result = await response.json().catch(() => ({}))
  assert.equal(response.status, 200, [method, path, response.status, result.code].join(' '))
  assert.equal(result.code, 'ok')
  return result.data
}

const appId = 'org-local-agent-' + randomUUID()

// Same per-tenant format as CredentialCodec. Only the loopback URL and a one-use fictitious key are stored.
function modelConfig() {
  const root = process.env.ORG_TEST_MODEL_SECRET || 'demo-secret-change-me'
  const key = createHash('sha256').update(root + '\u001fagent-start-model-tenant\u001feast').digest()
  const iv = randomBytes(12)
  const aes = createCipheriv('aes-256-gcm', key, iv)
  const config = JSON.stringify({ baseUrl: 'http://127.0.0.1:' + model.address().port + '/v1', apiKey: 'local-' + appId })
  return 'tenant:v1:agcm:' + Buffer.concat([iv, aes.update(config), aes.final(), aes.getAuthTag()]).toString('base64url')
}

let calls = 0
let calculatorCalls = 0
let toolResponses = 0
let invalid
let grant
const model = createServer(async (req, res) => {
  try {
    if (req.method !== 'POST' || !req.url.endsWith('/chat/completions')) return res.writeHead(404).end()
    let raw = ''
    for await (const part of req) {
      raw += part.toString()
      if (raw.length > 256000) throw new Error('Unexpected model input')
    }
    const body = JSON.parse(raw)
    if (body.model !== appId) return res.writeHead(404).end()
    calls++
    const names = body.tools?.map(tool => tool.function.name) || []
    const tool = body.messages.find(m => m.role === 'tool')
    const calculate = body.messages.some(m => m.role === 'user' && JSON.stringify(m.content).includes('6*7'))
    const chat = raw.includes('公开介绍')
    const route = raw.includes('匿名推荐联调')
    const summary = raw.includes('请核对各分类数量')
    if (chat || route || summary) {
      assert.equal(names.length, 0)
      assert.ok(!raw.includes('PRIVATE_CONFIG'))
    } else {
      assert.deepEqual(names, ['calculator'])
    }
    let delta = { content: chat ? '公开答复完成' : '交期报告草稿' }
    if (route) {
      assert.ok(!/userId|displayName|departmentId|roleId|requester|PRIVATE_DETAILS/.test(raw))
      delta = { content: '1' }
    } else if (summary) {
      const payload = body.messages.find(m => m.role === 'user').content
      const report = typeof payload === 'string' ? payload : payload.find(part => part.type === 'text').text
      assert.match(report, /近 7 日已验收 [0-9]+ 项/)
      assert.ok(!report.includes('AgentScope 本机联调'))
      delta = { content: report }
    } else if (calculate && !tool) {
      calculatorCalls++
      delta = { tool_calls: [{ index: 0, id: 'call_1', type: 'function',
        function: { name: 'calculator', arguments: JSON.stringify({ expression: '6*7' }) } }] }
    } else if (tool) {
      assert.ok(JSON.stringify(tool.content).includes('42'), 'The real calculator must return 42')
      toolResponses++
      delta = { content: '42' }
    }
    const common = { id: 'chatcmpl-' + calls, created: Math.floor(Date.now() / 1000), model: appId }
    const usage = { prompt_tokens: 20, completion_tokens: 4, total_tokens: 24 }
    const finish = delta.tool_calls ? 'tool_calls' : 'stop'
    if (body.stream) {
      res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8', 'Cache-Control': 'no-cache' })
      const chunk = (delta, finish_reason = null) => res.write('data: ' + JSON.stringify({
        ...common, object: 'chat.completion.chunk', choices: [{ index: 0, delta, finish_reason }],
        ...(finish_reason && { usage }),
      }) + '\n\n')
      chunk({ role: 'assistant' })
      chunk(delta)
      chunk({}, finish)
      res.end('data: [DONE]\n\n')
    } else {
      res.writeHead(200, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({ ...common, object: 'chat.completion', usage,
        choices: [{ index: 0, message: { role: 'assistant', ...delta }, finish_reason: finish }] }))
    }
  } catch (error) {
    invalid = error
    res.writeHead(400).end()
  }
})

async function eventually(read, ready) {
  for (let i = 0; i < 100; i++) {
    if (invalid) throw invalid
    const value = await read()
    if (ready(value)) return value
    await sleep(300)
  }
  throw new Error('Worker did not finish, local model calls ' + calls)
}

async function assign(taskType, description, mode, requester = 'b') {
  const work = await call(requester, 'work-items', { clientRequestId: randomUUID(), taskType,
    title: 'AgentScope 本机联调', description, assignment: { mode: 'USER', userId: 'd' }, execution: { mode } })
  const item = await eventually(() => call('d', 'work-items/' + work.id, undefined, 'GET', secondary),
    w => !['IN_PROGRESS', 'ASSIGNED'].includes(w.status))
  assert.notEqual(item.status, 'NEEDS_ATTENTION', 'Worker error after ' + calls + ' local model calls')
  return item
}

async function act(user, item, action) {
  return call(user, 'work-items/' + item.id + '/actions', { clientRequestId: randomUUID(), action,
    expectedVersion: item.version, assignmentRevision: item.assignmentRevision })
}

// Exercise the same two-step template as the procurement walkthrough. Only the
// first node can call a model, and the second node requires a different human.
async function workflow() {
  const graph = JSON.parse(readFileSync(new URL('../docs/organization-workflow.json', import.meta.url), 'utf8'))
  assert.deepEqual(graph.nodes.map(n => n.type), ['START', 'ORG_TASK', 'IF_ELSE', 'ORG_TASK', 'END', 'END'])
  Object.assign(graph.nodes[1].data, {
    title: '核算数量', taskType: 'math.calculate',
    assignment: { mode: 'SMART', skills: ['业务汇总'] }, execution: { mode: 'AUTO_LIMITED' },
  })
  Object.assign(graph.nodes[3].data, {
    title: '人工复核', assignment: { mode: 'USER', userId: 'b' }, execution: { mode: 'HUMAN_ONLY' },
  })
  const encoded = Buffer.from(JSON.stringify(graph)).toString('base64')
  const flow = 'org-check-' + randomUUID()
  const version = flow + '-v1'
  sql(`BEGIN;
    INSERT INTO goodle_apps(id,tenant_id,name,mode,workflow_id,published,created_at,updated_at)
      VALUES ('${flow}','east','内部核算','workflow','${version}',true,now(),now());
    INSERT INTO goodle_workflows(id,tenant_id,app_id,name,mode,graph,version,published,created_at,updated_at)
      VALUES ('${version}','east','${flow}','内部核算','workflow',convert_from(decode('${encoded}','base64'),'UTF8'),'v1',true,now(),now());
    COMMIT;`)
  assert.ok((await call('b', 'flows')).some(item => item.appId === flow))
  assert.ok((await call('e', 'flows')).every(item => item.appId !== flow))
  const room = await call('b', 'conversations', { type: 'GROUP', name: '核算验证', memberIds: ['d'], clientRequestId: randomUUID() })
  const from = 'conversations/' + room.id + '/messages'
  const msg = await call('b', from, { clientMessageId: randomUUID(), text: '6*7' })
  const path = 'flows/' + flow + '/launch'
  const body = { clientRequestId: randomUUID(), conversationId: room.id, messageId: msg.id, workflowId: version }
  const started = await call('b', path, body)
  assert.equal(started.status, 'WAITING')
  const lookup = () => call('b', path, { ...body, clientRequestId: randomUUID() }, 'POST', secondary)
  const items = await eventually(() => call('b', 'work-items?view=mine', undefined, 'GET', secondary),
    all => all.some(w => w.runId === started.runId && w.nodeId === 'review' && w.status === 'ASSIGNED'))
  const [first, review] = ['compare', 'review'].map(node => items.find(w => w.runId === started.runId && w.nodeId === node))
  assert.equal(first.messageId, msg.id)
  assert.equal(first.assigneeUserId, 'd')
  assert.ok(first.agentRunId)
  assert.equal(first.result.text, '42')
  assert.equal(review.assigneeUserId, 'b')
  assert.ok(review.description.includes('42'))
  const submit = { clientRequestId: randomUUID(), expectedVersion: review.version, assignmentRevision: review.assignmentRevision,
    action: 'SUBMIT', result: { text: '核对无误' } }
  const receipts = await Promise.all([primary, secondary].map(port =>
    call('b', 'work-items/' + review.id + '/actions', submit, 'POST', port)))
  assert.equal(receipts[0].version, receipts[1].version)
  assert.equal(receipts[0].events.filter(e => e.action === 'SUBMIT').length, 1)
  const end = await eventually(lookup, item => item.status === 'SUCCEEDED')
  assert.equal(end.runId, started.runId)
  const cards = (await call('b', from)).filter(m => m.workItemId)
  assert.deepEqual(cards.map(m => m.workStatus), ['COMPLETED', 'COMPLETED'])
  console.log('PASS group launch, skill-based routing, offline AgentScope delivery, human review, duplicate submission and original workflow completion')
}

async function run() {
  for (const user of ['b', 'd', 'e']) {
    const me = await call(user, 'me')
    assert.equal(me.id, user)
    assert.equal(me.tenantId, user === 'e' ? 'west' : 'east')
  }
  assert.equal(sql("SELECT count(*) FROM goodle_provider_credential WHERE tenant_id='east' AND provider_name='openai-compatible';"), '0',
    'Local provider credentials must be empty')
  const initial = await call('d', 'me/agent')
  // The smoke account must be unbound or bound to an earlier disposable run of this test.
  if (initial.version > 0) assert.match(initial.appId, /^org-local-agent-[0-9a-f-]{36}$/)
  const definition = { id: appId, tenantId: 'east', name: '本机测试代理', runtimeType: 'AGENTSCOPE',
    modelProvider: 'openai-compatible', modelName: appId, instructions: 'PRIVATE_CONFIG', toolSelectionConfigured: true,
    toolNames: ['calculator', 'current_time'], memoryEnabled: true }
  sql("BEGIN; INSERT INTO goodle_model(id,tenant_id,provider_name,model_name,model_type,encrypted_config) VALUES ('" +
    appId + "','east','openai-compatible','" + appId + "','llm','" + modelConfig() + "');" +
    "INSERT INTO goodle_apps(id,tenant_id,name,mode,published,model_name,model_provider) VALUES ('" +
    appId + "','east','本机测试代理','agent',true,'" + appId + "','openai-compatible');" +
    "INSERT INTO goodle_agent_versions(id,tenant_id,app_id,version_number,definition_json,published_at) VALUES ('" +
    appId + "-v1','east','" + appId + "',1,'" + JSON.stringify(definition) + "',CURRENT_TIMESTAMP); COMMIT;")
  grant = await call('d', 'me/agent', { paused: false, expectedVersion: initial.version, appId, mode: 'AUTO_LIMITED',
    taskTypes: ['report.draft', 'math.calculate', 'work.summary'], skills: ['业务汇总'], allowCalculator: true, publicChat: true }, 'PATCH')
  assert.equal(grant.versionId, appId + '-v1')
  const west = await call('e', 'me/agent')
  assert.ok(west.apps.every(app => app.id !== appId))
  console.log('PASS local fixture, version pin and tenant isolation')
  const draft = await assign('report.draft', '准备交期报告', 'DRAFT_CONFIRM')
  assert.equal(draft.status, 'WAITING_REVIEW')
  assert.equal(draft.draft, '交期报告草稿')
  assert.equal((await act('d', draft, 'CONFIRM')).status, 'COMPLETED')
  console.log('PASS AgentScope draft and user confirmation')
  const completed = await assign('math.calculate', '6*7', 'AUTO_LIMITED')
  assert.equal(completed.status, 'COMPLETED')
  assert.equal(completed.result.text, '42')
  assert.equal(calculatorCalls, 1)
  assert.equal(toolResponses, 1)
  await act('b', completed, 'ACCEPT')
  const policy = await call('d', 'me/agent')
  assert.ok(policy.evidence.some(row => row.source === 'TOOL' && row.skill === '计算器' && row.contribution === 'AGENT'))
  console.log('PASS real calculator tool, verified auto-completion and accepted tool evidence')
  const conversation = await call('b', 'conversations', { type: 'AGENT', agentUserId: 'd', clientRequestId: randomUUID() })
  const messages = 'conversations/' + conversation.id + '/messages'
  const question = await call('b', messages, { clientMessageId: randomUUID(), text: '公开介绍' })
  const replies = await eventually(() => call('b', messages + '?after=' + question.seq, undefined, 'GET', secondary),
    rows => rows.some(row => row.replyToId === question.id))
  assert.ok(replies.some(row => row.senderType === 'AGENT' && row.text === '公开答复完成'))
  console.log('PASS isolated public agent chat')
  const selection = await call('d', 'assignments/preview', { title: '匿名推荐联调', taskType: 'weekly',
    description: 'PRIVATE_DETAILS', assignment: { mode: 'SMART', useLlm: true, skills: ['业务汇总'] } })
  if (invalid) throw invalid
  assert.equal(selection.source, 'LLM')
  assert.equal(selection.recommendedUserId, 'd')
  console.log('PASS tool-free model routing by anonymous option, no private details')
  const report = await assign('work.summary', '汇总本人近七天的数据', 'AUTO_LIMITED', 'd')
  assert.equal(report.status, 'COMPLETED')
  assert.match(report.result.text, /"math.calculate":[1-9]/)
  assert.equal(calls, 6)
  console.log('PASS independently verified report')
  await workflow()
  assert.equal(calls, 8)
  assert.equal(calculatorCalls, 2)
  assert.equal(toolResponses, 2)
  const paused = await call('d', 'me/agent', { expectedVersion: grant.version, paused: true }, 'PATCH')
  assert.equal(paused.paused, true)
  grant = undefined
  const directory = await call('b', 'members', undefined, 'GET', secondary)
  assert.equal(directory.items.find(person => person.id === 'd').publicChat, false)
  const pending = await call('b', 'work-items', {
    clientRequestId: randomUUID(), title: '暂停后只通知本人', taskType: 'math.calculate', description: '6*7',
    assignment: { mode: 'USER', userId: 'd' }, execution: { mode: 'AUTO_LIMITED' },
  }, 'POST', secondary)
  assert.equal(pending.status, 'ASSIGNED')
  assert.equal((await act('b', pending, 'CANCEL')).status, 'CANCELLED')
  assert.equal(calls, 8)
  console.log('PASS authorization paused across instances, no new model calls or public chat')
}

// Binding is a prerequisite: the test never falls through to an existing local inference service.
model.listen(0, '127.0.0.1')
await once(model, 'listening')
try {
  await run()
} finally {
  try {
    if (grant) {
      const paused = await call('d', 'me/agent', { expectedVersion: grant.version, paused: true }, 'PATCH')
      assert.equal(paused.paused, true)
    }
  } finally {
    model.closeAllConnections()
    model.close()
  }
}
