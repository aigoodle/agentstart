import { shallowMount, flushPromises } from '@vue/test-utils';
import { VueFlow, type Edge, type Node, type NodeProps } from '@vue-flow/core';
import { createPinia } from 'pinia';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import FlowDesigner from './FlowDesigner.vue';
import { useWorkflowStore } from '../stores/workflow';
import { activeWorkflowCanvas } from './composables/canvas-focus';

const listPluginNodes = vi.hoisted(() => vi.fn(async (): Promise<any[]> => []));
vi.mock('../../client/vue', () => ({ useAgentStartClient: () => ({ workflows: { listPluginNodes } }) }));
let wrapper: ReturnType<typeof shallowMount>;
afterEach(() => { wrapper?.unmount(); activeWorkflowCanvas.value = undefined; });
const graph = (): { nodes: Node[]; edges: Edge[] } => (wrapper.vm as any).getFlowInfo();
async function setup() {
  const pinia = createPinia();
  wrapper = shallowMount(FlowDesigner, {
    props: { flowId: 'edge-delete-test' },
    global: { plugins: [pinia], stubs: { VueFlow: false } },
  });
  (wrapper.vm as any).reloadGraph({
    nodes: [
      { id: 'start', type: 'START', position: { x: 0, y: 0 }, data: {} },
      { id: 'end', type: 'END', position: { x: 400, y: 0 }, data: {} },
    ],
    edges: [{ id: 'route', source: 'start', target: 'end', type: 'custom' }],
  });
  await flushPromises();
  await wrapper.trigger('pointerdown');
  return { flow: wrapper.findComponent(VueFlow), store: useWorkflowStore(pinia) };
}
async function press(key: string, target: EventTarget = window, extra = {}) {
  target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...extra }));
  await nextTick();
  await flushPromises();
}

describe('工作流工具节点', () => {
  it('在画布选择工具调用后生成独立的 TOOL 节点和参数配置', async () => {
    const { flow } = await setup();
    const start = flow.vm.$slots['node-START']!({ id: 'start' } as NodeProps)[0];
    start.props!.onConnectionPlusClick({ stopPropagation() {}, target: flow.element }, 'start');
    await flushPromises();
    const item = wrapper.findAll('.wf-selector-node').find(row => row.text().includes('工具调用'))!;
    await item.trigger('click');
    await flushPromises();
    const tool = graph().nodes.find(node => node.type === 'TOOL')!;
    expect(tool.data).toMatchObject({ tool: '', args: {}, outputKey: 'result', output: [{ name: 'result', type: 'string' }] });
    expect(flow.vm.$slots['node-TOOL']).toBeDefined();
  });
});

describe('插件节点面板', () => {
  it('重新打开时从目录加载新入口，插入可直接执行的节点数据', async () => {
    const { flow } = await setup();
    listPluginNodes.mockResolvedValueOnce([{
      pluginId: 'tools.demo', pluginName: '示例插件', id: 'review', title: '素材检查',
      icon: 'connector', defaults: { mode: 'quick' },
      actions: [{ id: 'check', name: '检查', inputSchema: '{}' }, { id: 'inspect', name: '分析', inputSchema: '{}' }],
    }]);
    // 测试环境没有画布尺寸，通过 VueFlow 的开始节点插槽触发真实的加号回调。
    const start = flow.vm.$slots['node-START']!({ id: 'start' } as NodeProps)[0];
    start.props!.onConnectionPlusClick({ stopPropagation() {}, target: flow.element }, 'start');
    await flushPromises();
    const item = wrapper.findAll('.wf-selector-node').find(row => row.text().includes('素材检查'))!;
    expect(item.text()).toContain('2 项功能');
    await item.trigger('click');
    await flushPromises();
    const data = graph().nodes.find(node => node.type === 'CONNECTOR')!.data;
    expect(data).toMatchObject({
      workflowNodeId: 'review', provider: 'plugin', connectorId: 'tools.demo', actionId: 'check',
      connectorMode: 'CONNECTOR_ACTION', inputs: { mode: 'quick' }, connectionSource: 'DEFAULT',
    });
    expect(data).not.toHaveProperty('actions');
    expect(data).not.toHaveProperty('channelSource');
  });
});

