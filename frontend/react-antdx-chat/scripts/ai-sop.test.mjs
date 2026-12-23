import assert from 'node:assert/strict';
import { test } from 'node:test';
import { loadRuntimeModels } from './test-runtime.mjs';

const [sop] = await loadRuntimeModels(['modules/ai-sop/src/model.ts']);
const p = sop.example;

test('scene sampling preserves a static video and separates significant nearby peaks', () => {
    const samples = [1, 2, 3, 4, 5, 6, 7, 8, 9].map((time, i) => ({
        time,
        change: [1, 1, 90, 65, 1, 1, 85, 1, 1][i],
    }));
    assert.deepEqual(sop.boundaries(samples, 16), [0, 3, 7]);
    assert.deepEqual(
        sop.boundaries(
            samples.map((s) => ({ ...s, change: 0 })),
            16,
        ),
        [0],
    );
});

test('a split keeps a gap-free timeline and drops a box when replacing its keyframe', () => {
    const cut = sop.split(p, 1, 12, { time: 10 }, { time: 16 });
    assert.equal(sop.atTime(cut, 11.99), 1);
    assert.equal(sop.atTime(cut, 12), 2);
    assert.equal(sop.endAt(cut, 2), 20);
    assert.equal(sop.endAt(cut, 4), 48);
    assert.equal(cut.steps[1].box, undefined);
    assert.equal(cut.steps[1].frame.time, 10);
    assert.equal(sop.ready(cut), false);
    assert.equal(sop.ready(p), true);
    assert.equal(sop.split(p, 1, 8.01, { time: 8 }, { time: 10 }), p);
    assert.equal(sop.split(p, 1, 16, { time: 12 }, { time: 18 }).steps[1], p.steps[1]);
});

test('YOLO boxes use normalized center coordinates and retain class order', () => {
    assert.equal(
        sop.yoloLabel({ x: 0.1, y: 0.3, w: 0.4, h: 0.2 }, 1),
        '1 0.300000 0.400000 0.400000 0.200000',
    );
    const draft = { ...p, steps: [...p.steps, p.steps[1], { ...p.steps[2], target: '' }] };
    assert.deepEqual(sop.classes(draft), ['铝合金底壳', '主板', '电批', '盖板']);
    assert.deepEqual(sop.frameSize({ time: 1, ratio: 2 / 3 }), { width: '37.5%', height: '100%' });
    assert.deepEqual(sop.frameSize({ time: 1, ratio: 32 / 9 }), { width: '100%', height: '50%' });
});

test('SOP export contains the rules and time references without embedding video or thumbnails', () => {
    const data = sop.manifest({
        ...p,
        file: { name: 'line.mp4' },
        steps: [{ ...p.steps[0], frame: { time: 2, src: 'private' } }],
    });
    assert.equal(data.source, 'line.mp4');
    assert.equal(data.steps[0].keyframe, 2);
    assert.equal(data.steps[0].end, p.duration);
    assert.equal(data.steps[0].rule, p.steps[0].rule);
    assert.equal(JSON.stringify(data).includes('private'), false);
});

test('terminal checks ordered events, omissions, incorrect sequence and actual time limits', () => {
    const check = (scenario) => sop.inspect(p, sop.simulate(p, scenario));
    assert.deepEqual(check('normal'), ['通过', '通过', '通过', '通过']);
    assert.deepEqual(check('order'), ['错序', '错序', '通过', '通过']);
    assert.deepEqual(check('miss'), ['通过', '通过', '通过', '漏步']);
    assert.deepEqual(check('late'), ['超时', '通过', '通过', '通过']);
    const single = { ...p, steps: [p.steps[0]] };
    assert.deepEqual(sop.inspect(single, []), ['漏步']);
    assert.deepEqual(sop.inspect(single, [{ index: 0, seconds: 12 }]), ['通过']);
});
