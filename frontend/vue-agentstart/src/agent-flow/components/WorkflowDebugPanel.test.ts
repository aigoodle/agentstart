import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import WorkflowDebugPanel from './WorkflowDebugPanel.vue';

function graph(enabled = true) {
  return { nodes: [{ id: '1', type: 'START', data: {
    triggersEnabled: enabled,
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
  it('shows video heartbeat progress while the stream remains open and only finishes on the terminal event', async () => {
    let stream: ReadableStreamDefaultController<Uint8Array>;
    const wrapper = mount(WorkflowDebugPanel, { props: { graph: graph(false),
      executeWorkflow: vi.fn(), executeWorkflowStream: async () => new Response(new ReadableStream({ start(controller) { stream = controller; } }),
        { headers: { 'content-type': 'text/event-stream' } }),
    } });
    try {
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      stream!.enqueue(new TextEncoder().encode('event: node_progress\ndata: {"run_id":"run-video","task_id":"video-1","status":"RUNNING","message":"视频生成中"}\n\n'));
      await flushPromises();
      expect(wrapper.text()).toContain('视频生成中');
      expect(wrapper.text()).toContain('video-1');
      expect(wrapper.find('.wdp-step-pending').exists()).toBe(true);
      stream!.enqueue(new TextEncoder().encode('event: workflow_finished\ndata: {"status":"SUCCEEDED","outputs":{"videoUrl":"https://media.example/v.mp4"}}\n\n'));
      stream!.close();
      await flushPromises();
      expect(wrapper.find('.wdp-step-pending').exists()).toBe(false);
    } finally { wrapper.unmount(); }
  });

  it('always exposes input parameters and submits query without custom START variables', async () => {
    const executeWorkflow = vi.fn().mockResolvedValue({ outputs: {} });
    const wrapper = mount(WorkflowDebugPanel, { props: {
      graph: { nodes: [{ id: '1', type: 'START', data: { variables: [] } }] },
      executeWorkflow, executeWorkflowStream: async () => null,
    } });
    try {
      expect(wrapper.get('.wdp-variables').text()).toContain('输入参数');
      expect(wrapper.text()).not.toContain('开始节点未定义输入参数');
      await wrapper.get('[aria-label="query"]').setValue('生成一张山水画');
      await wrapper.get('[aria-label="收起调试参数"]').trigger('click');
      await wrapper.get('.wdp-variables').trigger('click');
      expect(wrapper.get('[aria-label="query"]').element).toHaveProperty('value', '生成一张山水画');
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ query: '生成一张山水画' });
    } finally { wrapper.unmount(); }
  });

  it.each(['one-shot', 'stream'])('reads START parameters without caller metadata and sends edited values via %s', async mode => {
    const executeWorkflow = vi.fn().mockResolvedValue({ outputs: {} });
    const executeWorkflowStream = vi.fn().mockResolvedValue(mode === 'stream'
      ? new Response('event: workflow_finished\ndata: {"outputs":{}}\n\n', { headers: { 'content-type': 'text/event-stream' } }) : null);
    const wrapper = mount(WorkflowDebugPanel, { props: {
      graph: { nodes: [{ id: 'start', type: 'start', data: { variables: [
        { name: 'question', type: 'STRING', required: true },
        { name: 'count', type: 'NUMBER', value: 3 },
        { name: 'enabled', type: 'BOOLEAN', defaultValue: false },
        { name: 'config', type: 'OBJECT', defaultValue: '{"title":"默认标题","extra":1}', children: [{ name: 'title', type: 'string' }] },
        { name: 'items', type: 'ARRAY', defaultValue: [1, 2] },
      ] } }] }, executeWorkflow, executeWorkflowStream,
    } });
    try {
      expect(wrapper.get('.wdp-parameter-popup').isVisible()).toBe(true);
      await wrapper.get('.wdp-run').trigger('click');
      expect(wrapper.get('.wdp-parameter-error').text()).toContain('question');
      expect(executeWorkflowStream).not.toHaveBeenCalled();
      expect(wrapper.get('[aria-label="config.title"]').element).toHaveProperty('value', '默认标题');
      await wrapper.get('[aria-label="question"]').setValue('工作流输入内容');
      await wrapper.get('[aria-label="count"]').setValue('0');
      await wrapper.get('[aria-label="config.title"]').setValue('修改标题');
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      const payload = executeWorkflowStream.mock.calls[0][0];
      expect(payload.inputs).toEqual({ query: '', question: '工作流输入内容', count: 0, enabled: false, config: { title: '修改标题', extra: 1 }, items: [1, 2] });
      expect(payload.data).toEqual(payload.inputs);
      if (mode === 'one-shot') expect(executeWorkflow).toHaveBeenCalledWith(payload);
    } finally { wrapper.unmount(); }
  });

  it('uses current START definitions over stale caller parameters', async () => {
    const { wrapper, executeWorkflow } = setup('one-shot', false);
    try {
      await wrapper.setProps({ graph: { nodes: [{ id: 'start', type: 'START', data: {
        variables: [{ name: 'updated', type: 'string', defaultValue: '新参数' }],
      } }] } });
      expect(wrapper.find('[aria-label="custom"]').exists()).toBe(false);
      expect(wrapper.get('[aria-label="updated"]').element).toHaveProperty('value', '新参数');
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ query: '', updated: '新参数' });
    } finally { wrapper.unmount(); }
  });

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
      expect(wrapper.find('.wdp-parameter-popup').exists()).toBe(true);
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
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ query: undefined, custom: 0, message: { content: 'edited', group: false, extension: { trace: 123 } }, triggers: { type: 'connector', connectionId: 'account-2' } });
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
      await wrapper.get('[aria-label="message.attachments"]').setValue('{}');
      await wrapper.get('.wdp-run').trigger('click');
      expect(wrapper.get('.wdp-parameter-error').text()).toContain('message.attachments');
      expect(executeWorkflowStream).not.toHaveBeenCalled();
    } finally { wrapper.unmount(); }
  });

  it('reacts to trigger changes and excludes removed trigger parameters', async () => {
    const { wrapper, executeWorkflow } = setup('one-shot', false);
    try {
      expect(wrapper.find('[aria-label="message.content"]').exists()).toBe(false);
      await wrapper.setProps({ graph: graph() });
      expect(wrapper.find('[aria-label="message.content"]').exists()).toBe(true);
      await wrapper.setProps({ graph: graph(false) });
      await wrapper.get('.wdp-run').trigger('click');
      await flushPromises();
      expect(executeWorkflow.mock.calls[0][0].inputs).toEqual({ query: '', custom: 5 });
    } finally { wrapper.unmount(); }
  });
});
