import { flushPromises, mount, shallowMount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import KnowledgeHubApp from './KnowledgeHubApp.vue';
import CreateDatasetWizard from './CreateDatasetWizard.vue';
import KhDialog from './internal/KhDialog.vue';
import DatasetDetailDrawer from './DatasetDetailDrawer.vue';
import type { KnowledgeHubApi } from '../types';
import RagOperationsPanel from './RagOperationsPanel.vue';

describe('empty knowledge base creation', () => {
  it('creates without an embedding model using the supported technique and opens the result', async () => {
    const createDataset = vi.fn().mockResolvedValue({ id: 'empty-dataset' });
    const api = {
      listDatasets: vi.fn().mockResolvedValue([]),
      listEmbeddingModels: vi.fn().mockResolvedValue([]),
      updateDataset: vi.fn(),
      createDataset,
    } as unknown as KnowledgeHubApi;
    const wrapper = shallowMount(KnowledgeHubApp, {
      props: { api },
      global: { stubs: { DatasetBasicInfoModal: { template: '<div />', inheritAttrs: false } } },
    });
    await flushPromises();
    wrapper.findComponent(CreateDatasetWizard).vm.$emit('skip-to-empty');
    await flushPromises();
    wrapper.findAllComponents(KhDialog).find(dialog => dialog.props('open'))!.vm.$emit('confirm', ' 小智AI机器人使用手册 ');
    await flushPromises();
    expect(createDataset).toHaveBeenCalledExactlyOnceWith({
      name: '小智AI机器人使用手册', indexingTechnique: 'HIGH_QUALITY',
    });
    expect(wrapper.findComponent(DatasetDetailDrawer).props()).toMatchObject({
      open: true, datasetId: 'empty-dataset',
    });
    wrapper.unmount();
  });
});

describe('RAG detail hub wiring', () => {
  const optionalMethods = [
    'getParsedDocument', 'reparseDocument', 'retrieveRag', 'getRagCapabilities', 'listIndexVersions', 'beginIndexVersion',
    'activateIndexVersion', 'evaluateRetrieval', 'listPoisonedIngestionJobs',
    'replayIngestionJob', 'listRerankModels', 'getDefaultEmbeddingModelId',
  ] as const;

  it('forwards enhanced capabilities and executes retrieval through the main app', async () => {
    const response = {
      originalQuery: '检索问题', queryPlan: { originalQuery: '检索问题', queries: [] }, evidence: [], stageLatencyMillis: {},
    };
    const api = {
      listDatasets: vi.fn().mockResolvedValue([]),
      getDataset: vi.fn().mockResolvedValue({ id: 'ds' }),
      listRecallHistory: vi.fn().mockResolvedValue([]),
      ...Object.fromEntries(optionalMethods.map(name => [name, vi.fn().mockResolvedValue([])])),
    } as unknown as KnowledgeHubApi;
    vi.mocked(api.getRagCapabilities!).mockResolvedValue({
      queryStrategies: ['DIRECT'], retrievalChannels: ['VECTOR'], fusionMethods: ['NONE'], rerankers: [],
    });
    vi.mocked(api.retrieveRag!).mockResolvedValue(response);
    const wrapper = shallowMount(KnowledgeHubApp, { props: { api }, global: { stubs: { DatasetBasicInfoModal: { template: '<div />', inheritAttrs: false } } } });
    await flushPromises();
    const hub = wrapper.findComponent(DatasetDetailDrawer).props('hub');
    for (const name of optionalMethods) expect(hub[name]).toBe(api[name]);

    const panel = mount(RagOperationsPanel, {
      props: { datasetId: 'ds', hub },
    });
    await flushPromises();
    expect(panel.text()).not.toContain('当前宿主未连接 RAG 检索接口');
    expect(api.getRagCapabilities).toHaveBeenCalled();
    expect(api.listRerankModels).toHaveBeenCalled();
    await panel.find('textarea').setValue('检索问题');
    await panel.find('textarea').trigger('keydown', { key: 'Enter', ctrlKey: true });
    await flushPromises();
    expect(api.retrieveRag).toHaveBeenCalledWith('ds', expect.objectContaining({ query: '检索问题' }));
    panel.unmount();
    wrapper.unmount();
  });

  it('keeps unsupported host capabilities absent', async () => {
    const api = { listDatasets: vi.fn().mockResolvedValue([]) } as unknown as KnowledgeHubApi;
    const wrapper = shallowMount(KnowledgeHubApp, { props: { api }, global: { stubs: { DatasetBasicInfoModal: { template: '<div />', inheritAttrs: false } } } });
    await flushPromises();
    const hub = wrapper.findComponent(DatasetDetailDrawer).props('hub');
    for (const name of optionalMethods) expect(hub[name]).toBeUndefined();
    wrapper.unmount();
  });
});
