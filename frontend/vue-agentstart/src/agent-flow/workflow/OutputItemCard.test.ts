import { mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { Select } from '../../ui';
import OutputItemCard from './OutputItemCard.vue';

const form = () => reactive({ structOutputEnabled: true, structOutput: { data: [{
  id: '0', type: 'object', name: 'struct', children: [{ name: 'name', type: 'string' }, { name: 'score', type: 'number' }],
}] } });

describe('structured output shape', () => {
  it('offers object and object-array shapes without a second element-type control', async () => {
    const state = form();
    const wrapper = mount(OutputItemCard, { props: { modelValue: state, allowRootType: true } });
    expect(wrapper.findAllComponents(Select)).toHaveLength(1);
    await wrapper.findComponent(Select).vm.$emit('update:value', 'array');
    expect(state.structOutput.data[0]).toMatchObject({ type: 'array', itemsType: 'object' });
    expect(wrapper.text()).toContain('每项是一个对象');
    expect(wrapper.findAll('.wf-out-row')).toHaveLength(2);
    await wrapper.findComponent(Select).vm.$emit('update:value', 'object');
    expect(wrapper.findAll('.wf-out-row')).toHaveLength(2);
    wrapper.unmount();
  });

  it('preserves existing primitive-array workflows until the user explicitly changes shape', async () => {
    const state: any = form();
    Object.assign(state.structOutput.data[0], { type: 'array', itemsType: 'string' });
    const wrapper = mount(OutputItemCard, { props: { modelValue: state, allowRootType: true } });
    expect(wrapper.text()).toContain('已有配置');
    expect(state.structOutput.data[0].itemsType).toBe('string');
    await wrapper.findComponent(Select).vm.$emit('update:value', 'array');
    expect(state.structOutput.data[0].itemsType).toBe('object');
    wrapper.unmount();
  });

  it('removes the selected legacy field even when fields have no ids', async () => {
    const state = form();
    const wrapper = mount(OutputItemCard, { props: { modelValue: state } });
    await wrapper.findAll('.wf-out-row-action-danger')[1].trigger('click');
    expect(state.structOutput.data[0].children.map(field => field.name)).toEqual(['name']);
    expect(wrapper.findAllComponents(Select)).toHaveLength(0);
    wrapper.unmount();
  });
});
