import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../client/vue';
import CatalogChooser from '../ui/catalog/CatalogChooser.vue';
import CatalogSelection from '../ui/catalog/CatalogSelection.vue';
import SkillSelect from './SkillSelect.vue';

describe('SkillSelect', () => {
  it('loads published skills, saves multiple ids only on confirmation, and removes individual skills', async () => {
    const list = vi.fn().mockResolvedValue([
      { id: 's1', name: '财务规范', code: 'finance', version: 2 },
      { id: 's2', name: '审核规范', code: 'review', version: 1 },
    ]);
    const wrapper = mount(SkillSelect, {
      props: { modelValue: ['s1'], 'onUpdate:modelValue': value => wrapper.setProps({ modelValue: value }) },
      global: { provide: { [AgentStartClientKey as symbol]: { skills: { list } } }, stubs: { CatalogChooser: true } },
    });
    await flushPromises();
    expect(list).toHaveBeenCalledWith('PUBLISHED');
    expect(wrapper.text()).toContain('财务规范');
    expect(wrapper.text()).toContain('v2');
    wrapper.getComponent(CatalogSelection).vm.$emit('choose');
    await flushPromises();
    const chooser = wrapper.getComponent(CatalogChooser);
    expect(chooser.props('selected')).toEqual(['s1']);
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();
    chooser.vm.$emit('submit', ['s1', 's2']);
    await flushPromises();
    expect(wrapper.props('modelValue')).toEqual(['s1', 's2']);
    expect(wrapper.text()).toContain('审核规范');
    wrapper.getComponent(CatalogSelection).vm.$emit('remove', 's1');
    await flushPromises();
    expect(wrapper.props('modelValue')).toEqual(['s2']);
    wrapper.unmount();
  });
});
