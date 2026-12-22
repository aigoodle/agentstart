import { mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import AnswerNodeCard from './AnswerNodeCard.vue';
import { Switch } from '../../../ui';

describe('answer node memory setting', () => {
  it('defaults legacy nodes to enabled and persists an explicit opt-out', async () => {
    const form = reactive<{ answer: string; recordToMemory?: boolean }>({ answer: '生成结果' });
    const wrapper = mount(AnswerNodeCard, {
      props: { modelValue: form },
      global: { stubs: { PromptEditor: true } },
    });
    const toggle = wrapper.findComponent(Switch);
    expect(toggle.props('checked')).toBe(true);
    toggle.vm.$emit('update:checked', false);
    await wrapper.vm.$nextTick();
    expect(form.recordToMemory).toBe(false);
    expect(toggle.props('checked')).toBe(false);
    expect(form.answer).toBe('生成结果');
    wrapper.unmount();
    const reloaded = mount(AnswerNodeCard, {
      props: { modelValue: JSON.parse(JSON.stringify(form)) },
      global: { stubs: { PromptEditor: true } },
    });
    expect(reloaded.findComponent(Switch).props('checked')).toBe(false);
    reloaded.unmount();
  });
});
