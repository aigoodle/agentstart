import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import ts from 'typescript';
const cache = fileURLToPath(new URL('../node_modules/.tmp/', import.meta.url));
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'oa-tests-'));
let model, demo, service, validation;
try {
  for (const name of ['model', 'demo', 'service', 'validation']) {
    const source = await readFile(new URL(`../modules/oa/src/${name}.ts`, import.meta.url), 'utf8');
    const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText;
    await writeFile(path.join(temp, `${name}.mjs`), output.replace(/from '(\.\/[^']+)'/g, "from '$1.mjs'"));
  }
  model = await import(pathToFileURL(path.join(temp, 'model.mjs')));
  demo = await import(pathToFileURL(path.join(temp, 'demo.mjs')));
  service = await import(pathToFileURL(path.join(temp, 'service.mjs')));
  validation = await import(pathToFileURL(path.join(temp, 'validation.mjs')));
} finally { await rm(temp, { recursive: true, force: true }); }
const now = new Date('2026-12-09T01:00:00Z');
const snapshot = demo.createDemoSnapshot(now);
test('personal lists isolate relations and search across title, initiator, node and identifier', () => {
  assert.equal(model.selectItems(snapshot.items, 'overview').length, 4);
  assert.equal(model.selectItems(snapshot.items, 'applications').length, 4);
  assert.equal(model.selectItems(snapshot.items, 'copied').length, 2);
  assert.equal(model.selectItems(snapshot.items, 'pending', '林晓')[0].id, 'BX-2026-0186');
  assert.equal(model.selectItems(snapshot.items, 'pending', ' bx-2026-0186 ')[0].initiator, '林晓');
  assert.equal(model.selectItems(snapshot.items, 'pending', '', 'expense').length, 1);
  assert.equal(model.selectItems(snapshot.items, 'applications', '不存在').length, 0);
});
test('deadline priorities include overdue, exclude closed and ignore items without a deadline', () => {
  const item = snapshot.items[0];
  assert.equal(model.isDueSoon(item, now), true);
  assert.equal(model.isDueSoon(item, new Date('2026-12-10T01:00:00Z')), true);
  assert.equal(model.isDueSoon({ ...item, status: 'completed' }, now), false);
  assert.equal(model.isDueSoon({ ...item, dueAt: undefined }, now), false);
  assert.equal(model.isDueSoon({ ...item, dueAt: '2026-12-11T16:00:00+08:00' }, now), false);
  assert.equal(model.selectItems(snapshot.items, 'pending')[0].id, item.id);
});
test('snapshot dates use Shanghai date across UTC midnight', () => {
  const boundary = new Date('2026-12-09T17:00:00Z');
  assert.equal(model.shanghaiDay(boundary), '2026-12-10');
  assert.equal(model.shanghaiDay(demo.createDemoSnapshot(boundary).events[0].startAt), '2026-12-10');
});
test('summary uses only current snapshot and returns the user’s expense application', () => {
  const answer = model.summarizeOffice(snapshot, '我的报销到哪一步了？', now);
  assert.equal(answer.items.length, 1);
  assert.equal(answer.items[0].relation, 'applications');
  assert.equal(answer.items[0].node, '财务复核');
  const today = model.summarizeOffice(snapshot, '今天有哪些需要我处理的事？', now);
  assert.equal(today.items.length, 4); assert.equal(today.events.length, 3);
  const before = JSON.stringify(snapshot);
  assert.equal(model.summarizeOffice(snapshot, '帮我全部同意审批', now).items.length, 0);
  assert.equal(JSON.stringify(snapshot), before);
  assert.equal(model.summarizeOffice(snapshot, '你好', now).title, '可以这样查询');
});
test('source URLs reject executable, relative and malformed links', () => {
  for (const url of ['javascript:alert(1)', 'data:text/html,x', '//evil.test', '/local', 'not-a-url']) assert.equal(model.safeSourceUrl(url), undefined);
  assert.equal(model.safeSourceUrl('https://oa.example.test/work?id=1'), 'https://oa.example.test/work?id=1');
});
test('live adapter validates item fields, enums, dates, duplicate ids and event ranges', () => {
  const live = { ...snapshot, mode: 'live' };
  assert.doesNotThrow(() => validation.validateLiveSnapshot(live));
  for (const bad of [snapshot, { ...live, items: [{ ...live.items[0], dueAt: 'bad' }] }, { ...live, items: [{ ...live.items[0], category: 'unknown' }] }, { ...live, items: [live.items[0], live.items[0]] }, { ...live, events: [{ ...live.events[0], endAt: '2020-01-01T00:00:00Z' }] }]) {
    assert.throws(() => validation.validateLiveSnapshot(bad), /格式/);
  }
});
test('HTTP integration stays same-origin, read-only, session-authenticated and abortable', async () => {
  for (const url of ['https://evil.test', '//evil.test', '/\\evil.test', '/\nevil.test']) assert.throws(() => service.createHttpOaService(url), /同源/);
  const original = globalThis.fetch;
  const signal = new AbortController().signal;
  try {
    globalThis.fetch = async (url, options) => {
      assert.equal(url, '/api/oa/me'); assert.equal(options.credentials, 'same-origin');
      assert.equal(options.cache, 'no-store'); assert.equal(options.signal, signal);
      assert.equal(options.method, undefined);
      return new Response(JSON.stringify({ ...snapshot, mode: 'live' }));
    };
    assert.equal((await service.createHttpOaService('/api/oa/me').load(signal)).mode, 'live');
    globalThis.fetch = async () => new Response('', { status: 401 });
    await assert.rejects(service.createHttpOaService('/api/oa/me').load(), /登录已过期/);
    globalThis.fetch = async () => new Response('{}');
    await assert.rejects(service.createHttpOaService('/api/oa/me').load(), /格式/);
  } finally { globalThis.fetch = original; }
});
