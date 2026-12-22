import { mount, flushPromises } from '@vue/test-utils';
import { h, ref } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import { TabPane, Tabs, Tag } from './Controls';
import { Sheet, SheetContent, SheetTitle } from '../shadcn/sheet';

describe('shared UI interactions', () => {
  it('renders the standalone navigation sheet above its overlay', async () => {
    const wrapper = mount(Sheet, {
      props: { open: true },
      slots: { default: () => h(SheetContent, { side: 'left', showClose: true, 'aria-describedby': undefined },
        () => h(SheetTitle, {}, () => '导航')) },
    });
    try {
      await flushPromises();
      const layer = (slot: string) => {
        const element = document.querySelector(`[data-slot="${slot}"]`);
        expect(element).toBeTruthy();
        return Number(element?.className.match(/\bz-\[?(\d+)/)?.[1]);
      };
      expect(layer('sheet-content')).toBeGreaterThan(layer('sheet-overlay'));
      expect(document.querySelector('[data-slot=sheet-close]')).toBeTruthy();
    } finally {
      wrapper.unmount();
    }
  });

  it('removing a tag does not activate its parent card', async () => {
    const open = vi.fn();
    const close = vi.fn();
    const wrapper = mount(() => h('div', { onClick: open }, [
      h(Tag, { color: 'success', closable: true, onClose: close }, () => '已连接'),
    ]));
    try {
      expect(wrapper.get('[data-slot=badge]').attributes('data-color')).toBe('green');
      await wrapper.get('[aria-label="移除"]').trigger('click');
      expect(close).toHaveBeenCalledOnce();
      expect(open).not.toHaveBeenCalled();
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps numeric keys and the active panel aligned when switching tabs', async () => {
    const current = ref<string | number>(1);
    const wrapper = mount(() => h(Tabs, {
      activeKey: current.value,
      'onUpdate:activeKey': (key: string | number) => { current.value = key; },
    }, () => [
      h(TabPane, { key: 1, tab: '表单' }, () => '输入与选择'),
      h(TabPane, { key: 2, tab: '卡片' }, () => '状态标签'),
    ]));
    try {
      await flushPromises();
      await wrapper.findAll('[role=tab]')[1]!.trigger('mousedown', { button: 0 });
      await flushPromises();
      expect(current.value).toBe(2);
      expect(wrapper.get('[role=tab][aria-selected=true]').text()).toBe('卡片');
      expect(wrapper.get('[role=tabpanel][data-state=active]').text()).toBe('状态标签');
    } finally {
      wrapper.unmount();
    }
  });
});
