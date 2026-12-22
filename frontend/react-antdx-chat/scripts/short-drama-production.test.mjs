import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';
import ts from 'typescript';

const load = async (name, imports = {}) => {
    let source = await readFile(new URL('../modules/short-drama/src/' + name + '.ts', import.meta.url), 'utf8');
    source = ts.transpileModule(source, {
        compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
    }).outputText;
    for (const [key, value] of Object.entries(imports)) source = source.replaceAll("'" + key + "'", "'" + value + "'");
    return 'data:text/javascript;base64,' + Buffer.from(source).toString('base64');
};
const modelUrl = await load('model');
const { createProject, restoreProject, episodeDuration } = await import(modelUrl);
const {
    splitLines,
    proposeBoard,
    boardPrompt,
    timeline,
    compositionIssue,
    clock,
    stillSizeFor,
    sizeFor,
    stillPromptLimit,
} = await import(await load('production', { './model': modelUrl }));
const row = {
    id: 'untrusted',
    media: { artifactId: '1', kind: 'image' },
    image: 'https://example.invalid/frame.png',
    title: '林夏的工作台',
    scene: '旧物修复店',
    characters: ['林夏', '姐姐', '林夏'],
    action: '林夏开灯',
    duration: 7,
    dialogue: '姐姐？',
    sound: '钟声',
    camera: '推进',
    framing: '近景',
};

test('board proposal reuses assets and ignores generated IDs, URLs and media', () => {
    const p = createProject(true),
        e = p.episodes[0];
    p.characters[0].image = 'data:image/png;base64,AAAA';
    assert.doesNotMatch(boardPrompt(p, e), /base64|artifactId|sample/);
    const next = proposeBoard(p, e, { shots: [row, { ...row, scene: '车站' }] });
    assert.equal(episodeDuration(e), 24);
    assert.equal(episodeDuration(next.episodes[0]), 14);
    assert.equal(next.characters.length, 3);
    assert.equal(next.scenes.length, 2);
    const shot = next.episodes[0].shots[0];
    assert.equal(shot.sceneId, p.scenes[0].id);
    assert.deepEqual(shot.characterIds, [p.characters[0].id, next.characters[2].id]);
    assert.notEqual(shot.id, row.id);
    assert.equal(shot.media, undefined);
    assert.equal(shot.image, '');
    assert.equal(shot.status, 'draft');
    assert.deepEqual(restoreProject(next), next);
});
test('invalid or excessive proposals do not alter existing shots', () => {
    const p = createProject(true),
        before = structuredClone(p);
    for (const shots of [
        [],
        [null],
        [{ ...row, duration: 0.5 }],
        [{ ...row, dialogue: '剧'.repeat(121) }],
        [{ ...row, characters: {} }],
        Array(18).fill(row),
        Array(25).fill({ ...row, duration: 2 }),
    ]) {
        assert.throws(() => proposeBoard(p, p.episodes[0], { shots }));
    }
    assert.deepEqual(p, before);
});
test('composition keeps the current order, approved media IDs only and subtitle choices', () => {
    const p = createProject(true),
        e = p.episodes[0];
    assert.equal(compositionIssue(e, true), '');
    assert.throws(() => timeline(p, e, true, false), /保存/);
    e.shots.forEach((s, i) => {
        s.media = { artifactId: String(100 + i), kind: i === 1 ? 'video' : 'image' };
    });
    e.shots.reverse();
    const edit = timeline(p, e, true, false);
    assert.equal(edit.ratio, '9:16');
    assert.deepEqual(edit.clips[0], { artifactId: '102', duration: 10, subtitle: '陈默：别相信明天的你。' });
    assert.deepEqual(
        edit.clips.map((c) => c.duration),
        [10, 8, 6],
    );
    assert.equal(timeline(p, e, false, true).clips[0].subtitle, '');
    assert.equal(timeline(p, e, false, true).muted, true);
    assert.equal(clock(120), '02:00');
    assert.doesNotMatch(JSON.stringify(edit), /url|image|sample|characters|action|base64/);
});
test('new cloud references round-trip, legacy drafts work and unsafe references cannot be imported', () => {
    const p = createProject(true),
        e = p.episodes[0];
    e.shots.forEach((s) => {
        delete s.sample;
    });
    assert.deepEqual(restoreProject(p), p);
    assert.match(compositionIssue(e, true), /缺少/);
    e.shots[0].media = { artifactId: '123', kind: 'image' };
    e.muted = true;
    e.subtitles = false;
    e.renders = [{ artifactId: '456', ratio: '1:1', duration: 10, createdAt: Date.now() }];
    assert.deepEqual(restoreProject(p), p);
    e.shots[0].media.url = 'https://bad.invalid/?signed=yes';
    assert.equal(restoreProject(p).episodes[0].shots[0].media.url, undefined);
    e.shots[0].media.artifactId = '../secret';
    assert.throws(() => restoreProject(p), /编号/);
    e.shots[0].media.artifactId = '123';
    e.renders[0].artifactId = 'javascript:alert(1)';
    assert.throws(() => restoreProject(p), /编号/);
});
test('rejects too many shots, fractional or excessive durations, and excessive subtitles before submitting', () => {
    const e = createProject(true).episodes[0];
    e.shots[0].dialogue = '一'.repeat(121);
    assert.match(compositionIssue(e, true), /字幕/);
    assert.equal(compositionIssue(e, false), '');
    e.shots[0].duration = 2.5;
    assert.match(compositionIssue(e, false), /整数/);
    e.shots[0].duration = 120;
    assert.match(compositionIssue(e, false), /120/);
    e.shots = Array(25).fill({ ...e.shots[0], duration: 1 });
    assert.match(compositionIssue(e, false), /24/);
});
test('local still sizes respect the Omni gateway and remain independent of MP4 dimensions', async () => {
    const graph = JSON.parse(await readFile(new URL('../../../docs/short-drama-workflow.json', import.meta.url)));
    const inputs = graph.nodes.find((n) => n.id === 'frame').data.inputs;
    assert.equal(inputs.model.providerName, 'vllm');
    assert.equal(inputs.model.modelName, 'z-image-turbo');
    assert.equal(inputs.size, '{{#start.size#}}');
    assert.ok(inputs.prompt.replace('{{#start.query#}}', '字'.repeat(stillPromptLimit)).length <= 4000);
    assert.deepEqual(stillSizeFor, { '9:16': '512x768', '16:9': '768x512', '1:1': '512x512' });
    assert.deepEqual(sizeFor, { '9:16': '720x1280', '16:9': '1280x720', '1:1': '720x720' });
});
test('short drama graph sends timeline straight to the composer without a model', async () => {
    const graph = JSON.parse(await readFile(new URL('../../../docs/short-drama-workflow.json', import.meta.url)));
    const branch = graph.edges.find((edge) => edge.sourceHandle === 'compose');
    const action = graph.nodes.find((n) => n.id === branch.target);
    assert.equal(action.type, 'CONNECTOR');
    assert.equal(action.data.connectorId, 'media.compose');
    assert.deepEqual(action.data.inputs, { mode: 'TIMELINE', timeline: '{{#start.timeline#}}' });
    assert.equal(graph.edges.filter((edge) => edge.source === action.id).length, 1);
    assert.equal(graph.nodes.filter((n) => n.data.connectorId === 'media.video').length, 0);
});
test('local splitting consumes no scene time, preserves dialogue and rounds to an exact length', () => {
    const p = createProject(true),
        e = p.episodes[0];
    e.script = '【旧物修复店 / 夜】\n林夏拿起信。\n\n林夏：姐姐？\n【巷口】\n旁白：夜深了。';
    e.targetSeconds = 11;
    const result = splitLines(p, e);
    const shots = result.episodes[0].shots;
    assert.deepEqual(
        shots.map((s) => s.duration),
        [4, 4, 3],
    );
    assert.equal(shots[0].sceneId, p.scenes[0].id);
    assert.equal(shots[1].dialogue, '林夏：姐姐？');
    assert.deepEqual(shots[1].characterIds, [p.characters[0].id]);
    assert.equal(result.scenes.length, 2);
    assert.equal(shots[2].sceneId, result.scenes[1].id);
    assert.deepEqual(shots[2].characterIds, []);
    assert.throws(() => splitLines(p, { ...e, script: '【旧物修复店】' }));
    assert.throws(() => splitLines(p, { ...e, script: '停顿。\n'.repeat(25) }));
});

