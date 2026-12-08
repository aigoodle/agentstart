import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';
import { loadRuntimeModels } from './test-runtime.mjs';
const [model] = await loadRuntimeModels(['src/modules/digital-human/model.ts']);

test('caption timing is monotonic, bounded per segment and changes with speech rate', () => {
  const text = '这是一段比较长的口播文案，我们需要将它分成多个适合阅读的字幕片段。第二句话来了！';
  const captions = model.buildCaptions(text);
  assert.ok(captions.length > 2);
  captions.forEach((caption, index) => {
    assert.ok([...caption.text].length <= 18);
    assert.ok(caption.end > caption.start);
    assert.equal(caption.start, index ? captions[index - 1].end : 0);
  });
  assert.ok(model.buildCaptions(text, 1.5).at(-1).end < captions.at(-1).end);
  assert.equal(model.projectDuration({ script: '', rate: 1 }), 0);
  assert.equal(model.srtTime(59.9996), '00:01:00,000');
});

test('SRT export uses actual edited script and speaker rate without claiming rendered video', () => {
  const project = model.createProject();
  project.script = '欢迎来到我们的品牌工作室。一起了解产品背后的故事。';
  const result = model.exportSrt(project);
  assert.match(result, /^1\n00:00:00,000 --> /);
  assert.match(result, /品牌工作室/);
  assert.equal(model.validateProject({ ...project, script: ' ' }), '请先填写口播文案。');
  assert.ok(model.validateProject({ ...project, script: '长'.repeat(2001) }));
});

test('draft restoration rejects unsafe sources, unknown versions and invalid numeric settings', () => {
  const project = model.createProject();
  assert.deepEqual(model.restoreProject(JSON.parse(JSON.stringify(project))), project);
  assert.throws(() => model.restoreProject({ ...project, version: 2 }));
  assert.throws(() => model.restoreProject({ ...project, rate: NaN }));
  assert.throws(() => model.restoreProject({ ...project, actorScale: 999 }));
  assert.throws(() => model.restoreProject({ ...project, actorId: 'custom', customPhoto: null }));
  assert.throws(() => model.restoreProject({ ...project, customPhoto: 'javascript:alert(1)' }));
  assert.throws(() => model.restoreProject({ ...project, subtitle: { ...project.subtitle, color: 'url(evil)' } }));
});

test('undo and redo restore edits, new edits invalidate redo, and history is bounded', () => {
  let history = { past: [], present: model.createProject(), future: [] };
  history = model.editProject(history, { ...history.present, title: '修改后的作品' });
  assert.equal(model.undoProject(history).present.title, '我的数字人作品');
  assert.equal(model.redoProject(model.undoProject(history)).present.title, '修改后的作品');
  assert.equal(model.editProject(model.undoProject(history), { ...history.present, title: '另一版本' }).future.length, 0);
  for (let i = 0; i < 55; i++) history = model.editProject(history, { ...history.present, title: String(i) });
  assert.equal(history.past.length, 40);
});

test('digital human registrations and assets have no studio dependency', async () => {
  const studio = JSON.parse(await readFile(new URL('../src/modules/studio/home.json', import.meta.url), 'utf8'));
  const human = JSON.parse(await readFile(new URL('../src/modules/digital-human/home.json', import.meta.url), 'utf8'));
  assert.ok(studio.items.every(item => item.category !== 'avatar'));
  assert.ok(studio.categories.every(item => item.id !== 'avatar'));
  assert.ok(human.items.every(item => item.pageId === 'digital-human'));
  assert.ok(human.items.every(item => item.search.preset));
  const index = await readFile(new URL('../src/modules/digital-human/index.tsx', import.meta.url), 'utf8');
  assert.ok(!index.includes('../studio'));
});


test('creation validates input, retains edited settings and excludes unused local photos', () => {
  const project = { ...model.createProject(), title: '  新品发布  ', script: '  欢迎了解我们的新品。  ', ratio: '16:9', actorScale: 120, customPhoto: 'data:image/png;base64,AAAA' };
  const request = model.prepareCreation(project);
  assert.equal(request.title, '新品发布 · 数字人创作');
  assert.equal(request.input, '欢迎了解我们的新品。');
  assert.equal(request.snapshot.project.customPhoto, null);
  assert.equal(request.snapshot.project.ratio, '16:9');
  assert.equal(request.snapshot.project.actorScale, 120);
  assert.equal(project.customPhoto, 'data:image/png;base64,AAAA');
  assert.throws(() => model.prepareCreation({ ...project, title: ' ' }), /作品名称/);
  assert.throws(() => model.prepareCreation({ ...project, script: ' ' }), /口播文案/);
  assert.throws(() => model.prepareCreation({ ...project, actorId: 'custom' }), /素材存储/);
});
