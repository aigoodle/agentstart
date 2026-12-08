import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { describe, expect, it } from 'vitest';
import { ToolOutlined } from '@ant-design/icons-vue';
import CatalogChooser from './CatalogChooser.vue';

const ModalStub = defineComponent({
  props: ['open'], emits: ['ok', 'update:open'],
  setup(props, { emit, slots }) {
    return () => props.open ? h('div', [slots.default?.(),
      h('button', { class: 'confirm', onClick: () => emit('ok') }, '确认'),
      h('button', { class: 'cancel', onClick: () => emit('update:open', false) }, '取消'),
    ]) : null;
  },
});
const items = [
  { id: 'one', name: '查询', category: 'system', description: '查询数据' },
  { id: 'two', name: '发送邮件', category: 'connector', description: '邮件通知' },
  { id: 'three', name: '搜索', category: 'system' },
];
function mountChooser() {
  return mount(CatalogChooser, {
    props: { open: true, title: '选择工具', noun: '工具', icon: ToolOutlined, items, selected: ['one'] },
    global: { stubs: { AsModal: ModalStub } },
  });
}
describe('CatalogChooser', () => {
  it('keeps selections across category and search filters and confirms all selected ids', async () => {
    const wrapper = mountChooser();
    expect(wrapper.get('[aria-label="查询"]').attributes('aria-checked')).toBe('true');
    await wrapper.findAll('[role="tab"]').find(tab => tab.text() === 'connector')!.trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(wrapper.findAll('.catalog-row')).toHaveLength(1);
    await wrapper.get('[aria-label="发送邮件"]').trigger('click');
    await wrapper.findAll('[role="tab"]').find(tab => tab.text() === '全部')!.trigger('keydown', { key: 'Enter' });
    await wrapper.get('input').setValue('搜索');
    expect(wrapper.findAll('.catalog-row')).toHaveLength(1);
    await wrapper.get('[aria-label="搜索"]').trigger('click');
    expect(wrapper.emitted('submit')).toBeUndefined();
    await wrapper.get('.confirm').trigger('click');
    expect(wrapper.emitted('submit')).toEqual([[['one', 'two', 'three']]]);
    wrapper.unmount();
  });
  it('discards draft changes on cancel and restores the saved selection on reopen', async () => {
    const wrapper = mountChooser();
    await wrapper.get('[aria-label="查询"]').trigger('click');
    await wrapper.get('.cancel').trigger('click');
    expect(wrapper.emitted('submit')).toBeUndefined();
    expect(wrapper.props('selected')).toEqual(['one']);
    await wrapper.setProps({ open: false });
    await wrapper.setProps({ open: true });
    expect(wrapper.get('[aria-label="查询"]').attributes('aria-checked')).toBe('true');
    wrapper.unmount();
  });
  it('prevents submitting a failed or loading catalog', async () => {
    const wrapper = mountChooser();
    await wrapper.setProps({ loading: true });
    await wrapper.get('.confirm').trigger('click');
    await wrapper.setProps({ loading: false, error: '加载失败' });
    await wrapper.get('.confirm').trigger('click');
    expect(wrapper.emitted('submit')).toBeUndefined();
    wrapper.unmount();
  });
});
