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
for (const name of ['host-bus-data', 'host-page-context', 'chat-response', 'workflow-wait-hint', 'application-stream']) {
  const source = await readFile(path.join(root, `packages/client/src/${name}.ts`), 'utf8');
  await writeFile(path.join(temp, `${name}.mjs`), compile(source));
}
await writeFile(path.join(temp, 'artifacts.mjs'), compile(await readFile(path.join(root, 'packages/sdk/src/artifacts.ts'), 'utf8')));
await writeFile(path.join(temp, 'task-cards.mjs'), compile(await readFile(path.join(root, 'packages/sdk/src/task-cards.ts'), 'utf8')));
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
    .replace("'@agentstart/sdk/task-cards'", "'./task-cards.mjs'")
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

test('snowflake conversation IDs restore history and continue the same server conversation', async () => {
 const api=await loadProvider();
 const id='2131031895779950594';
 assert.equal(api.isServerConversationId(id),true);
 assert.equal(api.isServerConversationId('1796900000000'),false);
 const provider=api.providerFactory(id,agent);provider.injectGetMessages(()=>[]);
 assert.equal(provider.transformParams({},{}).conversation_id,id);
});

test('one assistant turn retains cards across deltas and transport close without leaking status into chat', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory('new-cards', agent);
  const card = { cardId: 'first', seq: 1, type: 'image', status: 'RUNNING', title: '图片' };
  let message;
  function send(event, payload) {
    message = provider.transformMessage({ originMessage: message, status: 'updating', chunk: { event, data: JSON.stringify(payload) } });
  }
  send('node_progress', { status: 'RUNNING' });
  assert.equal(message.content, '');
  assert.equal(message.progress, '工作流任务处理中…');
  send('task_card', card);
  assert.equal(message.progress, undefined);
  assert.equal(message.content, '');
  assert.equal(message.taskCards[0].status, 'RUNNING');
  send('message', { choices: [{ delta: { content: '第一段' } }] });
  send('message', { event: 'task_status', data: { ...card, seq: 2, status: 'SUCCEEDED' } });
  send('task_status', { ...card, seq: 3, answer: '进度不应写入正文' });
  send('node_progress', { status: 'RUNNING' });
  send('message', { event: 'message', answer: '第二段' });
  send('workflow_finished', { status: 'succeeded' });
  send('message_end', { status: 'succeeded' });
  message = provider.transformMessage({ originMessage: message, status: 'success' });
  assert.equal(message.content, '第一段第二段');
  assert.equal(message.taskCards.length, 1);
  assert.equal(message.taskCards[0].status, 'SUCCEEDED');
  provider.injectGetMessages(() => [message]);
  assert.deepEqual(provider.transformParams({}, {}).messages, [{ role: 'assistant', content: message.content }]);
  const partial = provider.transformMessage({ status: 'updating', chunk: { event: 'task_card', data: JSON.stringify(card) } });
  const interrupted = provider.transformMessage({ originMessage: partial, status: 'success' });
  assert.equal(interrupted.taskCards[0].status, 'INTERRUPTED');
  assert.equal(interrupted.content, '');
});

test('XRequest accepts split multi-line SSE through the same frame parser, and preserves JSON fallback', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory('new-stream', agent);
  provider.injectGetMessages(() => []);
  let message, failure;
  provider.injectRequest({
    onUpdate: chunk => { message = provider.transformMessage({ originMessage: message, chunk, status: 'updating' }); },
    onSuccess: () => { message = provider.transformMessage({ originMessage: message, status: 'success' }); },
    onError: error => { failure = error; },
  });
  const chunks = [
    'event: task_card\r\ndata: {"cardId":"first",\r',
    '\ndata: "type":"image","seq":1,"status":"RUNNING"}\r\n\r\n',
    'event: task_status\r\ndata: {"cardId":"first","seq":2,"status":"SUCCEEDED"}\r\n\r\n',
    'event: message\r\ndata: {"answer":"成片"}\r\n\r\n',
  ];
  globalThis.fetch = async () => new Response(new ReadableStream({
    start(controller) {
      for (const part of chunks) controller.enqueue(new TextEncoder().encode(part));
      controller.close();
    },
  }), { headers: { 'Content-Type': 'text/event-stream' } });
  provider.request.run(provider.transformParams({}, {}));
  await provider.request.asyncHandler;
  assert.equal(failure, undefined);
  assert.equal(message.taskCards[0].status, 'SUCCEEDED');
  assert.equal(message.content, '成片');
  message = undefined;
  globalThis.fetch = async () => Response.json({ choices: [{ message: { content: '普通消息' } }] });
  provider.request.run(provider.transformParams({}, {}));
  await provider.request.asyncHandler;
  assert.equal(failure, undefined);
  assert.equal(message.content, '普通消息');
  assert.equal(message.taskCards, undefined);
});

