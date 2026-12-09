import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import DefaultModelsPanel from './DefaultModelsPanel.vue';

const api = vi.hoisted(() => ({
  listDefaults: vi.fn(), listModelsGroupedByType: vi.fn(), setModelDefaultByName: vi.fn(),
}));
vi.mock('../composables/useProviderHub', async (original) => ({
  ...await original<typeof import('../composables/useProviderHub')>(),
  useProviderHub: () => api,
}));

const defaults = {
  LLM: { providerName: 'openai', modelName: 'reasoning', modelType: 'LLM' },
  VISION: { providerName: 'openai', modelName: 'vision-chat', modelType: 'LLM' },
  IMAGE: { providerName: 'qwen', modelName: 'image-model', modelType: 'IMAGE' },
  VIDEO: { providerName: 'qwen', modelName: 'wan2.6-t2v', modelType: 'VIDEO' },
};
beforeEach(() => {
  vi.clearAllMocks();
  api.listDefaults.mockResolvedValue(defaults);
  api.listModelsGroupedByType.mockResolvedValue(Object.fromEntries(
    Object.entries(defaults).map(([slot, model]) => [slot, [{
      provider: model.providerName, modelList: [{
        id: `${model.providerName}::${model.modelName}::${model.modelType}`,
        modelName: model.modelName, modelType: model.modelType,
      }],
    }]]),
  ));
  api.setModelDefaultByName.mockResolvedValue(undefined);
});

describe('DefaultModelsPanel', () => {
  it('separates understanding, image generation and video generation and restores their actual types', async () => {
    const wrapper = mount(DefaultModelsPanel, { global: { stubs: { GroupedModelSelect: true } } });
    try {
      await flushPromises();
      expect(wrapper.text()).toContain('视觉理解模型');
      expect(wrapper.text()).toContain('图片生成模型');
      expect(wrapper.text()).toContain('视频生成模型');
      const selects = wrapper.findAllComponents({ name: 'GroupedModelSelect' });
      expect(selects).toHaveLength(8);
      expect(selects[1]!.props('options')).toEqual([expect.objectContaining({ id: 'openai::vision-chat::LLM' })]);
      expect(selects[2]!.props('options')).toEqual([expect.objectContaining({ id: 'qwen::image-model::IMAGE' })]);
      expect(selects[3]!.props('options')).toEqual([expect.objectContaining({ id: 'qwen::wan2.6-t2v::VIDEO' })]);
      for (const [index, id, provider, model, type, slot] of [
        [1, 'openai::vision-chat::LLM', 'openai', 'vision-chat', 'LLM', 'VISION'],
        [2, 'qwen::image-model::IMAGE', 'qwen', 'image-model', 'IMAGE', undefined],
        [3, 'qwen::wan2.6-t2v::VIDEO', 'qwen', 'wan2.6-t2v', 'VIDEO', undefined],
      ] as const) {
        selects[index]!.vm.$emit('update:modelValue', id);
        await flushPromises();
        expect(api.setModelDefaultByName).toHaveBeenLastCalledWith(provider, model, type, undefined, slot);
      }
      await wrapper.vm.refresh();
      await flushPromises();
      expect(selects.slice(0, 4).map(select => select.props('modelValue'))).toEqual([
        'openai::reasoning::LLM', 'openai::vision-chat::LLM', 'qwen::image-model::IMAGE', 'qwen::wan2.6-t2v::VIDEO',
      ]);
    } finally { wrapper.unmount(); }
  });
});
