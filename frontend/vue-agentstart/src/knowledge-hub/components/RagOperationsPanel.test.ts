import { defineComponent } from 'vue';
import { mount, flushPromises } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { defaultRagPolicy, type DatasetDetailHub } from '../types';
import RagOperationsPanel from './RagOperationsPanel.vue';
import RagPolicyEditor from './RagPolicyEditor.vue';
import Pagination from '../../ui/components/Pagination.vue';
import { Modal } from '../../ui/components/Modal';
import { message } from '../../ui/message';
vi.mock('../../ui/message', () => ({ message: { success: vi.fn(), error: vi.fn() } }));

function setup(withPolicy = true, overrides: Partial<DatasetDetailHub> = {}) {
  const policy = defaultRagPolicy();
  policy.context.maxTokens = 3200;
  const loadDataset = vi.fn().mockResolvedValue({ id: 'ds', retrievalConfigJson: JSON.stringify({ method: 'VECTOR', topK: 9, customSetting: 'keep', ...(withPolicy ? { ragPolicy: policy } : {}) }) });
  const updateDataset = vi.fn().mockResolvedValue({ id: 'ds' });
  const listRecallHistory = vi.fn().mockResolvedValue([]);
  const retrieveRag = vi.fn().mockResolvedValue({ originalQuery: 'question', queryPlan: { queries: [{ id: 'q0', query: 'question', type: 'ORIGINAL' }] }, evidence: [{ datasetId: 'ds', documentId: 'doc', segmentId: 's', content: 'Useful evidence', retrievalScore: .82, matchedQueryIds: ['q0'], metadata: { documentName: 'handbook.pdf' } }], stageLatencyMillis: { planning: 2, retrieval: 12 } });
  const retrieve = vi.fn();
  const evaluateRetrieval = vi.fn().mockResolvedValue({ metrics: {} });
  const hub = { loadDataset, updateDataset, retrieveRag, retrieve, listRecallHistory, evaluateRetrieval, ...overrides } as unknown as DatasetDetailHub;
  const wrapper = mount(RagOperationsPanel, { props: { datasetId: 'ds', hub }, global: { stubs: { AsModal: defineComponent({ name: 'AsModal', props: ['open'], template: '<div v-if="open"><slot /></div>' }) } } });
  return { wrapper, policy, loadDataset, updateDataset, retrieveRag, retrieve, listRecallHistory, evaluateRetrieval };
}

