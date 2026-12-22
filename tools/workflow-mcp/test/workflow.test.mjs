import test from 'node:test';
import assert from 'node:assert/strict';
import { AgentStartClient } from '../src/client.mjs';
import { createTools, invokeTool, graphHash } from '../src/tools.mjs';
import { contract } from '../src/contract.mjs';
const graph = contract.example;
const json = (body, status = 200) => new Response(JSON.stringify(body), { status });

test('HTTP adapter preserves namespace, bearer auth, body and null success', async () => {
  const client = new AgentStartClient({ baseUrl: 'https://internal/api/agent-start/', token: 'secret', fetchImpl: async (url, init) => {
    assert.equal(url, 'https://internal/api/agent-start/workflows/validate');
    assert.equal(init.headers.Authorization, 'Bearer secret');
    assert.deepEqual(JSON.parse(init.body), { graph });
    assert.equal(init.redirect, 'error');
    return json({ code: 'ok' });
  } });
  assert.equal(await client.request('/workflows/validate', { method: 'POST', body: { graph } }), null);
});

test('HTTP and application errors fail with actionable diagnostics and redacted token', async () => {
  const client = new AgentStartClient({ token: 'secret', fetchImpl: async () => json({ code: 'invalid_variable_reference', message: 'Node end references missing; secret', traceId: 't' }) });
  await assert.rejects(client.request('/node-types'), e => e.code === 'invalid_variable_reference' && e.message.includes('Node end') && !e.message.includes('secret') && e.traceId === 't');
  await assert.rejects(new AgentStartClient({ fetchImpl: async () => json({ code: 'denied' }, 403) }).request('/node-types'), { code: 'denied' });
  await assert.rejects(new AgentStartClient({ fetchImpl: async () => new Response('html', { status: 502 }) }).request('/node-types'), { code: 'HTTP_502' });
  await assert.rejects(new AgentStartClient({ fetchImpl: async () => { throw new DOMException('timeout', 'TimeoutError'); } }).request('/node-types'), { code: 'TIMEOUT' });
});

test('stale save validates then refuses overwrite; read draft never creates state', async () => {
  const calls = [];
  const tools = createTools({ request: async (path, options) => {
    calls.push({ path, ...options });
    return path.endsWith('/validate') ? { valid: true } : [{ version: 'draft', graph }];
  } });
  await assert.rejects(invokeTool(tools, 'workflow_save_draft', { appId: 'app', graph, expectedGraphHash: graphHash(null) }), { code: 'draft_conflict' });
  assert.deepEqual(calls.map(c => [c.path, c.method]), [['/workflows/validate', 'POST'], ['/apps/app/workflows', undefined]]);
});

test('failed validation prevents save and execution', async () => {
  let calls = 0;
  const tools = createTools({ request: async path => { calls++; assert.equal(path, '/workflows/validate'); throw new Error('invalid'); } });
  for (const [name, args] of [['workflow_save_draft', { expectedGraphHash: graphHash(graph) }], ['workflow_run', {}]]) {
    await assert.rejects(invokeTool(tools, name, { appId: 'app', graph, ...args }));
  }
  assert.equal(calls, 2);
});

test('save preserves metadata, encodes IDs; graph hash ignores object key order', async () => {
  const calls = [];
  const tools = createTools({ request: async (path, options) => {
    calls.push({ path, ...options });
    if (path.endsWith('/validate')) return { valid: true };
    if (path.endsWith('/workflows')) return [{ version: 'draft', graph }];
    return { graph: options.body.graph };
  } });
  const result = await invokeTool(tools, 'workflow_save_draft', { appId: 'app?x', graph, expectedGraphHash: graphHash(graph) });
  assert.equal(calls[2].path, '/apps/app%3Fx/workflow/draft');
  assert.deepEqual(calls[2].body.graph, graph);
  assert.equal(result.graphHash, graphHash(graph));
  assert.equal(graphHash({ a: 1, b: 2 }), graphHash({ b: 2, a: 1 }));
});

