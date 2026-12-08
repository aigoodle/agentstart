import { mount, flushPromises } from '@vue/test-utils';
import { describe, it, expect, vi } from 'vitest';
import LogAnnotationPanel from './LogAnnotationPanel.vue';

describe('conversation execution logs', () => {
  it('loads app-scoped messages, node executions and model input/output into a modal', async () => {
    const api = {
      listConversations: vi.fn().mockResolvedValue([{ conversationId: 'conversation-1', firstMessage: 'question' }]),
      fetchHistory: vi.fn().mockResolvedValue([{ role: 'USER', content: 'question' }, { role: 'ASSISTANT', content: 'first answer second answer' }]),
      fetchConversationExecutions: vi.fn().mockResolvedValue([{ id: 'run-1', status: 'SUCCESS', stepsJson: JSON.stringify([{ nodeId: 'llm', title: '模型节点', nodeType: 'LLM', inputs: { query: 'question' }, outputs: { text: 'answer' }, elapsedMillis: 120 }]) }]),
      fetchConversationModelCalls: vi.fn().mockResolvedValue([{ id: 'call-1', model: 'test-model', promptTokens: 12, completionTokens: 3, totalTokens: 15, success: true, inputJson: '["request"]', outputJson: '["response"]' }]),
    };
    const wrapper = mount(LogAnnotationPanel, { props: { app: { id: 'app-1', name: 'App' }, api }, attachTo: document.body });
    try {
      await flushPromises();
      expect(wrapper.text()).toContain('conversation-1');
      expect(wrapper.text()).toContain('question');
      await wrapper.find('.log-annot-link').trigger('click'); await flushPromises();
      expect(api.fetchConversationExecutions).toHaveBeenCalledWith('app-1', 'conversation-1');
      expect(api.fetchConversationModelCalls).toHaveBeenCalledWith('app-1', 'conversation-1');
      const modal = document.querySelector('[role="dialog"]')!;
      expect(modal.textContent).toContain('first answer second answer');
      (modal.querySelectorAll('[role=tab]')[1] as HTMLElement).dispatchEvent(new MouseEvent('mousedown', { button: 0, bubbles: true })); await flushPromises();
      expect(modal.textContent).toContain('模型节点');
      (modal.querySelectorAll('[role=tab]')[2] as HTMLElement).dispatchEvent(new MouseEvent('mousedown', { button: 0, bubbles: true })); await flushPromises();
      expect(modal.querySelector('[aria-label="输入 12 / 输出 3 Token"]')).not.toBeNull();
      (modal.querySelector('.call-summary') as HTMLElement).click(); await flushPromises();
      expect(modal.textContent).toContain('request');
      expect(modal.textContent).toContain('response');
    } finally { wrapper.unmount(); }
  });
});
