import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';

// Exercise the actual provider and XRequest SSE pipeline; only host state and HTTP are replaced.
const root = fileURLToPath(new URL('../', import.meta.url));
await mkdir(path.join(root, 'node_modules/.tmp'), { recursive: true });
const temp = await mkdtemp(path.join(root, 'node_modules/.tmp/agent-chat-'));
const originalFetch = globalThis.fetch;
const originalWindow = globalThis.window;
globalThis.window = { location: { search: '' }, localStorage: { getItem: () => null }, setTimeout, clearTimeout };
globalThis.__agentChatTestHost = { headers: { Authorization: 'Bearer initial' }, notifications: [] };
for (const name of ['host-bus-data', 'host-page-context', 'chat-response', 'workflow-wait-hint']) {
  const source = await readFile(path.join(root, `packages/client/src/${name}.ts`), 'utf8');
  await writeFile(path.join(temp, `${name}.mjs`), compile(source));
}
await writeFile(path.join(temp, 'submission.mjs'), compile(await readFile(path.join(root, 'packages/sdk/src/submission.ts'), 'utf8')));
await writeFile(path.join(temp, 'host-session-storage.mjs'), `
export const getHostAuthHeaders = () => globalThis.__agentChatTestHost.headers;
export const readHostSession = () => ({user_id:'test-user', platform:'workbench'});
`);
await writeFile(path.join(temp, 'host-bridge.mjs'), `
export const isHostManaged = true;
export const getHostContext = () => ({route:{path:'/chat'}});
export const notifyHost = (...args) => globalThis.__agentChatTestHost.notifications.push(args);
`);
function compile(source) {
  return ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText
    .replace("'@agentstart/sdk/submission'", "'./submission.mjs'")
    .replace(/from '(\.\/[^']+)(?<!\.mjs)'/g, "from '$1.mjs'");
}
let moduleIndex = 0;
async function loadProvider(search = '', env = {}) {
  window.location.search = search;
  const source = (await readFile(path.join(root, 'packages/client/src/provider.ts'), 'utf8'))
    .replaceAll('import.meta.env', `(${JSON.stringify(env)})`);
  const target = path.join(temp, `provider-${moduleIndex++}.mjs`);
  await writeFile(target, compile(source));
  return import(pathToFileURL(target));
}
after(async () => {
  globalThis.fetch = originalFetch;
  globalThis.window = originalWindow;
  delete globalThis.__agentChatTestHost;
  await rm(temp, { recursive: true, force: true });
});
const agent = { defaultAppCode: 'agent' };
const conversationId = 'b5bc667e-b17f-4ce3-bf05-f0f83f90ae82';
const prefix = '/chatapi/agent-start';

