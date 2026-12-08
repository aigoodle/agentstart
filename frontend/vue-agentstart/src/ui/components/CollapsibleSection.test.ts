import { mount, flushPromises } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import CollapsibleSection from './CollapsibleSection.vue';

describe('shared collapsible sections', () => {
  it('supports an initially open uncontrolled section and toggles its content', async () => {
    const wrapper = mount(CollapsibleSection, { props: { title: '详情', defaultOpen: true }, slots: { default: '<p>内容</p>' } });
    expect(wrapper.get('button').attributes('aria-expanded')).toBe('true');
    expect(wrapper.text()).toContain('内容');
    await wrapper.get('button').trigger('click');
    await flushPromises();
    expect(wrapper.get('button').attributes('aria-expanded')).toBe('false');
    expect(wrapper.emitted('update:open')?.[0]).toEqual([false]);
    await wrapper.get('button').trigger('click');
    await flushPromises();
    expect(wrapper.get('button').attributes('aria-expanded')).toBe('true');
    wrapper.unmount();
  });

  it('keeps controlled sections closed until the parent updates their state', async () => {
    const wrapper = mount(CollapsibleSection, { props: { title: '按需加载', open: false }, slots: { default: '<p>详情内容</p>', preview: '<p>摘要</p>' } });
    expect(wrapper.text()).toContain('摘要');
    expect(wrapper.find('.ui-collapsible-body').exists()).toBe(false);
    await wrapper.get('button').trigger('click');
    expect(wrapper.emitted('update:open')?.[0]).toEqual([true]);
    await wrapper.setProps({ open: true });
    await flushPromises();
    expect(wrapper.text()).toContain('详情内容');
    expect(wrapper.get('button').attributes('aria-controls')).toBeTruthy();
    expect(wrapper.find('.ui-collapsible-chevron').exists()).toBe(true);
    wrapper.unmount();
  });
});
