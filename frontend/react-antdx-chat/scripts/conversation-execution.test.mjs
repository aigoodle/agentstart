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
const files = ['artifacts', 'task-cards', 'submission', 'operation-history-model', 'operation-history', 'conversations', 'conversation-execution', 'navigation'];
for (const name of files) {
  const source = await readFile(path.join(root, `packages/sdk/src/${name}.ts`), 'utf8');
  const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace(/from '(\.\/[^']+)'/g, "from '$1.mjs'");
  await writeFile(path.join(dir, `${name}.mjs`), output);
}
const stored = new Map();
globalThis.localStorage = { getItem: key => stored.get(key) ?? null, setItem: (key, value) => stored.set(key, value) };
globalThis.window = { addEventListener() {}, location: { search: '' } };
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

test('progress updates the running conversation without adding messages and clears at completion', async () => {
  const one=fixture();const id=execution.submitConversation(one.extension,request());const running=await one.started;
  running.onProgress('视频任务排队中');
  assert.equal(history.getOperation(id).progress,'视频任务排队中');
  assert.equal(history.getOperation(id).events.length,1);
  running.onProgress('视频生成中');assert.equal(history.getOperation(id).progress,'视频生成中');
  one.resolve({text:'完成',snapshot:{},data:{}});await flush();
  assert.equal(history.getOperation(id).progress,undefined);
});

test('only matching conversation events before this turn reach the runtime, including prior media roles', async () => {
  const one = fixture();
  const mediaInputs = [{ artifactId: '456', kind: 'video', name: '采访原片', role: 'source' }];
  const data = { version: 1, businessId: 'studio:creation', parameters: { mediaInputs, creationMode: 'fresh' }, attachments: [] };
  const id = execution.submitConversation(one.extension, { ...request(), data });
  assert.equal((await one.started).history, undefined);
  one.resolve({ text: '第一轮', snapshot: {}, data: { files: [{ artifactId: '789' }] } }); await flush();

  const two = fixture();
  execution.submitConversation(two.extension, { ...request(), input: '剪掉前五秒', existingId: id });
  const { history: prior } = await two.started;
  assert.equal(prior.length, 2);
  assert.deepEqual(prior[0].data.parameters, data.parameters);
  assert.equal(prior[1].blocks[0].data.files[0].artifactId, '789');
  assert.equal(history.getOperation(id).events.length, 3);
  two.resolve({ text: '第二轮', snapshot: {}, data: {} }); await flush();

  const other = fixture();
  other.extension.key = 'studio:alternate';
  const nextId = execution.submitConversation(other.extension, { ...request(), existingId: id });
  assert.notEqual(nextId, id);
  const next = await other.started;
  assert.equal(next.history, undefined);
  assert.equal(next.initial, true);
  other.resolve({ text: '独立会话', snapshot: {}, data: {} }); await flush();
});

test('task events update one assistant turn; abort and late callbacks never affect the next turn', async () => {
  const first = fixture();
  const id = execution.submitConversation(first.extension, request());
  const live = await first.started;
  const event = { event:'task_card', type:'image', title:'图片生成', status:'RUNNING', seq:1, cardId:'card-one' };
  const preview = { mode:'image', prompt:'产品摄影' };
  live.onTaskEvent(event, preview);
  live.onTaskEvent({ event:'task_status', cardId:'card-one', seq:2, status:'RUNNING', stage:'保存中' });
  assert.equal(history.getOperation(id).events.length, 1);
  assert.equal(history.getOperation(id).taskCards[0].stage, '保存中');
  assert.deepEqual(history.getOperation(id).taskPreview, preview);
  execution.cancelConversation(id);
  const second = fixture();
  execution.submitConversation(second.extension, { ...request(), existingId: id });
  const next = await second.started;
  assert.equal(next.history[1].taskCards[0].status,'INTERRUPTED');
  assert.deepEqual(next.history[1].taskPreview, preview);
  assert.equal(history.getOperation(id).taskPreview, undefined);
  live.onTaskEvent({ ...event, cardId:'orphan' });
  first.resolve({text:'过期结果', snapshot:{}, data:{}});
  next.onTaskEvent(event);
  next.onTaskEvent({ event:'task_status', cardId:'card-one', seq:2, status:'FAILED', error:{message:'图片生成失败',retryable:true} });
  second.reject(new Error('Node image_render failed: 请上传清晰的参考图。'));
  await flush();
  const record = history.getOperation(id);
  assert.equal(record.events.length, 4);
  assert.equal(record.events[3].taskCards.length, 1);
  assert.equal(record.events[3].taskCards[0].status,'FAILED');
  assert.equal(record.events[3].taskCards[0].error.retryable,true);
  assert.equal(record.events[3].text, '请上传清晰的参考图。');
  assert.equal(record.events[3].taskCards[0].error.message, record.events[3].text);
  assert.equal(record.taskCards, undefined);
});

test('the editor submission is recorded before execution and never becomes a generation attachment', async () => {
  const one = fixture();
  one.extension.buildSubmission = ({ snapshot, initial }) => ({
    version: 1, businessId: one.extension.key, parameters: { ...snapshot, initial }, attachments: [], tools: [], skills: [],
  });
  const input = request();
  const id = execution.submitConversation(one.extension, input);
  input.snapshot.ratio = '16:9';
  assert.deepEqual(history.getOperation(id).events[0].data.parameters, { ratio: '9:16', initial: true });
  const turn = await one.started;
  assert.equal(turn.data, undefined);
  assert.deepEqual(turn.snapshot, { ratio: '9:16' });
  one.reject(new Error('生成失败'));
  await flush();

  const retry = fixture();
  retry.extension.buildSubmission = one.extension.buildSubmission;
  execution.submitConversation(retry.extension, { ...input, existingId: id, initial: true });
  await retry.started;
  execution.cancelConversation(id);
  const record = JSON.parse(stored.get('agentstart.operations.v1')).find(item => item.id === id);
  assert.deepEqual(record.events.filter(event => event.role === 'user').map(event => event.data.parameters.ratio), ['9:16', '16:9']);
});
