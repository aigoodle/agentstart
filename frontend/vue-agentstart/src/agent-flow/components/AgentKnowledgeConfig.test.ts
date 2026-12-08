import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../client/vue';
import CatalogChooser from '../../ui/catalog/CatalogChooser.vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import AgentKnowledgeConfig from './AgentKnowledgeConfig.vue';

describe('AgentKnowledgeConfig', () => {
  it('selects multiple knowledge bases and persists supplementary retrieval instructions', async () => {
    const listDatasets = vi.fn().mockResolvedValue([
      { id: 'kb1', name: '制度库', description: '业务制度' }, { id: 'kb2', name: '产品库' },
    ]);
    const form = reactive<any>({ datasetIds: ['kb1'], ragConfig: { promptSupplement: '优先现行版本', maxQueries: 4 } });
    const wrapper = mount(AgentKnowledgeConfig, {
      props: { modelValue: form },
      global: { provide: { [AgentStartClientKey as symbol]: { knowledge: { listDatasets } } }, stubs: { CatalogChooser: true } },
    });
    await flushPromises();
    expect(wrapper.text()).toContain('制度库');
    expect(form.ragConfig.maxQueries).toBe(4);
    expect(form.ragConfig.maxRounds).toBe(3);
    await wrapper.get('textarea').setValue('分别查询各产品的最新规则');
    expect(form.ragConfig.promptSupplement).toBe('分别查询各产品的最新规则');
    wrapper.getComponent(CatalogSelection).vm.$emit('choose');
    await flushPromises();
    expect(wrapper.getComponent(CatalogChooser).props('selected')).toEqual(['kb1']);
    wrapper.getComponent(CatalogChooser).vm.$emit('submit', ['kb1', 'kb2']);
    await flushPromises();
    expect(form.datasetIds).toEqual(['kb1', 'kb2']);
    wrapper.getComponent(CatalogSelection).vm.$emit('remove', 'kb1');
    await flushPromises();
    expect(form.datasetIds).toEqual(['kb2']);
    expect(form.ragConfig.promptSupplement).toBe('分别查询各产品的最新规则');
    wrapper.unmount();
  });
});
