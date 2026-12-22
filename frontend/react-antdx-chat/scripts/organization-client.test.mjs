import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';

// Exercise the client with actual SSE framing and browser storage. No network or credentials are needed.
const root = fileURLToPath(new URL('../', import.meta.url));
const cache = path.join(root, 'node_modules/.tmp');
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'organization-client-'));
const oldWindow = globalThis.window, oldFetch = globalThis.fetch;
let token = 'session-a';
const timers = new Map();
let timer = 0;
globalThis.window = Object.assign(new EventTarget(), {
  localStorage: { getItem: () => JSON.stringify({ user_id: 'me', token }) },
  setInterval: () => ++timer, clearInterval() {},
  setTimeout(fn, ms) { timers.set(++timer, { fn, ms }); return timer; },
  clearTimeout(id) { timers.delete(id); },
});
after(async () => {
  globalThis.window = oldWindow;
  globalThis.fetch = oldFetch;
  await rm(temp, { recursive: true, force: true });
});
for (const module of ['client/organization', 'client/host-session-storage', 'client/application-stream', 'sdk/id']) {
  const [pkg, name] = module.split('/');
  const source = await readFile(path.join(root, `packages/${pkg}/src/${name}.ts`), 'utf8');
  const js = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText
    .replace("'@agentstart/sdk/id'", "'./id.mjs'")
    .replace("'@agentstart/sdk/task-cards'", "'./task-cards.mjs'")
    .replace(/from '(\.\/[^']+)(?<!\.mjs)'/g, "from '$1.mjs'");
  await writeFile(path.join(temp, name + '.mjs'), js);
}
await writeFile(path.join(temp, 'host-bridge.mjs'), 'export const isHostManaged=false, getHostContext=()=>null, subscribeContext=()=>()=>{};');
await writeFile(path.join(temp, 'task-cards.mjs'), 'export const parseTaskCardEvent=()=>null;');
const { createOrganizationClient } = await import(pathToFileURL(path.join(temp, 'organization.mjs')));
const json = data => Response.json({ code: 'ok', data });
const settle = () => new Promise(resolve => setImmediate(resolve));

test('organization API checks the envelope, escapes IDs and preserves command keys, revisions and result data', async () => {
  const calls = [];
  const client = createOrganizationClient();
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options });
    return json({ id: 'w' });
  };
  const action = { expectedVersion: 6, assignmentRevision: 3, action: 'SUBMIT', result: { text: '提交方案' } };
  await client.decide('A/B', action, 'retry-1');
  assert.match(calls[0].url, /organization\/work-items\/A%2FB\/actions$/);
  assert.equal(calls[0].options.headers.Authorization, token);
  assert.deepEqual(JSON.parse(calls[0].options.body), { ...action, clientRequestId: 'retry-1' });
  await client.send('c', { text: '<human-input />', mentionIds: ['me'] }, 'message-1');
  assert.deepEqual(JSON.parse(calls[1].options.body), { text: '<human-input />', mentionIds: ['me'], clientMessageId: 'message-1' });
  globalThis.fetch = async () => Response.json({ code: 'conflict', message: '版本已更新' });
  await assert.rejects(client.decide('A/B', action, 'retry-1'), /版本已更新/);
});

test('a user switch invalidates completed responses and stale actions before the next network request', async () => {
  const client = createOrganizationClient();
  let requests = 0;
  const deferred = Promise.withResolvers();
  globalThis.fetch = () => { requests++; return deferred.promise; };
  const work = client.work('only-visible-to-a');
  token = 'session-b';
  deferred.resolve(json({ title: 'private' }));
  await assert.rejects(work, { name: 'AbortError' });
  await assert.rejects(client.markRead('c', 3), { name: 'AbortError' });
  assert.equal(requests, 1);
  assert.notEqual(client.sessionKey, createOrganizationClient().sessionKey);
});

test('one authenticated stream is shared, replays from the last cursor and closes with the workspace', async () => {
  const streams = [];
  globalThis.fetch = async (url, options) => {
    if (url.endsWith('/summary')) return json({ unread: 7, pending: 4 });
    streams.push({ url, options });
    return new Response('data: {"cursor":42,"type":"WORK","unread":500}\r\n\r\ndata: {"cursor":40,"type":"MESSAGE"}\n\n',
      { headers: { 'Content-Type': 'text/event-stream' } });
  };
  const client = createOrganizationClient();
  const stop = client.subscribe(() => {});
  const stop2 = client.subscribe(() => {});
  await settle();
  assert.equal(streams.length, 1);
  assert.equal(streams[0].options.headers.Authorization, token);
  assert.equal(client.snapshot().unread, 7);
  assert.equal(client.snapshot().pending, 4);
  assert.equal(client.snapshot().status, 'polling');
  const reconnect = [...timers.values()].find(timer => timer.ms >= 1500);
  assert.ok(reconnect);
  reconnect.fn();
  await settle();
  assert.match(streams[1].url, /events\?after=42$/);
  stop();
  assert.equal(streams[1].options.signal.aborted, false);
  stop2();
  assert.equal(streams[1].options.signal.aborted, true);
});
