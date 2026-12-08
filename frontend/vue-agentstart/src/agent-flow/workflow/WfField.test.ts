import { mount, flushPromises } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import WfField from './WfField.vue';

describe('workflow collapsible fields', () => {
  it('keeps the configured default fold and reveals the form through the trigger', async () => {
    const wrapper = mount(WfField, { props: { title: '高级参数', foldable: true, defaultFold: true, required: true, warning: true }, slots: { default: '<input aria-label="温度" />', hint: '提示内容' } });
    expect(wrapper.get('.ui-collapsible-trigger').attributes('aria-expanded')).toBe('false');
    expect(wrapper.find('input').exists()).toBe(false);
    expect(wrapper.find('.wf-field-required').exists()).toBe(true);
    expect(wrapper.find('.wf-field-warning-dot').exists()).toBe(true);
    await wrapper.get('.ui-collapsible-trigger').trigger('click');
    await flushPromises();
    expect(wrapper.find('input').exists()).toBe(true);
    expect(wrapper.text()).toContain('提示内容');
    wrapper.unmount();
  });
  it('keeps header actions outside the toggle button without changing the folded state', async () => {
    const wrapper = mount(WfField, { props: { title: 'Headers', foldable: true, defaultFold: true }, slots: { operations: '<button class="add-header">添加</button>', default: '<input />' } });
    expect(wrapper.find('.ui-collapsible-trigger button').exists()).toBe(false);
    await wrapper.get('.add-header').trigger('click');
    expect(wrapper.get('.ui-collapsible-trigger').attributes('aria-expanded')).toBe('false');
    wrapper.unmount();
  });
  it('keeps plain inline fields and initially expanded fields working', () => {
    const plain = mount(WfField, { props: { title: '模型', inline: true }, slots: { default: '<input />' } });
    expect(plain.classes()).toContain('wf-field-inline');
    expect(plain.find('.ui-collapsible-trigger').exists()).toBe(false);
    expect(plain.find('input').exists()).toBe(true);
    const expanded = mount(WfField, { props: { title: '参数', foldable: true }, slots: { default: '<input />' } });
    expect(expanded.get('.ui-collapsible-trigger').attributes('aria-expanded')).toBe('true');
    expect(expanded.find('input').exists()).toBe(true);
    plain.unmount(); expanded.unmount();
  });
});