test('models omit credentials; schemas reject unknown arguments and dot traversal', async () => {
  const tools = createTools({ request: async () => [{ id: 'm', enabled: true, encryptedConfig: 'sensitive', apiKey: 'secret' }] });
  assert.deepEqual(await invokeTool(tools, 'workflow_resources', { kind: 'models' }), [{ id: 'm', enabled: true }]);
  await assert.rejects(invokeTool(tools, 'workflow_get_draft', { appId: '..' }), { code: 'invalid_arguments' });
  await assert.rejects(invokeTool(tools, 'workflow_apps', { baseUrl: 'http://evil' }), { code: 'invalid_arguments' });
});

test('create is unpublished; publish verifies hash and validates before side effects', async () => {
  const calls = [];
  const tools = createTools({ request: async (path, options) => {
    calls.push({ path, ...options });
    if (path.endsWith('/workflows')) return [{ version: 'draft', graph }];
    return { id: 'created', ...options?.body };
  } });
  await invokeTool(tools, 'workflow_create_app', { name: '测试' });
  assert.equal(calls[0].body.published, false);
  await assert.rejects(invokeTool(tools, 'workflow_publish', { appId: 'a', expectedGraphHash: graphHash(null) }), { code: 'draft_conflict' });
  assert.equal(calls.some(c => c.path.endsWith('/publish')), false);
  await invokeTool(tools, 'workflow_publish', { appId: 'a', expectedGraphHash: graphHash(graph), markedName: 'v1' });
  assert.deepEqual(calls.slice(-3).map(c => c.path), ['/apps/a/workflows', '/workflows/validate', '/apps/a/workflow/publish']);
});

test('run uses app attribution and real inputs; controls and wait signals forward exact contracts', async () => {
  const calls = [];
  const tools = createTools({ request: async (path, options) => { calls.push({ path, ...options }); return { runId: 'r' }; } });
  await invokeTool(tools, 'workflow_run', { appId: 'a', graph, data: { query: 'test' } });
  assert.deepEqual(calls.map(c => c.path), ['/workflows/validate', '/workflows/run-graph']);
  assert.deepEqual(calls[1].body.data, { query: 'test' });
  assert.equal(calls[1].body.appId, 'a');
  await invokeTool(tools, 'workflow_run_control', { runId: 'r', action: 'pause', reason: 'review' });
  assert.deepEqual(calls.at(-1), { path: '/workflow-runs/r/pause', method: 'POST', body: { reason: 'review' } });
  await invokeTool(tools, 'workflow_signal', { runId: 'r', resumeToken: 'token', eventId: 'e1', payload: { approved: true } });
  assert.deepEqual(calls.at(-1), { path: '/workflow-runs/r/signal', method: 'POST', body: { resumeToken: 'token', eventId: 'e1', payload: { approved: true } } });
});

test('organization tasks use real directory identifiers and omit personal contact fields', async () => {
  const calls = [];
  const tools = createTools({ request: async path => {
    calls.push(path);
    return path.includes('/members') ? { items: [{ id: 'member', displayName: '同事', mobile: 'private' }], total: 1 }
      : [{ id: 'child', name: '采购', confidential: true }];
  } });
  assert.equal(contract.nodeHints.ORG_TASK.data.execution.mode, 'HUMAN_ONLY');
  assert.deepEqual(await invokeTool(tools, 'workflow_resources', { kind: 'members', keyword: 'A&B' }),
    { items: [{ id: 'member', displayName: '同事' }], total: 1 });
  assert.deepEqual(await invokeTool(tools, 'workflow_resources', { kind: 'departments', parentId: 'org' }),
    [{ id: 'child', name: '采购' }]);
  assert.deepEqual(calls, ['/organization/members?keyword=A%26B&page=1&size=30', '/organization/departments?parentId=org']);
});
