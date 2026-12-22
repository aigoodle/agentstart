import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { runnerImport } from 'vite';
const load = name => runnerImport(fileURLToPath(new URL(`../modules/digital-human/src/${name}.ts`, import.meta.url)),
  { configFile: false, envFile: false });
const { module: model } = await load('model');

test('every video voice has a distinct official sample and survives draft and snapshot round trips', () => {
  const { speakers } = model;
  assert.equal(speakers.length, 48);
  for (const field of ['id', 'label', 'sample']) assert.equal(new Set(speakers.map(item => item[field])).size, speakers.length);
  for (const voice of speakers) {
    assert.match(voice.sample, /^https:\/\/help-static-aliyun-doc\.aliyuncs\.com\/file-manage-files\/zh-CN\/\d+\/\w+\/[\w+]+\.wav$/);
    const draft = { ...model.createProject(), speaker: voice.id, voice: 'local-device-voice' };
    const { snapshot } = model.prepareCreation(draft);
    assert.equal(model.restoreProject(JSON.parse(JSON.stringify(snapshot.project))).speaker, voice.id);
    assert.equal(model.freshProject(snapshot.project).speaker, voice.id);
    assert.equal(model.speakerName(voice.id), voice.label);
    assert.ok(!JSON.stringify(snapshot).includes(voice.sample));
  }
});

test('voice search combines names, scenes, dialects and genders without changing model identifiers', () => {
  const find = (text, group = '', gender = '') => model.filterSpeakers(text, group, gender).map(item => item.id);
  assert.deepEqual(find('广东话', '地方方言', '女声'), ['Kiki']);
  assert.deepEqual(find('四川话 男声'), ['Eric']);
  assert.deepEqual(find('新闻', '播报讲解'), ['Neil']);
  assert.deepEqual(find('   eluSiVe   '), []);
  assert.deepEqual(find('eldric  SAGE'), ['Eldric Sage']);
  assert.deepEqual(find('小婉'), ['Seren']);
  assert.equal(find('方言').length, 10);
  assert.equal(find('普通话', '地方方言').length, 0);
});

test('a new chat honors the chosen voice and rejects unknown IDs before submission', async () => {
  const { module: { buildSnapshot } } = await load('conversation-input');
  const start = values => buildSnapshot({ draft: '介绍一下春日的风景。', values }).project.speaker;
  assert.equal(start({}), 'auto');
  assert.equal(start({ speaker: 'ai-sales' }), 'ai-sales');
  assert.equal(start({ speaker: 'Ono Anna' }), 'Ono Anna');
  assert.throws(() => start({ speaker: 'Ono+Anna' }), /音色/);
});

test('AI speech estimates the take length using the same limits as the video plugin', () => {
  const seconds = script => model.generationSeconds({ script, speaker: 'auto' });
  assert.equal(seconds(''), 0);
  assert.equal(seconds('你好'), 3);
  assert.equal(seconds('春'.repeat(58)), 15);
  assert.equal(seconds('春'.repeat(59)), 16);
  const shortModel = model.scriptTakes('春'.repeat(49), 'auto', 12, 4);
  assert.equal(shortModel.join(''), '春'.repeat(49));
  assert.ok(shortModel.every(part => seconds(part) <= 12));
  assert.throws(() => model.restoreProject({ ...model.createProject(), videoModelId:'https://bad.example' }), /模型/);
  for (const { id } of model.aiStyles) {
    const project = model.restoreProject({ ...model.createProject(), speaker: id });
    assert.equal(model.freshProject(project).speaker, id);
    assert.equal(model.speechPace(id), 'AI 自动');
    const script = '放松心情，去看看今天的晚霞吧。'.repeat(12);
    const parts = model.scriptTakes(script, id);
    assert.equal(parts.join(''), script);
    assert.ok(parts.every(part => seconds(part) >= 3 && seconds(part) <= 15));
  }
});

