import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import { reactive } from 'vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import ToolChooser from './stubs/ToolChooser.vue';
import ToolItemCard from './ToolItemCard.vue';
import AgentToolParameters from './AgentToolParameters.vue';

describe('ToolItemCard', () => {
  it('saves node presets and preserves them when refreshing the selection', async () => {
    const model = reactive<any>({ tools: [{ name: 'image', label: '图片生成', enabled: true }] });
    const wrapper = mount(ToolItemCard, { props: { modelValue: model, configurable: true, nodeId: 'agent' },
      global: { stubs: { ToolChooser: true, AgentToolParameters: true } } });
    await wrapper.get('[aria-label="配置图片生成参数"]').trigger('click');
    const presets = { model: { modelId: 'fixed' }, watermark: false };
    const presentation = { format: 'IMAGE_PREVIEW', instructions: '先展示图片' };
    wrapper.getComponent(AgentToolParameters).vm.$emit('save', presets, presentation);
    await flushPromises();
    expect(model.tools[0].presetParameters).toEqual(presets);
    expect(model.tools[0].resultPresentation).toEqual(presentation);
    expect(wrapper.text()).toContain('已预设 2 个参数');
    wrapper.getComponent(ToolChooser).vm.$emit('formSubmit', [{ name: 'image', label: '图片生成' }]);
    await flushPromises();
    expect(model.tools[0].presetParameters).toEqual(presets);
    expect(model.tools[0].resultPresentation).toEqual(presentation);
    wrapper.unmount();
  });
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