test('workbench Agent sends authenticated SSE to agent, retains inputs and reuses the returned conversation', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory('new-workbench', agent);
  provider.injectGetMessages(() => []);
  const calls = [];
  const created = [];
  const otherCreated = [];
  const off = api.onChatConversationCreated(event => created.push(event), agent);
  const offOther = api.onChatConversationCreated(event => otherCreated.push(event));
  const html = '<agent-image src="/agent-start/artifacts/' + 'a'.repeat(64) + '/content" alt="猫咪"></agent-image>';
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options, body: JSON.parse(options.body) });
    const events = [
      { event: 'workflow_started', conversation_id: conversationId },
      { event: 'message', answer: html },
      { event: 'chat_finished', conversation_id: conversationId },
    ];
    return new Response(events.map(event => `data: ${JSON.stringify(event)}\n\n`).join(''), { headers: { 'Content-Type': 'text/event-stream' } });
  };
  let message = { role: 'assistant', content: '' };
  let failure;
  provider.injectRequest({
    onUpdate: chunk => { message = provider.transformMessage({ originMessage: message, chunk, status: 'updating' }); },
    onSuccess: () => { message = provider.transformMessage({ originMessage: message, status: 'success' }); },
    onError: error => { failure = error; },
  });
  const data = { parameters: { style: '写实' }, skills: [{ id: 'image', label: '图片' }], attachments: [] };
  globalThis.__agentChatTestHost.headers = { Authorization: 'Bearer refreshed' };
  provider.request.run(provider.transformParams({ messages: [{ role: 'user', content: '生成一只猫咪' }], inputs: data }, {}));
  await provider.request.asyncHandler;
  assert.equal(failure, undefined);
  assert.equal(calls[0].url, `${prefix}/internal/apps/by-code/agent/chat/completions`);
  assert.equal(new Headers(calls[0].options.headers).get('Authorization'), 'Bearer refreshed');
  assert.equal(calls[0].body.stream, true);
  assert.deepEqual(calls[0].body.messages, [{ role: 'user', content: '生成一只猫咪' }]);
  assert.deepEqual(calls[0].body.data.parameters, data.parameters);
  assert.deepEqual(calls[0].body.data.skills, data.skills);
  assert.equal(calls[0].body.data.user_id, 'test-user');
  assert.equal(calls[0].body.conversation_id, '');
  assert.equal(message.content, html);
  assert.equal(created.length, 1);
  assert.equal(otherCreated.length, 0);
  assert.equal(created[0].conversationId, conversationId);
  assert.equal(provider.transformParams({ messages: [{ role: 'user', content: '再改为卡通' }] }, {}).conversation_id, conversationId);
  assert.equal(api.providerFactory('new-workbench', agent), provider);
  assert.notEqual(api.providerFactory('new-workbench'), provider);
  assert.notEqual(api.getChatSessionKey(conversationId, agent), api.getChatSessionKey(conversationId));
  assert.equal(api.providerFactory('new-workbench').request.baseURL, `${prefix}/v1/chat/completions`);
  api.clearProvider('new-workbench', agent);
  assert.notEqual(api.providerFactory('new-workbench', agent), provider);
  off(); offOther();
});

test('tool approvals are delivered to the originating application and conversation', async () => {
  const api = await loadProvider();
  const received = [];
  const other = [];
  const off = api.onAgentApprovalRequired(event => received.push(event), agent);
  const offOther = api.onAgentApprovalRequired(event => other.push(event));
  api.providerFactory('new-approval', agent).transformMessage({
    chunk: { data: JSON.stringify({ event: 'agent_approval_required', conversation_id: conversationId,
      data: { run_id: 'run-1', approval: { approvalId: 'call-1', toolName: 'publish', toolInput: '{}' } } }) },
    status: 'updating',
  });
  assert.equal(received.length, 1);
  assert.equal(received[0].conversationKey, 'new-approval');
  assert.equal(received[0].conversationId, conversationId);
  assert.equal(other.length, 0);
  off(); offOther();
});

