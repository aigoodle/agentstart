import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';
import ts from 'typescript';

const source = await readFile(new URL('../packages/chat/src/composer-submission.ts', import.meta.url), 'utf8');
const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText;
const { createComposerSubmitter } = await import(`data:text/javascript;base64,${Buffer.from(output).toString('base64')}`);
function harness(overrides = {}) {
    const state = { draft: '原始输入', error: '', pending: false, calls: 0 };
    const request = { text: state.draft, blocked: false, readDraft: () => state.draft,
        validate: () => undefined, submit: () => { state.calls++; },
        clear: () => { state.draft = ''; }, clearOnSubmit: true,
        onPending: value => { state.pending = value; }, onError: value => { state.error = value; }, ...overrides };
    return { state, request };
}
test('accepted input clears; transport rejection and launcher handoff retain input', async () => {
    for (const [submit, clearOnSubmit, expected] of [[() => true, true, ''], [() => false, true, '原始输入'], [() => {}, false, '原始输入']]) {
        const { state, request } = harness({ submit, clearOnSubmit });
        await createComposerSubmitter()(request);
        assert.equal(state.draft, expected);
        assert.equal(state.pending, false);
    }
});
test('empty input, module validation and disabled composers never reach transport', async () => {
    for (const overrides of [{ text: ' \n ' }, { validate: () => '参数不完整' }, { blocked: true }]) {
        const { state, request } = harness(overrides);
        await createComposerSubmitter()(request);
        assert.equal(state.calls, 0);
        assert.equal(state.draft, '原始输入');
        if (!overrides.blocked) assert.ok(state.error);
    }
});
test('async preparation rejects duplicate submissions and preserves newly typed text', async () => {
    let finish;
    const gate = createComposerSubmitter();
    const { state, request } = harness({ submit: () => { state.calls++; return new Promise(resolve => { finish = resolve; }); } });
    const first = gate(request);
    assert.equal(state.pending, true);
    await gate(request);
    assert.equal(state.calls, 1);
    state.draft = '下一条消息';
    finish(true);
    await first;
    assert.equal(state.draft, '下一条消息');
    assert.equal(state.pending, false);
});
test('sync and async failures expose errors and release the gate for retry', async () => {
    for (const submit of [() => { throw new Error('同步失败'); }, async () => { throw new Error('异步失败'); }]) {
        const gate = createComposerSubmitter();
        const { state, request } = harness({ submit });
        await gate(request);
        assert.match(state.error, /失败/);
        assert.equal(state.draft, '原始输入');
        assert.equal(state.pending, false);
        await gate({ ...request, submit: () => true });
        assert.equal(state.draft, '');
        assert.equal(state.error, '');
    }
});
test('business sessions have independent submission gates', async () => {
    let finish;
    const first = harness({ submit: () => new Promise(resolve => { finish = resolve; }) });
    const second = harness();
    const pending = createComposerSubmitter()(first.request);
    await createComposerSubmitter()(second.request);
    assert.equal(second.state.calls, 1);
    assert.equal(first.state.pending, true);
    finish();
    await pending;
});