test('gateway rejects mismatched or unarchived results and never retries failed requests', async () => {
    const stub = (code) => 'data:text/javascript;base64,' + Buffer.from(code).toString('base64');
    const sdk = await readFile(new URL('../packages/sdk/src/artifacts.ts', import.meta.url), 'utf8');
    const adapter = await import(
        await load('workflow', {
            '@agentstart/client/application-chat': stub(
                'export const invokeApplication = request => globalThis.dramaRequest(request);',
            ),
            '@agentstart/client/host-session-storage': stub('export const getHostAuthHeaders = () => ({});'),
            '@agentstart/sdk/artifacts': stub(
                ts.transpileModule(sdk, {
                    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
                }).outputText,
            ),
        })
    );
    const requests = [];
    let file = { artifactId: '888', kind: 'video', url: '/agent-start/artifacts/888/content' };
    globalThis.dramaRequest = async (request) => {
        requests.push(request);
        if (file === null) throw Error('lost connection');
        return { outputs: { answer: { files: [file] } } };
    };
    try {
        await assert.rejects(adapter.writeDrama('BOARD', '字'.repeat(3801), new AbortController().signal), /按行拆镜/);
        assert.equal(requests.length, 0);
        const produce = () =>
            adapter.produce('COMPOSE', '合成本集', { timeline: { clips: [] } }, new AbortController().signal, () => {});
        assert.deepEqual(await produce(), { artifactId: '888', kind: 'video' });
        assert.equal(requests[0].data.parameters.operation, 'COMPOSE');
        assert.equal(requests[0].data.businessId, 'short-drama');
        assert.equal(requests[0].appCode, 'short-drama');
        file = { ...file, kind: 'image' };
        await assert.rejects(produce, /归档/);
        file = { ...file, kind: 'video', status: 'PENDING' };
        await assert.rejects(produce, /归档/);
        file = null;
        await assert.rejects(produce, /lost connection/);
        assert.equal(requests.length, 4);
    } finally {
        delete globalThis.dramaRequest;
    }
});
