import test from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [model, wire] = await loadRuntimeModels(['packages/chat/src/human-input-model.ts', 'packages/client/src/workflow-wait-hint.ts']);
const approval = { type: 'string', enum: ['APPROVE', 'DENY'], default: 'APPROVE' };
test('parses persisted forms and never pre-approves a tool', () => {
  const schema = { type: 'object', 'x-access-token': 'capability', properties: { tool: approval, count: { type: 'integer', default: 2 } } };
  assert.equal(model.parseHumanInput(JSON.stringify({ schema })).accessToken, 'capability');
  assert.deepEqual(model.schemaDefaults(schema), { count: 2 });
  for (const value of [undefined, '', '{}', '{', '{"schema":[]}']) assert.equal(model.parseHumanInput(value), null);
});
test('live events escape the custom-tag attribute and preserve approval parameters', () => {
  const markup = wire.humanInputMarkup({ access_token: 'test', node_title: "审批 O'Reilly <tool>", input_schema: { properties: { tool: { ...approval, description: '{"content":"a & b"}' } } } }, 'conversation');
  assert.ok(markup.startsWith("<human-input value='"));
  const encoded = markup.slice("<human-input value='".length, -"'></human-input>".length);
  assert.doesNotMatch(encoded, /[<>']/);
  const payload = JSON.parse(encoded.replaceAll('&gt;', '>').replaceAll('&lt;', '<').replaceAll('&#39;', "'").replaceAll('&amp;', '&'));
  assert.equal(payload.title, "审批 O'Reilly <tool>");
  assert.equal(payload.conversationId, 'conversation');
  assert.equal(wire.humanInputMarkup({ type: 'ASYNC_TASK' }), '');
});
test('typed fields validate nested required values, false and zero correctly', () => {
  const schema = { type: 'object', required: ['tool', 'enabled', 'count'], properties: { tool: approval, enabled: { type: 'boolean' }, count: { type: 'integer', minimum: 0 }, details: { type: 'array', items: { type: 'number' }, minItems: 1 } } };
  const values = model.submissionValues(schema, { tool: 'DENY', enabled: false, count: 0, details: '[1,2]' });
  assert.deepEqual(values.details, [1, 2]);
  assert.doesNotThrow(() => model.validateField(schema, values));
  assert.throws(() => model.validateField(schema, { ...values, tool: undefined }), /请填写/);
  assert.throws(() => model.validateField(schema, { ...values, tool: 'maybe' }), /选项/);
  assert.throws(() => model.validateField(schema, { ...values, count: 0.5 }), /整数/);
  assert.throws(() => model.validateField(schema, { ...values, details: ['bad'] }), /数字/);
  assert.throws(() => model.submissionValues(schema, { details: '{oops' }), /JSON/);
});
test('resuming renders answer steps and the next human interaction', () => {
  const next = { title: '确认地址', 'x-access-token': 'next', 'x-interaction-id': 'next-id' };
  const result = model.continuation({ runId: 'run', outputs: { answer: 'end' }, steps: [{ nodeType: 'ANSWER', outputs: { answer: 'first' } }, { nodeType: 'ANSWER', failed: true, outputs: { answer: 'bad' } }], waitRequest: { inputSchema: next } });
  assert.equal(result.text, 'first');
  assert.equal(result.next.accessToken, 'next');
  assert.equal(result.next.interactionId, 'next-id');
  assert.deepEqual(model.continuation(), { text: '' });
});