test('public Chat Completions accepts data-only chunks, usage, [DONE] and streamed errors', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory('public-chat');
  assert.equal(provider.request.baseURL, prefix + '/v1/chat/completions');
  provider.injectGetMessages(() => []);
  let message, failure;
  provider.injectRequest({
    onUpdate: chunk => { message = provider.transformMessage({ originMessage: message, chunk, status: 'updating' }); },
    onSuccess: () => { message = provider.transformMessage({ originMessage: message, status: 'success' }); },
    onError: error => { failure = error; },
  });
  const send = async (frames) => {
    message = undefined;
    globalThis.fetch = async () => new Response(
      frames.map(item => 'data: ' + JSON.stringify(item) + '\n\n').join('') + 'data: [DONE]\n\n',
      { headers: { 'Content-Type': 'text/event-stream' } },
    );
    provider.request.run(provider.transformParams({ messages: [{ role: 'user', content: '你好' }] }, {}));
    await provider.request.asyncHandler;
    assert.equal(failure, undefined);
    return message.content;
  };
  assert.equal(await send([
    { choices: [{ delta: { role: 'assistant' } }], conversation_id: conversationId },
    { choices: [{ delta: { content: '你' } }] },
    { choices: [{ delta: { content: '好' } }] },
    { choices: [{ delta: {}, finish_reason: 'stop' }] },
    { choices: [], usage: { total_tokens: 7 } },
  ]), '你好');
  assert.equal(provider.transformParams({}, {}).conversation_id, conversationId);
  assert.equal(await send([{ error: { message: '服务暂时不可用', type: 'server_error', code: 'upstream_error', param: null } }]),
    '请求失败：服务暂时不可用');
});

test('organization wait events link to the authorized inbox without exposing resume capabilities', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory('org-task', agent);
  const reference = provider.transformMessage({ status: 'updating', chunk: {
    event: 'organization_task',
    data: JSON.stringify({ workItemId: 'item/42', run_id: 'private-run', access_token: 'secret-token' }),
  } });
  const paused = provider.transformMessage({ originMessage: reference, status: 'updating',
    chunk: { event: 'workflow_paused', data: '{}' } });
  assert.match(paused.content, /#\/organization\?view=inbox&workItem=item%2F42/);
  assert.doesNotMatch(paused.content, /private-run|secret-token|human-input/);
});

test('invocation configuration tracks the actual gateway and retry messages override later turns', async () => {
  const api = await loadProvider('?accessMode=debug&appId=app-5&workflowId=draft-1&debugInputsKey=variables');
  const debug = api.chatInvocationTarget(agent);
  assert.equal(debug.endpoint, prefix + '/console/apps/app-5/debug/chat/completions');
  assert.equal(debug.workflowId, 'draft-1');
  const standalone = await loadProvider();
  assert.equal(standalone.chatInvocationTarget(agent).endpoint, prefix + '/internal/apps/by-code/agent/chat/completions');
  const provider = api.providerFactory('new-draft-1', agent);
  provider.injectGetMessages(() => [{ role: 'user', content: 'first' }, { role: 'assistant', content: 'answer' }, { role: 'user', content: 'last' }]);
  const getItem = window.localStorage.getItem;
  window.localStorage.getItem = () => JSON.stringify({ duration: 5, hidden: 0 });
  try {
    const retry = provider.transformParams({ retryMessages: [{ role: 'user', content: 'first' }],
        inputs: { configRevision: 'rev-2', parameters: { duration: 8, videoModel: 'quality', mark: false } } }, {});
    assert.deepEqual(retry.messages, [{ role: 'user', content: 'first' }]);
    assert.deepEqual(retry.data.parameters, { duration: 8, videoModel: 'quality', mark: false });
    assert.equal(retry.data.configRevision, 'rev-2');
    assert.equal(retry.data.duration, undefined);
    assert.equal(retry.data.hidden, 0);
    assert.equal(retry.model, 'spring-agent');
  } finally { window.localStorage.getItem = getItem; }
});

test('file generation progress is transient and a compact final reference survives history replay', async () => {
  const api = await loadProvider();
  const provider = api.providerFactory(conversationId, agent);
  let current = { role: 'assistant', content: '已完成分析。' };
  const send = (event, data) => current = provider.transformMessage({
    originMessage: current, chunk: { event, data: JSON.stringify(data) }, status: 'updating',
  });
  const refId = '66b0c2e1-039a-4ee3-9719-feaf4fb6eb1a';
  const content = `<agent-file data-ref-id="${refId}" title="分析结果.html"></agent-file>`;
  assert.equal(send('artifact_progress', { status: 'generating' }).generatingFile, true);
  assert.equal(send('node_finished', {}).generatingFile, true);
  assert.equal(send('message', { answer: content }).content, '已完成分析。' + content);
  assert.equal(send('message', { event: 'artifact_progress', data: { status: 'finished' } }).generatingFile, undefined);
  const attachments = [{ refId, purpose: 'edit' }];
  globalThis.fetch = async () => Response.json({ code: 'ok', data: [
    { role: 'ASSISTANT', content: current.content },
    { role: 'USER', content: '改一下标题', data: { version: 1, businessId: 'agent', attachments }}
  ] });
  const history = await api.loadChatHistory(conversationId, agent);
  assert.deepEqual(history[0].message, { role: 'assistant', content: current.content, data: undefined });
  assert.deepEqual(history[1].message.data.attachments, attachments);
  api.clearProvider(conversationId, agent);
});
