import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [model] = await loadRuntimeModels(['packages/sdk/src/operation-history-model.ts']);
const input = { moduleId: 'studio', pageId: 'studio-product', title: '产品创作', input: '一瓶香氛', snapshot: { ratio: '3:4' }, resumable: true };
test('task events append without changing previous input or record identity', () => {
    const first = model.createOperation(input, 'operation-test', 100);
    const done = model.appendOperation(first, { role: 'assistant', text: '预览完成' }, 200, 'completed');
    const continued = model.appendOperation(done, { role: 'user', text: '改成方形' }, 300, 'running', { ratio: '1:1' });
    assert.equal(first.events.length, 1); assert.equal(first.status, 'running');
    assert.equal(continued.id, first.id); assert.equal(continued.events.length, 3);
    assert.deepEqual(done.snapshot, { ratio: '3:4' }); assert.deepEqual(continued.snapshot, { ratio: '1:1' });
});
test('restoration validates corrupt records, scopes query values and recovers interrupted runs', () => {
    const running = model.createOperation({ ...input, search: { ratio: '3:4', record: 'old', invalid: 42 } }, 'operation-test', 100);
    const result = model.restoreOperations([null, {}, running, running], true);
    assert.equal(result.length, 1); assert.equal(result[0].status, 'interrupted');
    assert.deepEqual(result[0].search, { ratio: '3:4' });
    assert.equal(model.restoreOperations([running])[0].status, 'running');
});
test('cancelled and failed operations remain readable and newest updates sort first', () => {
    const one = model.createOperation(input, 'operation-one', 100);
    const two = model.createOperation(input, 'operation-two', 200);
    const cancelled = model.appendOperation(one, { role: 'assistant', text: '已取消' }, 300, 'cancelled');
    const failed = model.appendOperation(two, { role: 'assistant', text: '约束不满足' }, 400, 'failed');
    const result = model.restoreOperations([cancelled, failed]);
    assert.deepEqual(result.map(r => r.id), ['operation-two', 'operation-one']);
    assert.equal(result[1].events[1].text, '已取消');
});
test('snapshot storage rejects file-sized and circular values and copies small parameters', () => {
    const circular = {}; circular.self = circular;
    assert.equal(model.createOperation({ ...input, snapshot: circular }, 'operation-circle', 0).snapshot, undefined);
    assert.equal(model.createOperation({ ...input, snapshot: { photo: 'x'.repeat(100001) } }, 'operation-large', 0).resumable, false);
    const snapshot = { ratio: '1:1' }; const record = model.createOperation({ ...input, snapshot }, 'operation-copy', 0);
    snapshot.ratio = '16:9'; assert.equal(record.snapshot.ratio, '1:1');
});

test('structured message versions survive persistence without replacing older result cards', () => {
    const first = model.createOperation({ ...input, conversation: 'studio:creation' }, 'operation-versions', 100);
    const v1 = model.appendOperation(first, { role: 'assistant', text: '第一版', blocks: [{ renderer: 'studio:creation', version: 1, data: { ratio: '9:16', prompt: '原始画面' } }] }, 200, 'completed');
    const asking = model.appendOperation(v1, { role: 'user', text: '改为方形' }, 300, 'running', { ratio: '1:1' });
    const v2 = model.appendOperation(asking, { role: 'assistant', text: '第二版', blocks: [{ renderer: 'studio:creation', version: 1, data: { ratio: '1:1', prompt: '方形画面' } }] }, 400, 'completed');
    const restored = model.restoreOperations(JSON.parse(JSON.stringify([v2])))[0];
    assert.equal(restored.conversation, 'studio:creation');
    assert.equal(restored.events[1].blocks[0].data.ratio, '9:16');
    assert.equal(restored.events[3].blocks[0].data.ratio, '1:1');
    assert.equal(v1.events.length, 2);
});

test('invalid structured blocks are discarded and legacy text history still restores', () => {
    const record = model.createOperation(input, 'operation-legacy', 100);
    record.events[0].blocks = [{ renderer: 'studio:creation', version: 99, data: {} }, null, { renderer: 'studio:creation', version: 1, data: { giant: 'x'.repeat(100001) } }];
    const restored = model.restoreOperations([record])[0];
    assert.equal(restored.events[0].text, input.input);
    assert.equal(restored.events[0].blocks.length, 0);
    assert.equal(restored.conversation, undefined);
});