describe('Unified RAG workbench', () => {
  beforeEach(() => vi.clearAllMocks());
  it('paginates recent queries with the shared pagination component', async () => {
    const recent = Array.from({ length: 12 }, (_, i) => ({ id: `h${i}`, query: `question-${i}`, hitCount: 1, at: 'now', method: 'VECTOR' }));
    const { wrapper, retrieveRag } = setup(true, { listRecallHistory: vi.fn().mockResolvedValue(recent) });
    await flushPromises();
    expect(wrapper.find('.kh-query-card').text()).not.toContain('本次检索使用当前策略');
    expect(wrapper.find('label[for="kh-rag-query"]').exists()).toBe(false);
    expect(wrapper.find('#kh-rag-query').attributes('aria-label')).toBe('检索问题');
    const pagination = wrapper.findComponent(Pagination);
    expect(pagination.props('total')).toBe(12);
    expect(wrapper.findAll('.kh-history-row')).toHaveLength(5);
    pagination.vm.$emit('page-change', 2);
    await flushPromises();
    expect(wrapper.find('.kh-history-row').text()).toContain('question-5');
    pagination.vm.$emit('page-size-change', 10);
    await flushPromises();
    expect(pagination.props('page')).toBe(1);
    expect(wrapper.findAll('.kh-history-row')).toHaveLength(10);
    pagination.vm.$emit('page-change', 2);
    await flushPromises();
    await wrapper.find('.kh-history-row').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledWith('ds', expect.objectContaining({ query: 'question-10' }));
    expect(pagination.props('page')).toBe(1);
    wrapper.unmount();
  });

  it('reuses the policy modal and save flow from the dataset settings entry', async () => {
    const { wrapper, policy, updateDataset } = setup();
    await wrapper.setProps({ policySettingsOnly: true });
    await flushPromises();
    expect(wrapper.find('.kh-workbench').exists()).toBe(false);
    expect(wrapper.find('.kh-operations').exists()).toBe(false);
    await wrapper.find('.kh-policy-settings').trigger('click');
    expect(wrapper.findComponent(Modal).props('open')).toBe(true);
    expect(wrapper.findComponent(RagPolicyEditor).props('modelValue')).toEqual(policy);
    wrapper.findComponent(RagPolicyEditor).vm.$emit('update:modelValue', {
      ...policy, rerank: { ...policy.rerank, topN: 4 },
    });
    await flushPromises();
    wrapper.findComponent(Modal).vm.$emit('ok');
    await flushPromises();
    expect(updateDataset).toHaveBeenCalledWith('ds', expect.objectContaining({
      retrievalConfig: expect.objectContaining({ topK: 4, ragPolicy: expect.objectContaining({ rerank: expect.objectContaining({ topN: 4 }) }) }),
    }));
    expect(wrapper.emitted('saved')).toHaveLength(1);
    expect(wrapper.findComponent(Modal).props('open')).toBe(false);
    wrapper.unmount();
  });

  it('keeps settings in the header modal and discards cancelled edits', async () => {
    const { wrapper, policy, updateDataset, retrieveRag } = setup();
    await flushPromises();
    expect(wrapper.findComponent(RagPolicyEditor).exists()).toBe(false);
    expect(wrapper.find('.kh-strategy-card').exists()).toBe(false);
    expect(wrapper.find('header').text()).toContain('策略设置');
    expect(wrapper.find('header').text()).not.toContain('保存');
    await wrapper.find('header .kh-policy-settings').trigger('click');
    wrapper.findComponent(RagPolicyEditor).vm.$emit('update:modelValue', {
      ...policy, rerank: { ...policy.rerank, topN: 2 },
    });
    await flushPromises();
    wrapper.findComponent(Modal).vm.$emit('cancel');
    await flushPromises();
    expect(wrapper.findComponent(Modal).props('open')).toBe(false);
    expect(updateDataset).not.toHaveBeenCalled();
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledWith('ds', { query: 'question', policy });
    await wrapper.find('header .kh-policy-settings').trigger('click');
    expect(wrapper.findComponent(RagPolicyEditor).props('modelValue')).toEqual(policy);
    wrapper.unmount();
  });

  it('adapts legacy hybrid settings to available channels without overwriting saved defaults', async () => {
    const loadDataset = vi.fn().mockResolvedValue({ retrievalConfigJson: JSON.stringify({ method: 'HYBRID', topK: 9 }) });
    const { wrapper, retrieveRag, updateDataset } = setup(false, {
      loadDataset,
      getRagCapabilities: vi.fn().mockResolvedValue({ retrievalChannels: ['VECTOR'], queryStrategies: ['DIRECT'], fusionMethods: ['NONE'] }),
    });
    await flushPromises();
    await wrapper.find('header .kh-policy-settings').trigger('click');
    const draft = wrapper.findComponent(RagPolicyEditor).props('modelValue');
    expect(draft.retrieval.channels).toEqual(['VECTOR']);
    expect(draft.fusion.method).toBe('NONE');
    expect(draft.rerank.topN).toBe(9);
    expect(wrapper.text()).not.toContain('当前草稿已调整');
    expect(wrapper.find('header').text()).not.toContain('策略有未保存的修改');
    expect(updateDataset).not.toHaveBeenCalled();
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledWith('ds', { query: 'question', policy: draft });
    wrapper.unmount();
  });

  it('uses an available fallback when the saved channel is entirely unavailable', async () => {
    const { wrapper, retrieveRag } = setup(true, {
      getRagCapabilities: vi.fn().mockResolvedValue({ retrievalChannels: ['SPARSE'], queryStrategies: ['DIRECT'], fusionMethods: ['NONE'] }),
    });
    await flushPromises();
    await wrapper.find('header .kh-policy-settings').trigger('click');
    expect(wrapper.findComponent(RagPolicyEditor).props('modelValue').retrieval.channels).toEqual(['SPARSE']);
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledOnce();
    wrapper.unmount();
  });

  it('blocks retrieval and evaluation with actionable feedback when no retriever is registered', async () => {
    const { wrapper, retrieveRag, evaluateRetrieval, updateDataset } = setup(true, {
      getRagCapabilities: vi.fn().mockResolvedValue({ retrievalChannels: [], queryStrategies: ['DIRECT'], fusionMethods: ['NONE'] }),
    });
    await flushPromises();
    expect(wrapper.text()).toContain('后端没有注册可用的 RAG 召回通道');
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await wrapper.find('.kh-operations .ui-collapsible-trigger').trigger('click');
    await flushPromises();
    await wrapper.find('.kh-operations .kh-primary').trigger('click');
    await wrapper.find('header .kh-policy-settings').trigger('click');
    wrapper.findComponent(Modal).vm.$emit('ok');
    await flushPromises();
    expect(retrieveRag).not.toHaveBeenCalled();
    expect(evaluateRetrieval).not.toHaveBeenCalled();
    expect(updateDataset).not.toHaveBeenCalled();
    wrapper.unmount();
  });
  it('uses one edited policy for both retrieval and persistence and renders the same run results', async () => {
    const { wrapper, policy, updateDataset, retrieveRag, retrieve } = setup();
    await flushPromises();
    await wrapper.find('header .kh-policy-settings').trigger('click');
    expect(wrapper.findComponent(RagPolicyEditor).props('modelValue')).toEqual(policy);
    expect(wrapper.findAll('textarea')).toHaveLength(1);
    expect(wrapper.find('[role=tablist]').exists()).toBe(false);
    const edited = { ...policy, retrieval: { ...policy.retrieval, scoreThreshold: .65 }, rerank: { ...policy.rerank, topN: 4 } };
    wrapper.findComponent(RagPolicyEditor).vm.$emit('update:modelValue', edited);
    await flushPromises();
    wrapper.findComponent(Modal).vm.$emit('ok');
    await flushPromises();
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledWith('ds', { query: 'question', policy: edited });
    expect(retrieve).not.toHaveBeenCalled();
    expect(wrapper.find('.kh-evidence').text()).toContain('Useful evidence');
    expect(wrapper.find('.kh-evidence').text()).toContain('handbook.pdf');
    expect(wrapper.find('.kh-results-column').text()).toContain('14 ms');
    expect(updateDataset).toHaveBeenCalledWith('ds', { retrievalConfig: expect.objectContaining({ customSetting: 'keep', method: 'VECTOR', topK: 4, scoreThreshold: .65, ragPolicy: edited }) });
    expect(wrapper.emitted('saved')).toHaveLength(1);
    expect(message.success).toHaveBeenCalledWith('默认策略已保存');
    expect(wrapper.text()).not.toContain('默认策略已保存');
    wrapper.unmount();
  });

  it('applies changes from the visible controls to the only retrieval request', async () => {
    const { wrapper, retrieveRag } = setup();
    await flushPromises();
    await wrapper.find('header .kh-policy-settings').trigger('click');
    const editor = wrapper.findComponent(RagPolicyEditor);
    const topK = editor.findAll('input[type=number]')[0];
    await topK.setValue('3');
    await topK.trigger('change');
    await editor.find('.rag-rerank input[type=checkbox]').setValue(true);
    wrapper.findComponent(Modal).vm.$emit('ok');
    await flushPromises();
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledWith('ds', expect.objectContaining({ policy: expect.objectContaining({ rerank: expect.objectContaining({ topN: 3, enabled: true }) }) }));
    wrapper.unmount();
  });

  it('migrates existing recall settings into the single policy and uses it for history replay', async () => {
    const { wrapper, retrieveRag, listRecallHistory } = setup(false);
    await flushPromises();
    await wrapper.find('header .kh-policy-settings').trigger('click');
    expect(wrapper.findComponent(RagPolicyEditor).props('modelValue').rerank.topN).toBe(9);
    listRecallHistory.mockResolvedValueOnce([{ id: 'h', query: 'question', hitCount: 1, at: 'now', method: 'VECTOR' }]);
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    await wrapper.find('.kh-history-row').trigger('click');
    await flushPromises();
    expect(retrieveRag).toHaveBeenCalledTimes(2);
    expect(retrieveRag.mock.calls[1][1].policy.rerank.topN).toBe(9);
    wrapper.unmount();
  });

  it('clears stale results on failure and shows an explicit no-match result on an empty successful run', async () => {
    const { wrapper, retrieveRag } = setup();
    await flushPromises();
    await wrapper.find('#kh-rag-query').setValue('question');
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    retrieveRag.mockRejectedValueOnce(new Error('Retrieval failed'));
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(wrapper.find('[role=alert]').text()).toContain('Retrieval failed');
    expect(wrapper.find('.kh-evidence').exists()).toBe(false);
    retrieveRag.mockResolvedValueOnce({ originalQuery: 'question', queryPlan: { queries: [] }, evidence: [], stageLatencyMillis: {} });
    await wrapper.find('.kh-query-actions .kh-primary').trigger('click');
    await flushPromises();
    expect(wrapper.find('.kh-results-column').text()).toContain('没有找到匹配片段');
    wrapper.unmount();
  });

  it('evaluates with the very same policy and does not claim success when saving fails', async () => {
    const { wrapper, policy, updateDataset, evaluateRetrieval } = setup();
    await flushPromises();
    await wrapper.find('.kh-operations .ui-collapsible-trigger').trigger('click');
    await flushPromises();
    await wrapper.find('.kh-operations .kh-primary').trigger('click');
    await flushPromises();
    expect(evaluateRetrieval).toHaveBeenCalledWith('ds', expect.objectContaining({ policy, topK: policy.rerank.topN }));
    await wrapper.find('header .kh-policy-settings').trigger('click');
    updateDataset.mockRejectedValueOnce(new Error('Save failed'));
    wrapper.findComponent(Modal).vm.$emit('ok');
    await flushPromises();
    expect(wrapper.findComponent(Modal).props('open')).toBe(true);
    expect(wrapper.find('[role=alert]').text()).toContain('Save failed');
    expect(message.success).not.toHaveBeenCalled();

    expect(wrapper.emitted('saved')).toBeUndefined();
    wrapper.unmount();
  });
});

it('allows activation of populated ready or retired versions only', async () => {
  const activateIndexVersion = vi.fn();
  const listIndexVersions = vi.fn().mockResolvedValue([
    { id: 'v1', version: 'v1', status: 'REBUILDING', documentCount: 1, segmentCount: 5 },
    { id: 'v2', version: 'v2', status: 'READY', documentCount: 1, segmentCount: 0 },
    { id: 'v3', version: 'v3', status: 'READY', documentCount: 1, segmentCount: 5 },
    { id: 'v4', version: 'v4', status: 'RETIRED', documentCount: 1, segmentCount: 5 },
  ]);
  const { wrapper } = setup(true, { activateIndexVersion, listIndexVersions });
  await flushPromises();
  await wrapper.get('.kh-operations .ui-collapsible-trigger').trigger('click');
  await flushPromises();
  const versions = wrapper.findAll('article.kh-row');
  expect(versions[0].find('button').exists()).toBe(false);
  expect(versions[1].get('button').attributes('disabled')).toBeDefined();
  await versions[2].get('button').trigger('click');
  await flushPromises();
  expect(activateIndexVersion).toHaveBeenCalledWith('ds', 'v3');
  expect(versions[3].get('button').text()).toContain('回退');
  wrapper.unmount();
});
