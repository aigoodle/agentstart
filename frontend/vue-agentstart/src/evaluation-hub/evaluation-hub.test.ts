import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AgentStartClient, EvalSet, EvalSetDraft } from '../client';
import EvaluationHubApp from './EvaluationHubApp.vue';
import { exampleSet } from './example';

const ModalStub = defineComponent({
  inheritAttrs: false,
  props: { open: Boolean, title: String, okText: String },
  emits: ['ok', 'cancel'],
  setup(props, { emit, slots }) {
    return () => props.open ? h('section', { role: 'dialog', 'aria-label': props.title }, [
      slots.default?.(),
      slots.footer?.() ?? [
        h('button', { onClick: () => emit('cancel') }, '取消'),
        h('button', { onClick: () => emit('ok') }, props.okText ?? '确定'),
      ],
    ]) : null;
  },
});

const cleanups: (() => void)[] = [];
afterEach(() => {
  cleanups.splice(0).forEach(cleanup => cleanup());
  vi.restoreAllMocks();
});

async function mountHub() {
  const sets: EvalSet[] = [];
  let finishSave!: () => void;
  const createSet = vi.fn((draft: EvalSetDraft) => new Promise<EvalSet>(resolve => {
    finishSave = () => {
      const set = {
        ...draft, id: 'set-1', revision: 1, versions: [], caseCount: draft.cases.length,
        createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z',
      };
      sets.push(set);
      resolve(set);
    };
  }));
  const evaluations = {
    createSet,
    listSets: vi.fn(async () => [...sets]),
    listRuns: vi.fn(async () => []),
  };
  const wrapper = mount(EvaluationHubApp, {
    props: { client: { evaluations } as unknown as AgentStartClient },
    global: { stubs: { AsModal: ModalStub } },
  });
  cleanups.push(() => wrapper.unmount());
  await flushPromises();

  const tabs = () => wrapper.get('nav[aria-label="评测工作区"]').findAll('button');
  async function open(label: string) {
    await wrapper.findAll('button').find(button => button.text() === label)!.trigger('click');
    expect(wrapper.findAll('[role="dialog"]')).toHaveLength(1);
    return wrapper.get('[role="dialog"][aria-label="新建评测集"]');
  }
  return { wrapper, open, tabs, createSet, finishSave: () => finishSave() };
}

describe('evaluation hub creation dialog', () => {
  it.each(['新建评测集', '创建空白评测集', '试用图书馆示例'])(
    'opens from %s and inserts exactly one saved set into the list',
    async entry => {
      const { wrapper, open, createSet, finishSave } = await mountHub();
      const modal = await open(entry);
      const name = modal.get<HTMLInputElement>('input[aria-label="评测集名称"]');
      const sample = entry === '试用图书馆示例' ? exampleSet() : undefined;
      expect(name.element.value).toBe(sample?.name ?? '');
      expect(createSet).not.toHaveBeenCalled();
      await name.setValue('借阅规则回归测试');
      const submit = modal.findAll('button').find(button => button.text() === '创建评测集')!;
      await submit.trigger('click');
      await submit.trigger('click');
      expect(createSet).toHaveBeenCalledTimes(1);
      expect(createSet).toHaveBeenCalledWith(expect.objectContaining({
        name: '借阅规则回归测试', cases: sample?.cases ?? [],
      }));
      finishSave();
      await flushPromises();
      expect(wrapper.find('[role="dialog"]').exists()).toBe(false);
      const rows = wrapper.get('table[aria-label="评测集列表"]').findAll('tbody tr');
      expect(rows).toHaveLength(1);
      expect(rows[0].text()).toContain('借阅规则回归测试');
      expect(createSet).toHaveBeenCalledTimes(1);
    },
  );

  it('cancels a pristine dialog without a discard prompt and preserves the selected report tab', async () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const { wrapper, open, tabs, createSet } = await mountHub();
    const pressed = () => tabs().map(tab => tab.attributes('aria-pressed'));
    expect(tabs().map(tab => tab.text())).toEqual([
      expect.stringContaining('评测集'), expect.stringContaining('实验与报告'),
    ]);
    expect(pressed()).toEqual(['true', 'false']);
    await tabs()[1].trigger('click');
    expect(pressed()).toEqual(['false', 'true']);
    const blank = await open('创建空白评测集');
    await blank.findAll('button').find(button => button.text() === '取消')!.trigger('click');
    expect(pressed()).toEqual(['false', 'true']);
    const modal = await open('新建评测集');
    await modal.findAll('button').find(button => button.text() === '取消')!.trigger('click');
    await flushPromises();
    expect(confirm).not.toHaveBeenCalled();
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false);
    expect(createSet).not.toHaveBeenCalled();
    expect(pressed()).toEqual(['false', 'true']);
    await tabs()[0].trigger('click');
    expect(pressed()).toEqual(['true', 'false']);
  });

  it('keeps edits until the user explicitly confirms discarding them', async () => {
    const { wrapper, open, createSet } = await mountHub();
    const modal = await open('创建空白评测集');
    const name = modal.get<HTMLInputElement>('input[aria-label="评测集名称"]');
    await name.setValue('临时用例');
    const cancel = modal.findAll('button').find(button => button.text() === '取消')!;
    const discard = () => wrapper.get('[role="dialog"][aria-label="放弃未保存的草稿？"]');
    await cancel.trigger('click');
    expect(wrapper.findAll('[role="dialog"]')).toHaveLength(2);
    await discard().findAll('button').find(button => button.text() === '取消')!.trigger('click');
    expect(wrapper.findAll('[role="dialog"]')).toHaveLength(1);
    expect(name.element.value).toBe('临时用例');
    await cancel.trigger('click');
    await discard().findAll('button').find(button => button.text() === '放弃修改')!.trigger('click');
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false);
    expect(createSet).not.toHaveBeenCalled();
    const fresh = await open('新建评测集');
    expect(fresh.get<HTMLInputElement>('input[aria-label="评测集名称"]').element.value).toBe('');
  });

  it('retains the draft and allows retrying a failed create request', async () => {
    const { wrapper, open, createSet, finishSave } = await mountHub();
    createSet.mockRejectedValueOnce(new Error('评测集保存失败'));
    const modal = await open('新建评测集');
    const name = modal.get<HTMLInputElement>('input[aria-label="评测集名称"]');
    await name.setValue('需要重试的草稿');
    const submit = modal.findAll('button').find(button => button.text() === '创建评测集')!;
    await submit.trigger('click');
    await flushPromises();
    expect(createSet).toHaveBeenCalledTimes(1);
    expect(wrapper.get('[role="dialog"]').text()).toContain('评测集保存失败');
    expect(wrapper.find('table[aria-label="评测集列表"]').exists()).toBe(false);
    expect(name.element.value).toBe('需要重试的草稿');
    await submit.trigger('click');
    expect(createSet).toHaveBeenCalledTimes(2);
    expect(createSet.mock.calls[1]).toEqual(createSet.mock.calls[0]);
    finishSave();
    await flushPromises();
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false);
    expect(wrapper.get('table[aria-label="评测集列表"]').text()).toContain('需要重试的草稿');
  });
});
