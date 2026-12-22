import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import AgentRouting from './AgentRouting.vue';
import { agentIssue } from '../utils/agent';
import workflowUtils from '../utils/workflow_utils';

describe('Agent targets', () => {
  it('pins an active version and allows a mix of remote and published candidates', async () => {
    const form = reactive<any>({ agentSource: 'INLINE' });
    const wrapper = mount(AgentRouting, {
      props: { modelValue: form },
      global: { provide: { [AgentStartClientKey as symbol]: { agents: {
        list: async () => [{ id: 'a', name: '退货处理', mode: 'agent' }, { id: 'b', name: '流程', mode: 'workflow' }],
        listVersions: async () => [{ id: 'old', versionNumber: 1, status: 'DISABLED' }, { id: 'v2', versionNumber: 2, status: 'ACTIVE' }],
        listPeers: async () => [{ id: 'support', name: '客户支持' }],
      } } } },
    });
    const click = async (label: string) => {
      await wrapper.findAll('button').find(button => button.text().includes(label))!.trigger('click');
      await flushPromises();
    };
    await click('已发布');
    expect(agentIssue(form)).toContain('版本');
    await wrapper.get('select').setValue('app:a');
    await flushPromises();
    expect(form.versionId).toBe('v2');
    expect(wrapper.text()).not.toContain('历史版本');
    expect(wrapper.text()).not.toContain('流程');
    await click('自动选择');
    expect(form.appId).toBe('');
    await click('添加候选');
    await wrapper.get('select').setValue('app:a');
    await flushPromises();
    await click('添加候选');
    await wrapper.findAll('select[aria-label="选择执行目标"]')[1].setValue('peer:support');
    expect(form.candidates[0]).toMatchObject({ appId: 'a', versionId: 'v2', description: '退货处理' });
    expect(form.candidates[1]).toMatchObject({ peerId: 'support', description: '客户支持' });
    expect(agentIssue(form)).toBe('');
    form.candidates.push({ ...form.candidates[0] });
    expect(agentIssue(form)).toContain('重复');
    wrapper.unmount();
  });
  it('exposes usage and schema fields to downstream nodes', () => {
    const fields = workflowUtils.getOutputList({ agentSource: 'INLINE', structOutputEnabled: true,
      structOutput: { type: 'object', properties: { price: { type: 'number' } } } });
    expect(fields.find(f => f.name === 'struct')?.children[0].name).toBe('price');
    expect(fields.find(f => f.name === 'usage')?.children[0].name).toBe('modelCalls');
  });
});
