import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [model] = await loadRuntimeModels(['scripts/fixtures/organization-demo.ts']);
const { createGroup, acceptHandoff, finishStep } = model;
test('autonomous work hands off in order and archives only after quality review', () => {
  let group = createGroup('周报群', '完成行业周报', 'autonomous');
  assert.equal(finishStep(group), group, 'unclaimed work cannot finish');
  for (let step = 0; step < 3; step++) {
    group = acceptHandoff(group);
    assert.equal(acceptHandoff(group), group, 'receiving twice is idempotent');
    group = finishStep(group);
    assert.equal(group.step, step + 1);
    assert.equal(group.accepted, false);
    assert.equal(group.messages.at(-1).kind, step < 2 ? 'handoff' : 'system');
  }
  assert.equal(finishStep(group), group);
  assert.equal(acceptHandoff(group), group);
});
test('supervised execution stops at the approval gate, including after a mode change', () => {
  let group = finishStep(acceptHandoff(createGroup('交付群', '完成采购方案', 'supervised')));
  group = acceptHandoff(group);
  assert.equal(group.step, 1);
  assert.equal(finishStep(group), group, 'human confirmation is required');
  group = { ...group, assistantTaskId: 'approval-a' };
  assert.equal(finishStep(group), group);
  const switched = { ...group, mode: 'autonomous' };
  assert.equal(finishStep(switched), switched, 'an existing confirmation request remains required');
  group = finishStep(group, true);
  assert.equal(group.step, 2);
  assert.equal(group.assistantTaskId, undefined);
  assert.match(group.messages.at(-1).text, /质检智能体/);
});
test('creating a group keeps the stated goal and initializes an independent conversation', () => {
  const first = createGroup('新品发布', '周五前完成发布方案', 'supervised');
  const second = createGroup('新品发布', '周五前完成发布方案', 'supervised');
  assert.notEqual(first.id, second.id);
  assert.notEqual(first.messages, second.messages);
  assert.equal(first.members.filter(m => m.human).length, 1);
  assert.match(first.messages[0].text, /周五前完成发布方案/);
  assert.match(first.messages[1].text, /@分析智能体/);
});

const [live, navigation] = await loadRuntimeModels([
  'apps/workbench/src/features/organization/model.ts', 'packages/sdk/src/navigation.ts',
]);

test('legacy assistant bookmarks enter the single organization inbox without interpreting caller query values', () => {
  const redirect = hash => navigation.organizationRedirect(navigation.readWorkspaceLocation(hash));
  assert.equal(redirect('#/assistant'), '#/organization?view=inbox');
  assert.equal(redirect('#/assistant?task=k%2B%26%2F1&view=agent'), '#/organization?view=inbox&workItem=k%2B%26%2F1');
  assert.equal(redirect('#/organization?group=42'), undefined);
  assert.equal(redirect('#/tasks?task=3'), undefined);
});

test('a delayed reconnect backfills every missing page and merges overlapping messages once in order', async () => {
  const rows = Array.from({ length: 113 }, (_, i) => ({ id: String(i + 1), seq: i + 1 }));
  const requests = [];
  const api = { messages: async (room, { after }) => {
    assert.equal(room, 'group');
    requests.push(after);
    return rows.filter(row => row.seq > after).slice(0, 50);
  } };
  const received = await live.catchUp(api, 'group', 2, 113, new AbortController().signal);
  assert.deepEqual(requests, [2, 52, 102]);
  assert.deepEqual(live.mergeMessages([rows[2], rows[0], rows[1]], received), rows);
  assert.deepEqual(live.mergeMessages([rows[0]], [{ ...rows[0], workStatus: 'COMPLETED' }]),
    [{ id: '1', seq: 1, workStatus: 'COMPLETED' }]);
});

test('personal inbox, initiated work, automatic processing, completion and on-behalf escalation remain distinct', () => {
  const task = { assigneeUserId: 'buyer', requesterUserId: 'requester', status: 'IN_PROGRESS', executionMode: 'DRAFT_CONFIRM', allowedActions: ['TAKEOVER'] };
  assert.equal(live.inView(task, 'inbox', 'buyer'), true);
  assert.equal(live.inView(task, 'agent', 'buyer'), true);
  assert.equal(live.inView(task, 'inbox', 'requester'), false);
  assert.equal(live.inView(task, 'mine', 'requester'), true);
  assert.equal(live.inView({ ...task, status: 'COMPLETED' }, 'inbox', 'buyer'), false);
  assert.equal(live.inView({ ...task, status: 'EXPIRED' }, 'closed', 'buyer'), true);
  assert.equal(live.inView({ ...task, allowedActions: ['REASSIGN'] }, 'inbox', 'supervisor'), true);
});

test('workflow JSON delivery rejects incomplete required fields and never treats ordinary messages as JSON', () => {
  assert.deepEqual(live.parseResult('  清单已核对  '), { text: '清单已核对' });
  const schema = { type: 'object', required: ['approved'] };
  assert.throws(() => live.parseResult('[]', schema), /JSON/);
  assert.throws(() => live.parseResult('{}', schema), /approved/);
  assert.deepEqual(live.parseResult('{"approved":false}', schema), { approved: false });
});

test('member pages and department cycles cannot omit later pages or loop indefinitely', async () => {
  const api = {
    members: async (_keyword, page) => ({ page, size: 2, total: 3, items: [{ id: page }] }),
    departments: async parent => parent === 'root' ? [{ id: 'child', parentId: 'root' }] : [{ id: 'root', parentId: 'child' }],
  };
  const signal = new AbortController().signal;
  assert.deepEqual(await live.directory(api, signal), [{ id: 1 }, { id: 2 }]);
  const tree = await live.departments(api, signal);
  assert.equal(tree.length, 2);
});

test('workflow delivery accepts the same simple text from personal agents and generated forms', () => {
  const resultSchema = { type: 'object', properties: { text: { type: 'string' } }, required: ['text'] };
  const task = { resultSchema, draft: '报价已核对。' };
  const payload = live.deliveryDraft(task);
  assert.deepEqual(live.parseResult(payload, resultSchema), { text: task.draft });
  assert.equal(live.deliveryDraft({ ...task, draft: payload }), payload);
  assert.equal(live.formatDelivery(payload, resultSchema), task.draft);
  assert.deepEqual(live.taskDescription('{"description":"请复核","sourceTask":"w"}', true), { text: '请复核', sourceId: 'w' });
  assert.deepEqual(live.taskDescription('{"description":"请复核","sourceTask":"w"}', false), { text: '{"description":"请复核","sourceTask":"w"}' });
});
