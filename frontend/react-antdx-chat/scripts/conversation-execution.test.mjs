import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
const root = fileURLToPath(new URL('../', import.meta.url));
const cache = path.join(root, 'node_modules/.tmp');
await mkdir(cache, { recursive: true });
const dir = await mkdtemp(path.join(cache, 'conversation-execution-'));
const files = ['submission', 'operation-history-model', 'operation-history', 'conversations', 'conversation-execution', 'navigation'];
for (const name of files) {
  const source = await readFile(path.join(root, `packages/sdk/src/${name}.ts`), 'utf8');
  const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace(/from '(\.\/[^']+)'/g, "from '$1.mjs'");
  await writeFile(path.join(dir, `${name}.mjs`), output);
}
const stored = new Map();
globalThis.localStorage = { getItem: key => stored.get(key) ?? null, setItem: (key, value) => stored.set(key, value) };
globalThis.window = { addEventListener() {} };
const execution = await import(pathToFileURL(path.join(dir, 'conversation-execution.mjs')));
const history = await import(pathToFileURL(path.join(dir, 'operation-history.mjs')));
after(async () => { delete globalThis.localStorage; delete globalThis.window; await rm(dir, { recursive: true, force: true }); });
function fixture() {
  let resolve, reject, enter;
  const started = new Promise(done => { enter = done; });
  const result = new Promise((done, fail) => { resolve = done; reject = fail; });
  const extension = { id: 'creation', key: 'studio:creation', moduleId: 'studio', pageIds: ['studio'], load: async () => ({ execute: request => { enter(request); return result; } }) };
  return { extension, resolve, reject, started };
}
const request = () => ({ pageId: 'studio', title: '测试创作', input: '产品摄影', snapshot: { ratio: '9:16' } });
const flush = async () => { await new Promise(done => setImmediate(done)); };
test('execution saves immutable version blocks and continues the same conversation', async () => {
  const one = fixture(); const input = request();
  const id = execution.submitConversation(one.extension, input);
  input.snapshot.ratio = '1:1';
  assert.equal((await one.started).snapshot.ratio, '9:16');
  assert.equal(history.getOperation(id).status, 'running');
  one.resolve({ text: '第一版', snapshot: { ratio: '9:16' }, data: { ratio: '9:16' } }); await flush();
  const two = fixture();
  assert.equal(execution.submitConversation(two.extension, { ...request(), input: '改为方形', existingId: id }), id);
  assert.equal((await two.started).initial, false);
  two.resolve({ text: '第二版', snapshot: { ratio: '1:1' }, data: { ratio: '1:1' } }); await flush();
  const record = history.getOperation(id);
  assert.equal(record.events.length, 4);
  assert.equal(record.events[1].blocks[0].data.ratio, '9:16');
  assert.equal(record.events[3].blocks[0].data.ratio, '1:1');
  assert.equal(record.status, 'completed');
  assert.equal(JSON.parse(stored.get('agentstart.operations.v1')).find(item => item.id === id).events.length, 4);
});
test('a second submission cannot race an in-flight conversation', async () => {
  const fixture1 = fixture(); const id = execution.submitConversation(fixture1.extension, request());
  await fixture1.started;
  assert.throws(() => execution.submitConversation(fixture1.extension, { ...request(), existingId: id }), /仍在执行/);
  execution.cancelConversation(id);
  fixture1.resolve({ text: 'late result', snapshot: {}, data: {} }); await flush();
  assert.equal(history.getOperation(id).status, 'cancelled');
  assert.equal(history.getOperation(id).events.length, 2);
  assert.ok(!history.getOperation(id).events.some(event => event.text === 'late result'));
});
test('failure remains in the conversation and can be retried without losing its input', async () => {
  const one = fixture(); const id = execution.submitConversation(one.extension, request()); await one.started;
  one.reject(new Error('模型服务暂不可用')); await flush();
  assert.equal(history.getOperation(id).status, 'failed');
  assert.equal(history.getOperation(id).events[0].text, '产品摄影');
  assert.equal(history.getOperation(id).events[1].text, '模型服务暂不可用');
  const retry = fixture(); execution.submitConversation(retry.extension, { ...request(), existingId: id }); await retry.started;
  retry.resolve({ text: '重试完成', snapshot: {}, data: {} }); await flush();
  assert.equal(history.getOperation(id).status, 'completed');
  assert.equal(history.getOperation(id).events.length, 4);
});
test('cross-module targets and oversized snapshots fail before executing module code', () => {
  const one = fixture();
  assert.throws(() => execution.submitConversation(one.extension, { ...request(), pageId: 'erp' }), /有效/);
  assert.throws(() => execution.submitConversation(one.extension, { ...request(), snapshot: { bytes: 'x'.repeat(100000) } }), /过大/);
});

test('a failed lazy module load can retry in the same conversation', async () => {
  let loads = 0;
  const extension = { id: 'creation', key: 'studio:creation', moduleId: 'studio', pageIds: ['studio'], load: async () => {
    if (++loads === 1) throw new Error('组件加载失败');
    return { execute: async () => ({ text: '已重试加载', snapshot: {}, data: {} }) };
  } };
  const id = execution.submitConversation(extension, request()); await flush();
  assert.equal(history.getOperation(id).status, 'failed');
  execution.submitConversation(extension, { ...request(), existingId: id }); await flush();
  assert.equal(history.getOperation(id).status, 'completed');
  assert.equal(loads, 2);
});

test('submission metadata is persisted per turn and empty attachments do not silently reuse the previous image', async () => {
  const one = fixture();
  const file = { artifactId: 'a'.repeat(64), filename: 'paste.png', kind: 'image', mimeType: 'image/png', byteSize: 12,
    status: 'READY', url: `/agent-start/artifacts/${'a'.repeat(64)}/content` };
  const input = { ...request(), submission: { version: 1, tags: [{ label: '画幅', value: '9:16', kind: 'parameter' }], images: [file] } };
  const id = execution.submitConversation(one.extension, input);
  const executed = await one.started;
  assert.equal(executed.snapshot.attachments[0].artifactId, file.artifactId);
  assert.equal(history.getOperation(id).events[0].data.display.tags[0].value, '9:16');
  one.resolve({ text: '完成', snapshot: executed.snapshot, data: {} }); await flush();
  const two = fixture();
  execution.submitConversation(two.extension, { ...request(), existingId: id, snapshot: executed.snapshot,
    submission: { version: 1, tags: [{ label: '画幅', value: '1:1', kind: 'parameter' }], images: [] } });
  assert.deepEqual((await two.started).snapshot.attachments, []);
  const record = history.getOperation(id);
  assert.equal(record.events[0].data.attachments.length, 1);
  assert.equal(record.events[2].data.attachments.length, 0);
  two.resolve({ text: '完成', snapshot: {}, data: {} }); await flush();
});
