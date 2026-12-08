import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import { reactive } from 'vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import ToolChooser from './stubs/ToolChooser.vue';
import ToolItemCard from './ToolItemCard.vue';

describe('ToolItemCard', () => {
  it('preserves existing enable states when confirming a new selection', async () => {
    const model = reactive({ tools: [{ name: 'one', label: '查询', enabled: false }] });
    const wrapper = mount(ToolItemCard, {
      props: { modelValue: model }, global: { stubs: { ToolChooser: true } },
    });
    wrapper.getComponent(ToolChooser).vm.$emit('formSubmit', [
      { name: 'one', label: '查询', enabled: true }, { name: 'two', label: '搜索' },
    ]);
    await flushPromises();
    expect(model.tools.map(tool => tool.enabled)).toEqual([false, true]);
    const selection = wrapper.getComponent(CatalogSelection);
    selection.vm.$emit('enabled', 'one', true);
    await flushPromises();
    expect(model.tools[0].enabled).toBe(true);
    selection.vm.$emit('remove', 'two');
    await flushPromises();
    expect(model.tools.map(tool => tool.name)).toEqual(['one']);
    wrapper.unmount();
  });
});
