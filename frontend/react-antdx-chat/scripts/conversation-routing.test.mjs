import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [routing] = await loadRuntimeModels(['packages/sdk/src/conversation-routing.ts']);
const location = (path, query = '') => ({ path, search: new URLSearchParams(query) });
test('all legacy operation links resolve to the canonical conversation without starting execution', () => {
  assert.deepEqual(routing.legacyConversationSearch(location('/chat', 'record=operation-a')), { record: 'operation-a' });
  assert.deepEqual(routing.legacyConversationSearch(location('/tasks/record', 'id=operation-a')), { record: 'operation-a' });
  assert.equal(routing.legacyConversationSearch(location('/chat')), null);
  assert.equal(routing.legacyConversationSearch(location('/conversation', 'record=operation-a')), null);
  assert.equal(routing.legacyConversationSearch(location('/studio', 'record=operation-a')), null);
  assert.deepEqual(routing.legacyConversationSearch(location('/chat', 'task=agent-a')), { task: 'agent-a' });
});
test('direct agent history URLs select the requested server conversation', () => {
  assert.deepEqual(routing.agentConversationRoute('server-a', 'new-local', 'new-local'), { switchTo: 'server-a', canonical: undefined });
  assert.deepEqual(routing.agentConversationRoute('server-a', 'server-a', 'server-a'), { switchTo: undefined, canonical: undefined });
});
test('resolving a newly created agent conversation updates the URL without switching the live SDK session', () => {
  assert.deepEqual(routing.agentConversationRoute('new-local', 'new-local', 'server-a'), { switchTo: undefined, canonical: 'server-a' });
  assert.deepEqual(routing.agentConversationRoute('server-a', 'new-local', 'server-a'), { switchTo: undefined, canonical: undefined });
  assert.deepEqual(routing.agentConversationRoute(null, 'new-local', 'new-local'), { switchTo: undefined, canonical: undefined });
});
