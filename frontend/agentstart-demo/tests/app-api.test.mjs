import assert from 'node:assert/strict'
import test from 'node:test'
import { createDb } from '../mock/db.ts'
import { matchRoute } from '../mock/handlers.ts'

function request(db, method, path, body) {
  const match = matchRoute(method, path)
  assert.ok(match, path)
  return match.route.handler({ db, params: match.params, body, query: new URLSearchParams() })
}

test('mock API access persists independently from publication and app settings', () => {
  const db = createDb()
  const app = db.agents.find(a => a.mode === 'agent')
  const before = structuredClone(app)
  const path = '/apps/' + app.id
  assert.deepEqual(request(db, 'GET', path + '/model-config'), { userInputFormJson: null })
  for (const enableApi of [true, false]) {
    const result = request(db, 'PUT', path + '/api-access', { enableApi, published: !before.published })
    assert.deepEqual(result, { enableApi })
    assert.deepEqual(request(db, 'GET', '/agents/' + app.id), { ...before, enableApi })
  }
  assert.throws(() => request(db, 'PUT', path + '/api-access', { enableApi: 'true' }), { status: 400 })
  assert.throws(() => request(db, 'PUT', '/apps/missing/api-access', { enableApi: true }), { status: 404 })
})

test('mock monitoring shows healthy and failed exporters without real targets', () => {
  const db = createDb()
  const path = '/apps/' + db.agents[0].id + '/observability/'
  assert.deepEqual(request(db, 'GET', path + 'traces'), { items: [], total: 0, limit: 20, offset: 0 })
  const { querySource, exporters } = request(db, 'GET', path + 'delivery')
  assert.equal(querySource, 'local')
  assert.deepEqual(exporters.map(e => [e.type, Boolean(e.lastError)]), [
    ['local', false], ['agentstart', false], ['otlp', false], ['langsmith', true],
  ])
  assert.ok(exporters.every(e => !e.endpoint && !e.headers && !e.apiKey))
})

test('mock trace links OTLP identifiers while keeping app-scoped detail queries', () => {
  const db = createDb()
  const path = '/apps/app-2/observability/traces'
  const { items: [run] } = request(db, 'GET', path)
  assert.match(run.extra.metadata['otel.trace_id'], /^[a-f0-9]{32}$/)
  assert.match(run.extra.metadata['otel.span_id'], /^[a-f0-9]{16}$/)
  assert.deepEqual(request(db, 'GET', path + '/' + run.trace_id), [run])
  assert.deepEqual(request(db, 'GET', '/apps/app-1/observability/traces/' + run.trace_id), [])
})
