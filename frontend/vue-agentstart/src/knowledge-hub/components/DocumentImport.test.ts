import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { defineComponent } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import type { DatasetDetailHub, ProcessRule } from '../types';
import CreateDatasetWizard from './CreateDatasetWizard.vue';
import DatasetDetailDrawer from './DatasetDetailDrawer.vue';
import DatasetSettingsPanel from './DatasetSettingsPanel.vue';
import DocumentChunksView from './DocumentChunksView.vue';
import DocumentTable from './DocumentTable.vue';
import { templateNames } from '../processRule';

const global = { stubs: {
  AsModal: defineComponent({ name: 'AsModal', props: ['open'], template: '<section v-if="open"><slot /><slot name="footer" /></section>' }),
  AsDrawer: defineComponent({ template: '<section><slot /></section>' }),
  DatasetSidebar: { inheritAttrs: false, template: '<div />' },
  DatasetBasicInfoModal: { inheritAttrs: false, template: '<div />' }, GroupedModelSelect: true,
} };
const file = (name: string) => new File(['content'], name);
const capabilities = { retrievalChannels: ['VECTOR'], queryStrategies: ['DIRECT'], fusionMethods: ['NONE'] };
function create(props = {}) {
  const createDataset = vi.fn().mockResolvedValue({ id: 'dataset' });
  const uploadDocument = vi.fn().mockResolvedValue({ id: 'doc', status: 'PROCESSING' });
  const previewChunks = vi.fn().mockResolvedValue({ chunks: [], totalChunks: 0 });
  const wrapper = mount(CreateDatasetWizard, {
    global,
    props: {
      open: true, embeddingModels: [{ id: 'embed', label: 'Embedding' }],
      createDataset, uploadDocument, previewChunks, getRagCapabilities: vi.fn().mockResolvedValue(capabilities),
      ...props,
    },
  });
  return { wrapper, createDataset, uploadDocument, previewChunks };
}

async function click(wrapper: VueWrapper, text: string) {
  const button = wrapper.findAll('button').find(b => b.text() === text);
  if (!button) throw new Error('未找到按钮 ' + text);
  await button.trigger('click');
  await flushPromises();
}
async function next(wrapper: VueWrapper, files = [file('a.txt')]) {
  await wrapper.get('.kh-dropzone').trigger('drop', { dataTransfer: { files } });
  await click(wrapper, '下一步');
}

