import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import ts from 'typescript';
const cache = fileURLToPath(new URL('../node_modules/.tmp/', import.meta.url));
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(cache + 'drama-generation-');
for (const name of ['model', 'generation']) {
    const source = await readFile(new URL(`../modules/short-drama/src/${name}.ts`, import.meta.url), 'utf8');
    await writeFile(
        `${temp}/${name}.mjs`,
        ts
            .transpileModule(source, {
                compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
            })
            .outputText.replaceAll("'./model'", "'./model.mjs'"),
    );
}
const m = await import(pathToFileURL(`${temp}/model.mjs`));
const g = await import(pathToFileURL(`${temp}/generation.mjs`));
await rm(temp, { recursive: true, force: true });
const brief = { prompt: '失踪姐姐的来信', count: 100, seconds: 90, mode: 'create' };
const plan = {
    logline: '故事',
    synopsis: '全剧总纲',
    ending: '找回姐姐',
    continuity: '所有伏笔在100集回收',
    arcs: Array.from({ length: 10 }, (_, i) => ({
        start: i * 10 + 1,
        end: i * 10 + 10,
        title: `阶段${i}`,
        goal: '推进因果',
        reveal: '回收伏笔',
    })),
};
const drafts = (start, n) =>
    Array.from({ length: n }, (_, i) => ({
        number: start + i,
        title: `第${start + i}集`,
        hook: '钩子',
        conflict: '冲突',
        twist: '反转',
        cliffhanger: '悬念',
        script: '【店内/夜】林夏展开来信。林夏：我要找到姐姐。',
    }));
test('100-episode plan must cover the whole sequence without overlaps or gaps', () => {
    assert.deepEqual(g.readPlan(plan, 100), plan);
    assert.throws(() => g.readPlan({ ...plan, arcs: plan.arcs.slice(0, 9) }, 100));
    assert.throws(() => g.readPlan({ ...plan, arcs: [{ ...plan.arcs[0], start: 2 }, ...plan.arcs.slice(1)] }, 100));
    assert.throws(() => g.readPlan({ ...plan, ending: '' }, 100));
});
test('local generation bounds long series context and includes the current arc and preceding cliffhanger', () => {
    const p = m.createProject(true);
    const improve = { ...brief, mode: 'improve' };
    p.episodes = Array.from({ length: 100 }, (_, i) => ({
        ...p.episodes[0],
        title: '原剧' + (i + 1),
        script: '台词'.repeat(2000),
    }));
    assert.equal(g.batchSize(brief), 2);
    assert.equal(g.batchSize({ ...brief, seconds: 150 }), 1);
    const prior = drafts(1, 98).map((d) => ({ ...d, cliffhanger: '悬念' + d.number + '线索'.repeat(90) }));
    const prompt = g.batchPrompt(p, improve, plan, prior, 99, 2);
    assert.ok(g.planPrompt(p, improve).length <= 3800);
    assert.ok(prompt.length <= 3800);
    assert.match(prompt, /原剧99/);
    assert.match(prompt, /悬念98/);
    assert.match(prompt, /阶段9/);
    assert.doesNotMatch(prompt, /阶段0|悬念95|原剧98/);
    const middle = g.batchPrompt(p, brief, plan, [], 10, 2);
    assert.match(middle, /阶段0/);
    assert.match(middle, /阶段1/);
    assert.match(middle, /本批尚未到结局/);
});
test('batch results reject truncation, wrong order, missing scripts and repeated titles', () => {
    assert.equal(g.readDrafts({ episodes: drafts(96, 5) }, 96, 5).length, 5);
    assert.throws(() => g.readDrafts({ episodes: drafts(96, 4) }, 96, 5));
    assert.throws(() => g.readDrafts({ episodes: drafts(95, 5) }, 96, 5));
    assert.throws(() => g.readDrafts({ episodes: [{ ...drafts(1, 1)[0], script: '' }] }, 1, 1));
    assert.throws(() => g.readDrafts({ episodes: [...drafts(1, 1), { ...drafts(2, 1)[0], title: '第1集' }] }, 1, 2));
    assert.throws(() => g.readJson('not json'));
    assert.deepEqual(g.readJson('```json\n{"episodes":[]}\n```'), { episodes: [] });
});
test('adoption is atomic, exactly 100 episodes, and refuses concurrent edits', () => {
    const p = m.createProject(true),
        baseline = g.episodesFingerprint(p.episodes);
    const next = g.adoptDrafts(p, drafts(1, 100), brief, baseline);
    assert.equal(next.episodes.length, 100);
    assert.equal(next.episodes[99].title, '第100集');
    assert.equal(new Set(next.episodes.map((e) => e.id)).size, 100);
    assert.ok(next.episodes.every((e) => e.shots.length === 0 && e.targetSeconds === 90));
    assert.equal(p.episodes.length, 3);
    assert.throws(() => g.adoptDrafts(p, drafts(1, 5), brief, baseline));
    p.episodes[0].script = '用户的修改';
    assert.throws(() => g.adoptDrafts(p, drafts(1, 100), brief, baseline), /已修改/);
});
test('resume restores validated candidates, frozen context and the next batch number', () => {
    const p = m.createProject(true);
    p.characters[0].image = 'data:image/png;base64,AAAA';
    const context = g.generationContext(p);
    assert.equal(context.characters[0].image, '');
    assert.notEqual(p.characters[0].image, '');
    const j = {
        version: 1,
        context,
        brief,
        plan,
        drafts: drafts(1, 35),
        baseline: g.episodesFingerprint(p.episodes),
        status: 'running',
        error: '',
    };
    const restored = g.restoreJob(j);
    assert.equal(restored.status, 'paused');
    assert.equal(restored.drafts.length, 35);
    assert.match(g.batchPrompt(p, brief, plan, restored.drafts, 36, 5), /第36至40集/);
    assert.match(g.batchPrompt(p, brief, plan, restored.drafts, 36, 5), /第35集/);
    assert.throws(() => g.restoreJob({ ...j, brief: { ...brief, count: 101 } }));
    assert.throws(() => g.restoreJob({ ...j, plan: null }));
    assert.ok(!g.planPrompt(p, brief).includes('data:image'));
});

test('refresh restoration keeps the episode fingerprint stable despite object field order', () => {
    const p = m.createProject(true);
    assert.equal(
        g.episodesFingerprint(m.restoreProject(JSON.parse(JSON.stringify(p))).episodes),
        g.episodesFingerprint(p.episodes),
    );
});