test('agent application scope is retained across list, title, history restore and delete', async () => {
  const api = await loadProvider();
  const calls = [];
  const signal = new AbortController().signal;
  globalThis.fetch = async (url, options) => {
    calls.push({ url, ...options, body: options.body ? JSON.parse(options.body) : undefined });
    const data = options.method === 'DELETE' ? null : url.endsWith('/messages')
      ? [{ role: 'SYSTEM', content: 'hidden' }, { role: 'USER', content: '上一条提问' }, { role: 'ASSISTANT', content: '上一条回复' }]
      : [{ conversationId, name: '图片创作', updatedAt: '2026-12-09T00:00:00Z' }];
    return Response.json({ code: 'ok', data });
  };
  assert.equal((await api.listChatConversations({ ...agent, signal }))[0].conversationId, conversationId);
  assert.equal(await api.getChatConversationName(conversationId, { ...agent, signal }), '图片创作');
  const history = await api.loadChatHistory(conversationId, { ...agent, signal, limit: 20 });
  assert.deepEqual(history.map(item => [item.message.role, item.message.content]), [['user', '上一条提问'], ['assistant', '上一条回复']]);
  const restored = api.providerFactory(conversationId, agent);
  restored.injectGetMessages(() => []);
  assert.equal(restored.transformParams({}, {}).conversation_id, conversationId);
  await api.deleteChatConversation(conversationId, { ...agent, signal });
  assert.deepEqual(calls.map(call => call.url), [
    `${prefix}/internal/apps/by-code/agent/conversations`,
    `${prefix}/internal/apps/by-code/agent/conversations`,
    `${prefix}/internal/apps/by-code/agent/conversations/${conversationId}/messages`,
    `${prefix}/internal/apps/by-code/agent/conversations/${conversationId}`,
  ]);
  assert.deepEqual(calls.map(call => call.method), ['POST', 'POST', 'POST', 'DELETE']);
  assert.deepEqual(calls[0].body, { limit: 50 });
  assert.deepEqual(calls[2].body, { limit: 20 });
  assert.ok(calls.every(call => call.signal === signal && call.headers.Authorization === 'Bearer refreshed'));
  assert.equal(await api.loadChatHistory('new-local', agent), null);
  assert.equal(calls.length, 4);
});

test('explicit host applications, debug drafts and environment defaults take priority over workbench agent', async () => {
  for (const { search, env, endpoint } of [
    { search: '?appId=host-app&appCode=ignored', endpoint: '/internal/apps/host-app/chat/completions' },
    { search: '?appId=host-app&accessMode=debug&workflowId=draft-v2', endpoint: '/console/apps/host-app/debug/chat/completions' },
    { search: '?appCode=custom%20agent', env: { VITE_AGENT_APP_CODE: 'ignored' }, endpoint: '/internal/apps/by-code/custom%20agent/chat/completions' },
    { search: '', env: { VITE_AGENT_APP_CODE: 'environment-agent' }, endpoint: '/internal/apps/by-code/environment-agent/chat/completions' },
  ]) {
    const api = await loadProvider(search, env);
    const provider = api.providerFactory('new-explicit', agent);
    assert.equal(provider.request.baseURL, prefix + endpoint);
    if (search.includes('workflowId')) {
      provider.injectGetMessages(() => []);
      assert.equal(provider.request.options.headers['X-Workflow-Id'], 'draft-v2');
      assert.equal(provider.transformParams({}, {}).workflow_id, 'draft-v2');
    }
  }
});

test('embedded appId conversation APIs keep their existing routes and payloads', async () => {
  const api = await loadProvider('?appId=host-app');
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ url, body: options.body && JSON.parse(options.body) });
    return Response.json({ code: 'ok', data: [] });
  };
  await api.listChatConversations(agent);
  await api.loadChatHistory(conversationId, agent);
  await api.deleteChatConversation(conversationId, agent);
  assert.deepEqual(calls, [
    { url: `${prefix}/conversations`, body: { appId: 'host-app', limit: 50 } },
    { url: `${prefix}/conversations/messages`, body: { appId: 'host-app', conversationId, limit: 100 } },
    { url: `${prefix}/apps/host-app/conversations/${conversationId}`, body: undefined },
  ]);
});

test('the isolated writing capability retains its own routing after workbench Agent is initialized', async () => {
  const api = await loadProvider();
  api.providerFactory('new-agent-before-writing', agent);
  let call;
  globalThis.fetch = async (url, options) => {
    call = { url, body: JSON.parse(options.body) };
    return Response.json({ choices: [{ message: { content: '写作结果' } }] });
  };
  assert.equal(await api.generateWorkspaceText({ prompt: '撰写大纲', signal: new AbortController().signal }), '写作结果');
  assert.equal(call.url, `${prefix}/v1/chat/completions`);
  assert.equal(call.body.stream, false);
  assert.equal(call.body.data.workspace_capability, 'structured-screenwriting');
});