describe('document import', () => {
  it('waits for creation, posts a compatible vector policy and retries only the failed file', async () => {
    const { wrapper, createDataset, uploadDocument } = create();
    let resolve!: (result: { id: string }) => void;
    createDataset.mockReturnValueOnce(new Promise(done => { resolve = done; }));
    uploadDocument.mockRejectedValueOnce(new Error('上传被拒绝'));
    await next(wrapper, [file('one.md'), file('two.md')]);
    expect(wrapper.text()).not.toContain('全文检索');
    await click(wrapper, '保存并处理');
    expect(wrapper.text()).not.toContain('知识库已创建');
    expect(uploadDocument).not.toHaveBeenCalled();
    expect(createDataset.mock.calls[0][0]).toMatchObject({
      name: 'one', embeddingModelId: 'embed',
      processRule: { template: 'STRUCTURE_AWARE', ocrEnabled: false },
      retrievalConfig: { method: 'VECTOR', ragPolicy: { retrieval: { channels: ['VECTOR'] } } },
    });
    resolve({ id: 'ds1' });
    await flushPromises();
    expect(wrapper.text()).toContain('上传被拒绝');
    expect(wrapper.text()).toContain('已提交 1 / 2');
    expect(wrapper.text()).not.toContain('可检索');
    await click(wrapper, '重试');
    expect(createDataset).toHaveBeenCalledTimes(1);
    expect(uploadDocument.mock.calls.map(([id, doc]) => [id, doc.name])).toEqual([
      ['ds1', 'one.md'], ['ds1', 'two.md'], ['ds1', 'one.md'],
    ]);
    expect(wrapper.text()).toContain('已提交 2 / 2');
    await click(wrapper, '前往文档');
    expect(wrapper.emitted('finished')).toEqual([['ds1']]);
    wrapper.unmount();
  });

  it('uses a single rule for preview, creation and upload and keeps paid OCR out of preview', async () => {
    const { wrapper, createDataset, uploadDocument, previewChunks } = create();
    await next(wrapper);
    await click(wrapper, '预览分段');
    expect(previewChunks.mock.calls[0][1].template).toBe('STRUCTURE_AWARE');
    await wrapper.get('.kh-rule select').setValue('PARENT_CHILD');
    await wrapper.get('[aria-label="分段长度"]').setValue('128');
    await wrapper.get('[aria-label="父块分隔符"]').setValue('##');
    await wrapper.get('[aria-label="分隔符"]').setValue('\\n\n。');
    await wrapper.findAll('.kh-check input').at(-1)!.setValue(true);
    await click(wrapper, '预览分段');
    await click(wrapper, '保存并处理');
    const rule = createDataset.mock.calls[0][0].processRule;
    expect(rule).toMatchObject({ template: 'PARENT_CHILD', chunkTokens: 128, overlapTokens: 0,
      parentSeparators: ['##'], separators: ['\n', '。'], ocrEnabled: true });
    expect(previewChunks.mock.calls[1][1]).toEqual({ ...rule, ocrEnabled: false });
    expect(uploadDocument.mock.calls[0][2]).toEqual(rule);
    wrapper.unmount();
  });

  it('reports skipped files and keeps the form open when creation fails', async () => {
    const { wrapper, createDataset, uploadDocument } = create();
    createDataset.mockRejectedValueOnce(new Error('创建失败'));
    await wrapper.get('.kh-dropzone').trigger('drop', { dataTransfer: { files: [
      new File([], 'empty.txt'), { name: 'big.pdf', size: 16 * 1024 * 1024 },
      ...Array.from({ length: 6 }, (_, i) => file(i + '.txt')),
    ] } });
    expect(wrapper.get('[role=alert]').text()).toMatch(/empty.txt.*big.pdf.*5.txt/);
    await click(wrapper, '下一步');
    await click(wrapper, '保存并处理');
    expect(wrapper.text()).toContain('创建失败');
    expect(wrapper.text()).not.toContain('知识库已创建');
    expect(uploadDocument).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('accepts PNG, JPEG, CSV and TSV, and allows an empty local preview with OCR enabled', async () => {
    const { wrapper, createDataset, uploadDocument, previewChunks } = create();
    await next(wrapper, ['scan.PNG', 'photo.jpeg', 'data.csv', 'data.tsv'].map(file));
    expect(wrapper.get('[role=alert]').text()).toContain('请勾选 OCR');
    await wrapper.findAll('.kh-check input').at(-1)!.setValue(true);
    await click(wrapper, '预览分段');
    expect(previewChunks.mock.calls[0][1].ocrEnabled).toBe(false);
    expect(wrapper.text()).toContain('预览不含 OCR');
    expect(wrapper.text()).toContain('共 0 段');
    await click(wrapper, '保存并处理');
    expect(createDataset).toHaveBeenCalledTimes(1);
    expect(uploadDocument).toHaveBeenCalledTimes(4);
    expect(uploadDocument.mock.calls.every(c => c[2].ocrEnabled)).toBe(true);
    wrapper.unmount();
  });

  it('retries a failed persisted document in place and displays its server diagnostic', async () => {
    const reparseDocument = vi.fn().mockResolvedValue({ id: 'doc1', status: 'AVAILABLE', enabled: true });
    const { wrapper, createDataset, uploadDocument } = create({ reparseDocument });
    uploadDocument.mockResolvedValueOnce({ id: 'doc1', status: 'FAILED', errorMessage: '未配置 OCR 连接' });
    await next(wrapper);
    await click(wrapper, '保存并处理');
    expect(wrapper.text()).toContain('未配置 OCR 连接');
    await click(wrapper, '重试');
    expect(reparseDocument).toHaveBeenCalledWith('dataset', 'doc1');
    expect(createDataset).toHaveBeenCalledTimes(1);
    expect(uploadDocument).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).toContain('可检索');
    wrapper.unmount();
  });

  it('keeps multi-channel recall in ragPolicy only', async () => {
    const getRagCapabilities = vi.fn().mockResolvedValue({
      ...capabilities, retrievalChannels: ['VECTOR', 'SPARSE'], fusionMethods: ['NONE', 'RRF'],
    });
    const { wrapper, createDataset } = create({ getRagCapabilities });
    await next(wrapper);
    await wrapper.findAll('.rag-channel input')[1].setValue(true);
    await click(wrapper, '保存并处理');
    expect(createDataset.mock.calls[0][0].retrievalConfig).toMatchObject({
      method: 'VECTOR', ragPolicy: { retrieval: { channels: ['VECTOR', 'SPARSE'] }, fusion: { method: 'RRF' } },
    });
    wrapper.unmount();
  });
});

function drawer(rule: ProcessRule) {
  const dataset = { id: 'ds', name: '库存', embeddingModelId: 'e', processRuleJson: JSON.stringify(rule) };
  const updateDataset = vi.fn().mockResolvedValue(dataset);
  const uploadDocument = vi.fn().mockResolvedValue({ id: 'doc', status: 'PROCESSING' });
  const hub = { loadDataset: vi.fn().mockResolvedValue(dataset), updateDataset, uploadDocument,
    listDocuments: vi.fn().mockResolvedValue([]), listEmbeddingModels: vi.fn().mockResolvedValue([]),
  } as unknown as DatasetDetailHub;
  const wrapper = mount(DatasetDetailDrawer, { props: { open: true, datasetId: 'ds', hub }, global });
  return { wrapper, updateDataset, uploadDocument };
}

describe('adding to an existing dataset', () => {
  it.each(Object.keys(templateNames) as Array<keyof typeof templateNames>)('preserves %s and avoids updating the dataset', async template => {
    const rule = { template, chunkTokens: 300, overlapTokens: 0, separators: ['@@'] };
    const { wrapper, uploadDocument, updateDataset } = drawer(rule);
    await flushPromises();
    wrapper.getComponent(DocumentTable).vm.$emit('add-file');
    await flushPromises();
    await next(wrapper);
    await click(wrapper, '保存并处理');
    expect(updateDataset).not.toHaveBeenCalled();
    expect(uploadDocument.mock.calls[0][2]).toMatchObject(rule);
    wrapper.unmount();
  });
  it('persists batch edits only after explicit opt-in', async () => {
    const { wrapper, uploadDocument, updateDataset } = drawer({ template: 'PARENT_CHILD' });
    await flushPromises();
    wrapper.getComponent(DocumentTable).vm.$emit('add-file');
    await flushPromises();
    await next(wrapper);
    await wrapper.get('[aria-label="分段长度"]').setValue('128');
    await wrapper.get('.kh-default input').setValue(true);
    await click(wrapper, '保存并处理');
    const processRule = uploadDocument.mock.calls[0][2];
    expect(processRule.chunkTokens).toBe(128);
    expect(updateDataset).toHaveBeenCalledWith('ds', { processRule });
    wrapper.unmount();
  });
  it('retains the original rule when saving settings and allows explicit OCR opt-in', async () => {
    const processRule: ProcessRule = { template: 'MARKDOWN', separators: ['##'], ocrEnabled: false };
    const wrapper = mount(DatasetSettingsPanel, { global, props: { dataset: { id: 'ds', name: '库存', processRule },
      retrievalManagedExternally: true, documentCount: 1 } });
    await wrapper.findAll('.kh-check input').at(-1)!.setValue(true);
    await click(wrapper, '保存');
    expect(wrapper.emitted('save')![0][0]).toMatchObject({ processRule: { ...processRule, ocrEnabled: true } });
    expect(processRule.ocrEnabled).toBe(false);
    wrapper.unmount();
  });
});

it('reaches page 11 of 201 segments', async () => {
  const wrapper = mount(DocumentChunksView, { props: { documentName: 'abc', documentEnabled: true, page: 10,
    pageSize: 20, total: 201, chunks: [] } });
  expect(wrapper.get('.kh-pager-page').text()).toBe('10 / 11');
  await wrapper.findAll('.kh-pager-btn')[1].trigger('click');
  expect(wrapper.emitted('update:page')).toEqual([[11]]);
  wrapper.unmount();
});

it('paginates the actual document list and exposes the backend failure message', async () => {
  const documents = Array.from({ length: 11 }, (_, i) => ({
    id: String(i), name: 'file-' + i, status: 'FAILED' as const, enabled: true, errorMessage: '错误 ' + i,
  }));
  const wrapper = mount(DocumentTable, { props: { documents } });
  expect(wrapper.findAll('.kh-doctab-row')).toHaveLength(10);
  await wrapper.findAll('.kh-doctab-pager button')[1].trigger('click');
  expect(wrapper.findAll('.kh-doctab-row')).toHaveLength(1);
  expect(wrapper.get('[role=alert]').text()).toBe('错误 10');
  await wrapper.findAll('.kh-pager-sizes button')[1].trigger('click');
  expect(wrapper.findAll('.kh-doctab-row')).toHaveLength(11);
  wrapper.unmount();
});

it('shows parsed OCR source, page and warnings through the drawer', async () => {
  const getParsedDocument = vi.fn().mockResolvedValue({
    filename: 'scan.pdf', parser: 'pdf', warnings: ['请核对型号'],
    blocks: [{ type: 'PARAGRAPH', page: 2, text: '型号码 123', index: 1, metadata: { ocr: true } }],
  });
  const { wrapper } = drawer({ template: 'QA' });
  await flushPromises();
  wrapper.props('hub').getParsedDocument = getParsedDocument;
  wrapper.getComponent(DocumentTable).vm.$emit('view-parsed', {
    id: 'doc-2', name: 'scan.pdf', status: 'AVAILABLE', enabled: true, pageCount: 4,
  });
  await flushPromises();
  expect(getParsedDocument).toHaveBeenCalledWith('ds', 'doc-2');
  const text = wrapper.get('.kh-parsed-panel').text();
  expect(text).toContain('4 页');
  expect(text).toContain('请核对型号');
  expect(text).toContain('第 2 页 · OCR 识别');
  wrapper.unmount();
});

it('warns about protected manual changes and keeps reparse failures visible', async () => {
  const { wrapper } = drawer({ template: 'QA' });
  await flushPromises();
  const reparse = vi.fn().mockRejectedValueOnce(new Error('存在人工修改的分段，拒绝覆盖'))
    .mockResolvedValueOnce({ status: 'FAILED', errorMessage: 'OCR 插件未配置' });
  wrapper.props('hub').reparseDocument = reparse;
  wrapper.getComponent(DocumentTable).vm.$emit('reparse', {
    id: 'edited', name: '指南.pdf', status: 'AVAILABLE', enabled: true,
  });
  await flushPromises();
  expect(wrapper.text()).toContain('手动编辑、停用、添加或删除分段');
  expect(reparse).not.toHaveBeenCalled();
  const modal = wrapper.findAllComponents({ name: 'AsModal' }).find(item => item.text().includes('拒绝覆盖'))!;
  modal.vm.$emit('ok');
  modal.vm.$emit('ok');
  await flushPromises();
  expect(reparse).toHaveBeenCalledTimes(1);
  expect(wrapper.get('[role=alert]').text()).toContain('存在人工修改');
  modal.vm.$emit('ok');
  await flushPromises();
  expect(wrapper.get('[role=alert]').text()).toContain('OCR 插件未配置');
  wrapper.unmount();
});