describe('workflow connection deletion', () => {
  it.each(['Delete', 'Backspace'])('deletes a connection with %s without deleting the previously selected node, and supports undo/redo', async key => {
    const { flow, store } = await setup();
    flow.vm.$emit('nodeClick', { node: graph().nodes[1] });
    flow.vm.$emit('edgeClick', { edge: graph().edges.find(e => e.id === 'route') });
    await press(key);
    expect(graph().edges.map(e => e.id)).not.toContain('route');
    expect(graph().nodes.map(n => n.id)).toEqual(['start', 'end']);
    expect(store.graph.edges.map((e: Edge) => e.id)).not.toContain('route');
    await press('z', window, { ctrlKey: true });
    expect(graph().edges.map(e => e.id)).toContain('route');
    await press('z', window, { ctrlKey: true, shiftKey: true });
    expect(graph().edges.map(e => e.id)).not.toContain('route');
  });
  it('clears connection selection when a node or the pane is clicked', async () => {
    const { flow } = await setup();
    flow.vm.$emit('edgeClick', { edge: graph().edges[0] });
    flow.vm.$emit('nodeClick', { node: graph().nodes[0] });
    await press('Delete');
    expect(graph().edges).toHaveLength(1);
    flow.vm.$emit('edgeClick', { edge: graph().edges[0] });
    flow.vm.$emit('paneClick', {});
    await press('Delete');
    expect(graph().edges).toHaveLength(1);
  });
  it('ignores typing, inactive canvases and readonly mode', async () => {
    const { flow } = await setup();
    flow.vm.$emit('edgeClick', { edge: graph().edges[0] });
    const input = document.createElement('input');
    document.body.appendChild(input);
    await press('Backspace', input);
    input.remove();
    expect(graph().edges).toHaveLength(1);
    activeWorkflowCanvas.value = 'another-canvas';
    await press('Delete');
    expect(graph().edges).toHaveLength(1);
    activeWorkflowCanvas.value = 'edge-delete-test';
    await wrapper.setProps({ readonly: true });
    await press('Delete');
    expect(graph().edges).toHaveLength(1);
  });
});

describe('Agent handoff', () => {
  it('inserts one visible agent before END, forwards text and supports undo', async () => {
    await setup();
    const vm = wrapper.vm as any;
    vm.reloadGraph({
      nodes: [
        { id: 'start', type: 'START', position: { x: 0, y: 0 }, data: {} },
        { id: 'a', type: 'AGENT', position: { x: 350, y: 0 }, data: {} },
        { id: 'end', type: 'END', position: { x: 700, y: 0 }, data: {
          outputs: { answer: '{{#a.text#}}', custom: 'Result {{#a.text#}}' },
        } },
      ],
      edges: [{ id: 'first', source: 'start', target: 'a' }, { id: 'finish', source: 'a', target: 'end' }],
    });
    await flushPromises();
    vm.appendAgent({ source: 'a', mode: 'AUTO' });
    await flushPromises();
    const next = graph().nodes.find(node => node.data?.agentSource === 'AUTO')!;
    expect(next.data.userPrompt.text).toBe('{{#a.text#}}');
    expect(graph().edges.map(edge => [edge.source, edge.target])).toEqual([
      ['start', 'a'], ['a', next.id], [next.id, 'end'],
    ]);
    expect(graph().nodes.find(n => n.id === 'end')?.data.outputs).toEqual({
      answer: '{{#' + next.id + '.text#}}', custom: 'Result {{#a.text#}}',
    });
    vm.undo();
    await flushPromises();
    expect(graph().nodes.map(n => n.id)).toEqual(['start', 'a', 'end']);
    expect(graph().edges.map(e => e.id)).toContain('finish');
  });
});
