import assert from 'node:assert/strict';
import { test } from 'node:test';
import { loadRuntimeModels } from './test-runtime.mjs';
const [m] = await loadRuntimeModels(['src/modules/short-drama/model.ts']);
test('demo is a coherent multi-episode project and roundtrips without losing canvas or assets', () => {
    const p = m.createProject(true);
    assert.equal(p.episodes.length, 3);
    assert.equal(p.characters.length, 2);
    assert.deepEqual(m.restoreProject(JSON.parse(JSON.stringify(p))), p);
    assert.equal(m.episodeDuration(p.episodes[0]), 24);
    assert.equal(m.createProject().episodes[0].shots.length, 0);
});
test('unsafe images, orphan references, duplicate ids and malformed numeric fields cannot enter editor', () => {
    const p = m.createProject(true);
    for (const alter of [
        (p) => {
            p.version = 7;
        },
        (p) => {
            p.characters[0].image = 'javascript:alert(1)';
        },
        (p) => {
            p.episodes[0].shots[0].duration = NaN;
        },
        (p) => {
            p.episodes[0].shots[0].x = -1;
        },
        (p) => {
            p.episodes[0].shots[0].sceneId = 'missing';
        },
        (p) => {
            p.episodes[0].shots[0].characterIds = ['missing'];
        },
        (p) => {
            p.episodes[0].shots[0].characterIds = [p.characters[0].id, p.characters[0].id];
        },
        (p) => {
            p.scenes[0].id = p.characters[0].id;
        },
        (p) => {
            p.episodes[0].shots[0].status = 'rendered';
        },
        (p) => {
            p.episodes[0].targetSeconds = 0;
        },
        (p) => {
            p.format = 'movie';
        },
        (p) => {
            p.episodes = 'broken';
        },
    ]) {
        const copy = structuredClone(p);
        alter(copy);
        assert.throws(() => m.restoreProject(copy));
    }
});
test('asset removal clears affected references, resets approvals and retains other episodes', () => {
    const p = m.createProject(true),
        shot = p.episodes[0].shots[0];
    shot.status = 'approved';
    const next = m.removeAsset(p, 'characters', p.characters[0].id);
    assert.equal(next.characters.length, 1);
    assert.equal(next.episodes[0].shots[0].status, 'draft');
    assert.deepEqual(next.episodes[0].shots[0].characterIds, []);
    assert.deepEqual(p.episodes[0].shots[0].characterIds, [p.characters[0].id]);
    assert.deepEqual(m.restoreProject(next), next);
    const noScene = m.removeAsset(p, 'scenes', p.scenes[0].id);
    assert.equal(noScene.episodes[0].shots[0].sceneId, '');
    assert.ok(m.shotErrors(noScene, noScene.episodes[0].shots[0]).includes('绑定场景'));
});
test('edits invalidate approval while layout-only changes retain approval', () => {
    const p = m.createProject(true);
    const shot = { ...p.episodes[0].shots[0], status: 'approved' };
    assert.equal(m.editShot(shot, { x: 400 }).status, 'approved');
    assert.equal(m.editShot(shot, { action: '新的动作' }).status, 'draft');
    assert.equal(m.editShot(shot, { duration: 8 }).status, 'draft');
    assert.equal(m.editShot(shot, { action: shot.action }).status, 'approved');
    p.episodes[0].shots[0].status = 'approved';
    assert.equal(m.invalidateShots(p, 'characters', p.characters[0].id).episodes[0].shots[0].status, 'draft');
});
test('prompts use live asset definitions and delivery preserves actual shot order and escaped dialogue', () => {
    const p = m.createProject(true);
    p.characters[0].appearance = '银色短发';
    assert.match(m.shotPrompt(p, p.episodes[0].shots[0]), /银色短发/);
    p.episodes[0].shots = m.moveItem(p.episodes[0].shots, 0, 1);
    p.episodes[0].shots[0].dialogue = '=SUM(1,2)\n他说"你好"';
    const csv = m.exportCsv(p);
    assert.ok(csv.startsWith('\ufeff'));
    assert.match(csv, /"'=SUM\(1,2\)\n他说""你好"""/);
    assert.ok(csv.indexOf('自己的名字') < csv.indexOf('午夜，修复店'));
    const md = m.exportMarkdown(p);
    assert.match(md, /第 3 集/);
    assert.match(md, /银色短发/);
    assert.match(md, /不含已渲染视频/);
});
test('checks identify absent scripts, unbound scenes and time mismatch; complete minimal short passes', () => {
    const p = m.createProject();
    assert.ok(m.checkProject(p).some((i) => i.level === 'error' && /剧本/.test(i.message)));
    p.format = 'short';
    p.logline = '故事';
    p.synopsis = '总纲';
    const scene = { ...m.newScene(), name: '教室' };
    p.scenes.push(scene);
    p.episodes[0].hook = '问题';
    p.episodes[0].script = '动作';
    p.episodes[0].targetSeconds = 5;
    p.episodes[0].shots = [{ ...m.newShot(0, scene.id), action: '打开门', status: 'approved' }];
    assert.deepEqual(m.checkProject(p), []);
    p.episodes[0].targetSeconds = 60;
    assert.ok(m.checkProject(p).some((i) => /偏差/.test(i.message)));
});
