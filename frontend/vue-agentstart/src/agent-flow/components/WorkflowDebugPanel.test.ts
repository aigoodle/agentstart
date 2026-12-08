import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import WorkflowDebugPanel from './WorkflowDebugPanel.vue';

function graph(enabled = true) {
  return { nodes: [{ id: '1', type: 'START', data: {
    variables: [], triggersEnabled: enabled,
    triggers: { type: 'connector', provider: 'native', channelId: 'wecom', connectionId: 'account-1' },
  } }] };
}
function setup(mode = 'one-shot', enabled = true) {
  const executeWorkflow = vi.fn().mockResolvedValue({ outputs: {} });
  const executeWorkflowStream = vi.fn().mockImplementation(async () => mode === 'one-shot' ? null : new Response(
    'event: workflow_finished\ndata: {"outputs":{}}\n\n', { headers: { 'content-type': 'text/event-stream' } },
  ));
  const wrapper = mount(WorkflowDebugPanel, { props: {
    graph: graph(enabled), variables: [{ name: 'custom', type: 'number', defaultValue: 5 }],
    executeWorkflow, executeWorkflowStream,
  } });
  return { wrapper, executeWorkflow, executeWorkflowStream };
}

// Exercise the actual popup and controls, including the payload handed to both transports.
describe('workflow connector debug parameters', () => {
  it.each(['one-shot', 'stream'])('shows complete nested node inputs and outputs via %s', async mode => {
    const inputs = { configuration: { userPrompt: { text: '{{#start.question#}}' } },
      variables: { start: { question: '完整输入内容'.repeat(2000), items: [{ count: 0, enabled: false, value: null }] } } };
    const outputs = { text: '完整输出内容'.repeat(2000), items: [1, 2, 3] };
    const step = { nodeId: 'llm', nodeType: 'LLM', inputs, outputs };
    const executeWorkflow = vi.fn().mockResolvedValue({ steps: [step], outputs });
    let streamController: ReadableStreamDefaultController<Uint8Array>;
    const stream = new ReadableStream<Uint8Array>({ start(controller) { streamController = controller; } });
    const executeWorkflowStream = vi.fn().mockResolvedValue(mode === 'stream'
      ? new Response(stream, { headers: { 'content-type': 'text/event-stream' } }) : null);
    const wrapper = mount(WorkflowDebugPanel, { props: { graph: graph(false), executeWorkflow, executeWorkflowStream } });
    const verifyDetails = async () => {
      await wrapper.get('.wdp-step-head').trigger('click');
      const blocks = wrapper.findAll('.wdp-step-detail pre');
      expect(JSON.parse(blocks[0].text())).toEqual(inputs);
      expect(JSON.parse(blocks[1].text())).toEqual(outputs);
      expect(wrapper.text()).not.toContain('当前执行接口未返回该节点输入');
    };
    try {
      await wrapper.get('.wdp-run').trigger('click');
      if (mode === 'stream') {
        streamController!.enqueue(new TextEncoder().encode(`event: node_finished\ndata: ${JSON.stringify({
          node_id: 'llm', node_type: 'LLM', inputs, outputs,
        })}\n\n`));
        await flushPromises();
        await verifyDetails(); // visible before the workflow finishes
        streamController!.enqueue(new TextEncoder().encode(`event: workflow_finished\ndata: ${JSON.stringify({ steps: [step], outputs })}\n\n`));
        streamController!.close();
      }
      await flushPromises();
      await verifyDetails();
    } finally { wrapper.unmount(); }
  });

  it.each(['one-shot', 'stream'])('edits individual fields and submits typed objects via %s', async mode => {
    const { wrapper, executeWorkflow, executeWorkflowStream } = setup(mode);
    try {
      expect(wrapper.find('.wdp-parameter-popup').exists()).toBe(false);
      await wrapper.get('.wdp-variables').trigger('click');
      expect(wrapper.get('[aria-label="triggers.connectionId"]').element).toHaveProperty('value', 'account-1');
      await wrapper.get('[aria-label="message.content"]').setValue('你好');
      await wrapper.get('[aria-label="message.senderId"]').setValue('sender-1');
      await wrapper.get('[aria-label="message.group"]').trigger('click');
      await wrapper.get('[aria-label="message.metadata"]').setValue('{"source":"debug"}');
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      const payload = executeWorkflowStream.mock.calls[0][0];
      expect(payload.inputs).toMatchObject({ custom: 5, message: { content: '你好', senderId: 'sender-1', group: true, metadata: { source: 'debug' } }, triggers: { type: 'connector', connectionId: 'account-1' } });
      expect(payload.data).toEqual(payload.inputs);
      expect(wrapper.find('.wdp-parameter-popup').exists()).toBe(false);
      if (mode === 'one-shot') expect(executeWorkflow).toHaveBeenCalledWith(payload);
      else expect(executeWorkflow).not.toHaveBeenCalled();
    } finally { wrapper.unmount(); }
  });

  it('round-trips bulk JSON and form edits without losing unknown nested fields', async () => {
    const { wrapper, executeWorkflow } = setup();
    try {
      await wrapper.get('.wdp-variables').trigger('click');
      await wrapper.get('[aria-label="message.content"]').setValue('draft');
      await wrapper.findAll('.wdp-parameter-tabs button')[1].trigger('click');
      const editor = wrapper.get('[aria-label="工作流参数 JSON"]');
      expect(JSON.parse((editor.element as HTMLTextAreaElement).value).message.content).toBe('draft');
      await editor.setValue(JSON.stringify({ custom: 0, message: { content: '粘贴', group: false, extension: { trace: 123 } }, triggers: { type: 'connector', connectionId: 'account-2' } }));
      await wrapper.findAll('.wdp-parameter-tabs button')[0].trigger('click');
      expect(wrapper.get('[aria-label="message.content"]').element).toHaveProperty('value', '粘贴');
      await wrapper.get('[aria-label="message.content"]').setValue('edited');
      await wrapper.get('[aria-label="收起调试参数"]').trigger('click');
      await wrapper.get('.wdp-variables').trigger('click');
      expect(wrapper.get('[aria-label="message.content"]').element).toHaveProperty('value', 'edited');
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ custom: 0, message: { content: 'edited', group: false, extension: { trace: 123 } }, triggers: { type: 'connector', connectionId: 'account-2' } });
    } finally { wrapper.unmount(); }
  });

  it.each([
    ['{bad', 'JSON'],
    ['[]', '对象'],
    ['{"message":[],"triggers":{}}', 'message'],
    ['{"message":{"group":"false"},"triggers":{}}', 'message.group'],
    ['{"message":{"content":42},"triggers":{}}', 'message.content'],
    ['{"message":{},"triggers":{},"typo":1}', 'typo'],
  ])('blocks invalid bulk JSON %s without overwriting form values', async (raw, error) => {
    const { wrapper, executeWorkflowStream } = setup();
    try {
      await wrapper.get('.wdp-variables').trigger('click');
      await wrapper.get('[aria-label="message.content"]').setValue('keep me');
      await wrapper.findAll('.wdp-parameter-tabs button')[1].trigger('click');
      await wrapper.get('[aria-label="工作流参数 JSON"]').setValue(raw);
      await wrapper.get('.wdp-run').trigger('click');
      expect(wrapper.get('.wdp-parameter-error').text()).toContain(error);
      expect(executeWorkflowStream).not.toHaveBeenCalled();
      await wrapper.get('.wdp-parameter-head button').trigger('click'); // reset also recovers invalid JSON
      expect(JSON.parse((wrapper.get('[aria-label="工作流参数 JSON"]').element as HTMLTextAreaElement).value).message.content).toBe('');
    } finally { wrapper.unmount(); }
  });

  it('validates JSON leaf types with field paths', async () => {
    const { wrapper, executeWorkflowStream } = setup();
    try {
      await wrapper.get('.wdp-variables').trigger('click');
      await wrapper.get('[aria-label="message.attachments"]').setValue('{}');
      await wrapper.get('.wdp-run').trigger('click');
      expect(wrapper.get('.wdp-parameter-error').text()).toContain('message.attachments');
      expect(executeWorkflowStream).not.toHaveBeenCalled();
    } finally { wrapper.unmount(); }
  });

  it('reacts to trigger changes and excludes removed trigger parameters', async () => {
    const { wrapper, executeWorkflow } = setup('one-shot', false);
    try {
      await wrapper.get('.wdp-variables').trigger('click');
      expect(wrapper.find('[aria-label="message.content"]').exists()).toBe(false);
      await wrapper.setProps({ graph: graph() });
      expect(wrapper.find('[aria-label="message.content"]').exists()).toBe(true);
      await wrapper.setProps({ graph: graph(false) });
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ custom: 5 });
    } finally { wrapper.unmount(); }
  });
});