test('video caption timing is monotonic and independent of local preview rate', () => {
  const text = '这是一段比较长的口播文案，我们需要将它分成多个适合阅读的字幕片段。第二句话来了！';
  const captions = model.buildCaptions(text);
  assert.ok(captions.length > 2);
  captions.forEach((caption, index) => {
    assert.ok([...caption.text].length <= 18);
    assert.ok(caption.end > caption.start);
    assert.equal(caption.start, index ? captions[index - 1].end : 0);
  });
  const project = { ...model.createProject(), script: text };
  for (const rate of [.5, 1.5]) {
    const draft = model.restoreProject({ ...project, rate });
    assert.equal(draft.rate, rate);
    assert.equal(model.projectDuration(draft), captions.at(-1).end);
    assert.deepEqual(model.timedCaptions(draft), captions);
    assert.equal(model.exportSrt(draft), model.exportSrt(project));
    assert.equal(model.exportSrt(draft, 10), model.exportSrt(project, 10));
  }
  assert.equal(model.projectDuration({ script: '', rate: 1 }), 0);
  assert.equal(model.srtTime(59.9996), '00:01:00,000');
});

test('SRT export estimates normal speed for the edited script', () => {
  const project = model.createProject();
  project.script = '欢迎来到我们的品牌工作室。一起了解产品背后的故事。';
  const result = model.exportSrt(project);
  assert.match(result, /^1\n00:00:00,000 --> /);
  assert.match(result, /品牌工作室/);
  assert.equal(model.validateProject({ ...project, script: ' ' }), '请先填写口播文案。');
  assert.ok(model.validateProject({ ...project, script: '长'.repeat(2001) }));
});

test('stage directions are optional in old drafts and never become narration or subtitles', () => {
  const legacy = model.createProject();
  delete legacy.direction;
  const project = model.restoreProject(legacy);
  assert.equal(project.direction, '');
  const direction = '面向镜头。\n结尾微笑点头。';
  const { input, snapshot } = model.prepareCreation({ ...project, direction: `  ${direction}  ` });
  assert.equal(snapshot.project.direction, direction);
  assert.equal(input, project.script);
  assert.equal(model.exportSrt(snapshot.project), model.exportSrt(project));
  assert.equal(model.freshProject(snapshot.project).direction, '');
  assert.equal(model.restoreProject({ ...project, direction: '字'.repeat(500) }).direction.length, 500);
  assert.throws(() => model.restoreProject({ ...project, direction: 123 }));
  assert.throws(() => model.prepareCreation({ ...project, direction: '字'.repeat(501) }));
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
  const studio = JSON.parse(await readFile(new URL('../modules/studio/src/home.json', import.meta.url), 'utf8'));
  const human = JSON.parse(await readFile(new URL('../modules/digital-human/src/home.json', import.meta.url), 'utf8'));
  assert.ok(studio.items.every(item => item.category !== 'avatar'));
  assert.ok(studio.categories.every(item => item.id !== 'avatar'));
  assert.ok(human.items.every(item => item.pageId === 'digital-human'));
  assert.ok(human.items.every(item => item.search.preset));
  const index = await readFile(new URL('../modules/digital-human/src/index.tsx', import.meta.url), 'utf8');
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

test('personal portraits use opaque artifact references and do not leak into system templates', () => {
  const project = { ...model.createProject(), actorId: 'custom', portraitId: '2132349318529392641', portraitName: '冬日', speaker: 'Serena' };
  assert.deepEqual(model.prepareCreation(project).snapshot.project, project);
  assert.equal(model.prepareCreation({ ...project, actorId: 'travel' }).snapshot.project.portraitId, undefined);
  assert.throws(() => model.restoreProject({ ...project, portraitId: 'https://host/photo.jpg' }));
  assert.throws(() => model.restoreProject({ ...project, speaker: 'unknown' }));
  const { speaker, ...legacy } = project;
  assert.equal(model.restoreProject(legacy).speaker, 'Cherry');
});

test('choosing one take preserves all script characters and never splits a Unicode pair', () => {
  for (const text of ['大家好！带你看看雪山。\n冬天真美。'.repeat(20), '这是一段长口播'.repeat(200), '旅行🌳'.repeat(100)]) {
    const takes = model.scriptTakes(text);
    assert.ok(takes.length > 1);
    assert.equal(takes.join(''), text);
    for (const script of takes) {
      assert.ok(script.isWellFormed());
      const seconds = model.projectDuration({script});
      assert.ok(seconds >= 3 && seconds <= 15, 'duration ' + seconds);
    }
  }
});

test('video subtitle times scale to the media duration', () => {
  const project = model.createProject();
  const captions = model.timedCaptions(project, 8.75);
  assert.equal(captions[0].start, 0);
  assert.ok(Math.abs(captions.at(-1).end - 8.75) < 1e-8);
  assert.match(model.exportSrt(project, 8.75), /00:00:08,750/);
});
