import test from 'node:test';
import assert from 'node:assert/strict';
import { loadRuntimeModels } from './test-runtime.mjs';
const [{ workflowWaitHint }] = await loadRuntimeModels(['packages/client/src/workflow-wait-hint.ts']);
test('tool approvals do not pretend to be an input node or expose protocol instructions', () => {
  for (const reason of [{ type: 'APPROVAL' }, { type: 'HUMAN_INPUT', input_schema: { 'x-agent-run-id': 'run' } }, { node_title: 'Agent 工具审批' }]) {
    assert.match(workflowWaitHint(reason), /工具审批/);
    assert.doesNotMatch(workflowWaitHint(reason), /人工输入节点|form_token|\/v1\//);
  }
});
test('actual human forms retain their title and missing payloads remain neutral', () => {
  assert.match(workflowWaitHint({ node_title: '收集收件地址', type: 'HUMAN_INPUT' }), /收集收件地址/);
  assert.doesNotMatch(workflowWaitHint(), /人工输入节点|工具审批/);
});
