import assert from 'node:assert/strict';
import test from 'node:test';
import { loadRuntimeModels } from './test-runtime.mjs';

const [{ answerKey, getVote, saveVote }] = await loadRuntimeModels(['packages/chat/src/message-feedback.ts']);

function useStorage(t, storage) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
    Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: storage });
    t.after(() => {
        if (previous) Object.defineProperty(globalThis, 'localStorage', previous);
        else delete globalThis.localStorage;
    });
}

test('feedback is per answer, reversible and does not store the answer text', t => {
    const data = new Map();
    useStorage(t, { getItem: key => data.get(key), setItem: (key, value) => data.set(key, value) });
    const body = 'Private answer text';
    const key = answerKey('conversation-1', body);
    saveVote(key, 'like');
    assert.equal(getVote(answerKey('conversation-1', body)), 'like');
    assert.equal(getVote(answerKey('conversation-2', body)), undefined);
    assert.equal(getVote(answerKey('conversation-1', 'Regenerated answer')), undefined);
    assert.equal(JSON.stringify([...data]).includes(body), false);
    saveVote(key, 'dislike');
    assert.equal(getVote(key), 'dislike');
    saveVote(key);
    assert.equal(getVote(key), undefined);
});

test('broken or unavailable storage does not interrupt chat', t => {
    const blocked = () => { throw new Error('Storage denied'); };
    const storage = { getItem: () => 'invalid JSON', setItem: blocked };
    useStorage(t, storage);
    assert.equal(getVote('answer'), undefined);
    storage.getItem = blocked;
    assert.equal(getVote('answer'), undefined);
    assert.doesNotThrow(() => saveVote('answer', 'like'));
});
