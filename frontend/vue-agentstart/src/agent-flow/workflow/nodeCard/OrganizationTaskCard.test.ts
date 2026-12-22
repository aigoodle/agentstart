import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import { organizationDefaults, organizationIssue } from '../utils/organization_task';
import { validateWorkflowGraph } from '../utils/graph_validator';
import workflowUtils from '../utils/workflow_utils';
import OrganizationTaskCard from './OrganizationTaskCard.vue';

describe('Organization work items', () => {
  it('queries a real member by id and previews assignment without creating work', async () => {
    const form = reactive<any>(structuredClone(organizationDefaults));
    const request = vi.fn(async (path: string, _init?: RequestInit) => {
      if (path.includes('/members?')) return { items: [{ id: 'employee', displayName: '成员', roleIds: ['buyer'] }] };
      if (path.endsWith('/departments')) return [{ id: 'dept', name: '采购部门' }];
      if (path.endsWith('/preview')) return { recommendedUserId: 'employee', source: 'RULE', llmStatus: 'OFF',
        candidates: [{ userId: 'employee', name: '成员', reasons: ['指定成员'] }] };
      throw Error('unexpected request');
    });
    const wrapper = mount(OrganizationTaskCard, {
      props: { modelValue: form },
      global: { provide: { [AgentStartClientKey as symbol]: { request } } },
    });
    await flushPromises();
    expect(organizationIssue(form)).toContain('责任人');
    await wrapper.get('select[aria-label="选择成员"]').setValue('employee');
    expect(organizationIssue(form)).toBe('');
    await wrapper.findAll('button').find(el => el.text() === '预览候选人')!.trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('成员 · 推荐');
    const [path, options] = request.mock.calls.at(-1)!;
    expect(path).toBe('/organization/assignments/preview');
    expect(JSON.parse(String(options?.body)).assignment).toEqual({ mode: 'USER', userId: 'employee' });
    await wrapper.get('select[aria-label="指派方式"]').setValue('ROLE');
    expect(organizationIssue(form)).toContain('角色');
    expect(form.assignment.userId).toBeUndefined();
    expect(wrapper.text()).not.toContain('成员 · 推荐');
    await wrapper.get('input[aria-label="角色 ID"]').setValue('buyer');
    await wrapper.get('select[aria-label="执行方式"]').setValue('DRAFT_CONFIRM');
    await wrapper.get('input[aria-label="群聊 ID"]').setValue('{{#start.group#}}');
    expect(form.execution.mode).toBe('DRAFT_CONFIRM');
    expect(form.delivery.conversationId).toBe('{{#start.group#}}');
    await wrapper.get('select[aria-label="指派方式"]').setValue('SMART');
    expect(form.assignment.useLlm).toBe(false);
    expect(request.mock.calls.filter(([, init]) => init?.method === 'POST')).toHaveLength(1);
    wrapper.unmount();
  });

  it('exposes the result schema, serializes configuration and rejects unsafe graph shapes', () => {
    const task = { id: 't', type: 'ORG_TASK', data: { ...organizationDefaults, assignment: { mode: 'DEPARTMENT_LEADER' } } };
    const graph = { nodes: [{ id: 'start', type: 'START' }, task, { id: 'end', type: 'END' }],
      edges: [{ source: 'start', target: 't' }, { source: 't', target: 'end' }] };
    expect(validateWorkflowGraph(JSON.parse(JSON.stringify(graph)))).toEqual([]);
    const outputs = workflowUtils.getOutputList(task.data);
    expect(outputs.find(item => item.name === 'result')?.children[0].name).toBe('text');
    expect(validateWorkflowGraph(graph, 1).map(e => e.code)).toContain('nested_async_not_supported');
    graph.edges.push({ source: 'start', target: 'end' });
    expect(validateWorkflowGraph(graph).map(e => e.code)).toContain('parallel_organization_task');
    expect(organizationIssue({ ...task.data, resultSchema: { type: 'object', properties: {
      text: { $ref: 'https://example.invalid' } } } })).toContain('内联');
    expect(organizationIssue({ ...task.data, remindAfterSeconds: task.data.timeoutSeconds })).toContain('截止时间');
  });
});
