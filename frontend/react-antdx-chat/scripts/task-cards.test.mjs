import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [tasks, operations] = await loadRuntimeModels(['packages/sdk/src/task-cards.ts', 'packages/sdk/src/operation-history-model.ts']);
const { parseTaskCardEvent: parse, applyTaskCardEvent: apply, visibleTasks } = tasks;
const card = { cardId: 'a', seq: 1, title: '商品展示', status: 'RUNNING', type: 'image', stage: '绘制中' };
const start = (id = 'a') => parse('task_card', { ...card, cardId: id });
const update = (seq, status, extra = {}) => parse('task_status', { cardId: 'a', seq, status, ...extra });

test('only typed cards can create tasks; public parameters and ready file references are projected', () => {
    assert.equal(parse('message', card), undefined);
    assert.equal(parse('task_card', { ...card, type: 'html' }), undefined);
    assert.equal(parse('task_card', { ...card, seq: '1' }), undefined);
    assert.deepEqual(apply([], update(2, 'FAILED')), []);
    const fresh = parse('task_card', { ...card, token: 'secret', parameters: { size: '2048x1024', count: 2, prompt: 'private' } });
    assert.deepEqual(fresh.parameters, { size: '2048x1024', count: '2' });
    assert.ok(!JSON.stringify(fresh).includes('secret'));
    const file = { artifactId: '123', kind: 'image', url: '/agent-start/artifacts/123/content' };
    const result = update(2, 'SUCCEEDED', { result: { files: [
        file, { ...file, status: 'PENDING' }, { ...file, url: 'https://foo.invalid/file?sig=secret' },
        { ...file, url: 'blob:abc' }, { ...file, url: '//foo.invalid/artifacts/123/content' },
    ] } });
    assert.deepEqual(result.result.files, [file]);
});

test('independent cards reject duplicated, late, terminal and stale updates without adding messages', () => {
    let cards = apply(apply([], start()), start('b'));
    const first = cards[0];
    cards = apply(cards, update(3, 'RUNNING', { stage: '保存中' }));
    assert.equal(cards[0].startedAt, first.startedAt);
    assert.equal(cards[0].title, first.title);
    assert.equal(apply(cards, start()), cards);
    assert.equal(apply(cards, update(2, 'FAILED')), cards);
    assert.equal(apply(cards, update(3, 'FAILED')), cards);
    cards = apply(cards, update(4, 'SUCCEEDED', { showOnSuccess: false }));
    assert.equal(apply(cards, update(5, 'RUNNING')), cards);
    assert.equal(cards[1].status, 'RUNNING');
    assert.deepEqual(visibleTasks(cards).map(item => item.cardId), ['b']);
    assert.deepEqual(tasks.restoreTaskCards(JSON.parse(JSON.stringify(cards))), cards);
});

test('refresh converts only unconfirmed cards into interrupted history, never a new submission', () => {
    const record = operations.createOperation({ moduleId:'studio', pageId:'studio', title:'图片生成', input:'午后坚果' }, 'operation-refresh', 200);
    record.taskCards = apply(apply(apply([], start()), start('b')), update(2, 'SUCCEEDED'));
    record.taskPreview = { mode: 'image', prompt: '午后坚果' };
    const [recovered] = operations.restoreOperations([record], true);
    assert.equal(recovered.status, 'interrupted');
    assert.equal(recovered.taskCards, undefined);
    assert.equal(recovered.events.length, 2);
    assert.deepEqual(recovered.events[1].taskPreview, record.taskPreview);
    assert.equal(recovered.taskPreview, undefined);
    assert.deepEqual(recovered.events[1].taskCards.map(t => t.status), ['SUCCEEDED', 'INTERRUPTED']);
    assert.equal(operations.restoreOperations([recovered], true)[0].events.length, 2);
});
