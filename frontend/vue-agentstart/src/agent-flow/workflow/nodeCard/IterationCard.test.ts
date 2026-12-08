import { mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { Select } from '../../../ui';
import { useWorkflowStore } from '../../stores/workflow';
import IterationCard from './IterationCard.vue';

const graph = (arrays: string[]) => ({ nodes: arrays.map(id => ({ id, data: {
  label: id, structOutputEnabled: true, structOutput: { data: [{ name: 'struct', type: 'array', itemsType: 'string' }] },
} })), edges: arrays.map(source => ({ source, target: 'loop' })) });

describe('IterationCard', () => {
  it('keeps legacy iteration inputs editable without showing a loop editor', async () => {
    const pinia = createPinia();
    useWorkflowStore(pinia).setGraph(graph(['llm']));
    const state = reactive<any>({ iteratorVariableSelector: [], outputField: 'result', output: [] });
    const wrapper = mount(IterationCard, { props: { modelValue: state, nodeId: 'loop' }, global: {
      plugins: [pinia],
    } });
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(state.inputList).toBe('llm.struct');
    expect(state.iteratorVariableSelector).toEqual(['llm', 'struct']);
    expect(wrapper.text()).toContain('新流程请在 If/Else 中开启');
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false);
    await wrapper.findAllComponents(Select).find(select => select.props('options')?.some((option: any) => option.value === 'continue'))!.vm.$emit('update:value', 'continue');
    expect(state.continueOnError).toBe(true);
    wrapper.unmount();
  });

  it('requires an explicit choice when multiple arrays exist', async () => {
    const pinia = createPinia();
    useWorkflowStore(pinia).setGraph(graph(['a', 'b']));
    const state = reactive<any>({ iteratorVariableSelector: [], output: [] });
    const wrapper = mount(IterationCard, { props: { modelValue: state, nodeId: 'loop' }, global: { plugins: [pinia] } });
    expect(state.inputList).toBeUndefined();
    const select = wrapper.findAllComponents(Select)[0];
    await select.vm.$emit('update:value', JSON.stringify(['b', 'struct']));
    expect(state.inputList).toBe('b.struct');
    wrapper.unmount();
  });
});
