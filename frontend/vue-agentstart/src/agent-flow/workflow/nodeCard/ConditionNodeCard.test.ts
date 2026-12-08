import { mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { Switch, Select } from '../../../ui';
import { useWorkflowStore } from '../../stores/workflow';
import workflowUtils from '../utils/workflow_utils';
import ConditionNodeCard from './ConditionNodeCard.vue';

describe('If/Else array traversal', () => {
  it('adds an array switch and current-item schema to the existing branch panel', async () => {
    const pinia = createPinia();
    const state = reactive<any>({ iterationEnabled: false, cases: [] });
    useWorkflowStore(pinia).setGraph({ nodes: [
      { id: 'source', data: { output: [{ name: 'records', type: 'array', children: [{ name: 'score', type: 'number' }] }] } },
      { id: 'if', type: 'IF_ELSE', data: state },
    ], edges: [{ source: 'source', target: 'if' }] });
    const wrapper = mount(ConditionNodeCard, { props: { nodeId: 'if', modelValue: state }, global: { plugins: [pinia] } });
    expect(wrapper.findAllComponents(Select)).toHaveLength(0);
    expect(wrapper.get('[aria-label="ELSE 默认分支"]').text()).toContain('以上条件均不满足时执行');
    expect(wrapper.get('[aria-label="ELSE 默认分支"]').find('input').exists()).toBe(false);
    await wrapper.findComponent(Switch).vm.$emit('update:checked', true);
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(state.iterationVariableSelector).toEqual(['source', 'records']);
    expect(workflowUtils.getOutputList(state)[0]).toMatchObject({ name: 'item', children: [{ name: 'score', type: 'number' }] });
    expect(wrapper.text()).toContain('每项独立走一次后续分支');
    expect(wrapper.find('[data-iteration-inline]').exists()).toBe(false);
    wrapper.unmount();
  });
});
