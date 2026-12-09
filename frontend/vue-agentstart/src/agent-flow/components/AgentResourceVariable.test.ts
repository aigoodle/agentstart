import { mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { describe, expect, it } from 'vitest';
import AgentResourceVariable from './AgentResourceVariable.vue';
import VarSelectField from '../workflow/VarSelectField.vue';
import PromptEditorTagPanel from './PromptEditorTagPanel.vue';

describe('Agent resource variable', () => {
  it('selects and clears a workflow parameter from the dashed plus control', async () => {
    const wrapper = mount(AgentResourceVariable, {
      props: { nodeId: 'agent', noun: 'Skill' },
      global: { plugins: [createPinia()], stubs: { PromptEditorTagPanel: true } },
    });
    expect(wrapper.text()).toContain('＋');
    await wrapper.get('.wf-vsf').trigger('click');
    const panel = wrapper.getComponent(PromptEditorTagPanel);
    expect(panel.props('show')).toBe(true);
    panel.vm.$emit('select', ['start', 'skills']);
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual(['{{#start.skills#}}']);
    await wrapper.setProps({ modelValue: '{{#start.skills#}}' });
    expect(wrapper.getComponent(VarSelectField).props('modelValue')).toBe('{{#start.skills#}}');
    await wrapper.get('.wf-vsf-pill-close').trigger('click');
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual(['']);
  });
});
