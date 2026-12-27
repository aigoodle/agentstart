import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import NodeConfigCard from '../NodeConfigCard.vue';
import VarInsertField from '../VarInsertField.vue';
import { createDraftCanvas, readDraftGraph } from '../utils/draftGraph';
import { validateWorkflowGraph } from '../utils/graph_validator';
import workflowUtils from '../utils/workflow_utils';

const graph = (data: any) => readDraftGraph(JSON.stringify({
  nodes: [{ id: 's', type: 'START', data: {} }, { id: 't', type: 'TOOL', data }, { id: 'e', type: 'END', data: {} }],
  edges: [{ source: 's', target: 't' }, { source: 't', target: 'e' }],
}));
const list = vi.fn(async () => [
  { name: 'search', mcpServerId: 'search-service', inputSchema: JSON.stringify({
    type: 'object', properties: { query: { type: 'string' }, limit: { type: 'integer' } }, required: ['query'],
  }) },
]);
async function open(data: any) {
  const wrapper = mount(NodeConfigCard, {
    props: { selectNode: { id: 't', type: 'TOOL', data } },
    global: { plugins: [createPinia()], provide: { [AgentStartClientKey as symbol]: { tools: { list } } } },
  });
  await flushPromises();
  await new Promise(resolve => setTimeout(resolve, 0));
  return wrapper;
}

describe('直接工具调用', () => {
  it('读取目录不修改草稿，参数可以选择上游变量，保留未知配置', async () => {
    const data = { tool: 'search', args: { query: '{{#sys.query#}}', extra: { a: false } }, custom: 7 };
    const wrapper = await open(data);
    try {
      expect(wrapper.emitted('dataChange')).toBeUndefined();
      expect(wrapper.get('select').text()).toContain('search-service');
      wrapper.findAllComponents(VarInsertField)[0].vm.$emit('update:modelValue', '{{#s.query#}}');
      await flushPromises();
      expect(wrapper.emitted('dataChange')?.at(-1)?.[0]).toMatchObject({
        data: { tool: 'search', args: { query: '{{#s.query#}}', extra: { a: false } }, custom: 7 },
      });
      expect(data.args.query).toBe('{{#sys.query#}}');
    } finally { wrapper.unmount(); }
  });
  it('显式选择工具，更新输出名称，不写入目录元数据', async () => {
    const wrapper = await open({ tool: '', args: {}, output: [{ name: 'result', type: 'string', extra: 1 }] });
    try {
      await wrapper.get('select').setValue('search');
      await wrapper.get('input[aria-label="输出变量名"]').setValue('items');
      expect(wrapper.emitted('dataChange')?.at(-1)?.[0]).toEqual({
        nodeId: 't', data: { tool: 'search', args: {}, outputKey: 'items', output: [{ name: 'items', type: 'string', extra: 1 }] },
      });
    } finally { wrapper.unmount(); }
  });
  it('未注册工具仍可回读，原生字段完整保留，输出可供下游选择', async () => {
    const data = { tool: 'offline', args: { items: ['a'], limit: 1, optional: null }, outputKey: 'lookup', extra: true };
    const canvas = createDraftCanvas(graph(data), type => type);
    expect(workflowUtils.getOutputList(canvas.nodes[1].data, 'TOOL')[0].name).toBe('lookup');
    expect(canvas.serialize(canvas.nodes, canvas.edges, {}).nodes[1].data).toEqual(data);
    const wrapper = await open(data);
    try {
      expect(wrapper.get('select').text()).toContain('offline');
      expect(wrapper.emitted('dataChange')).toBeUndefined();
    } finally { wrapper.unmount(); }
  });
  it('校验工具名、输入对象与可选的输出名称', () => {
    expect(validateWorkflowGraph(graph({ tool: 'search' }))).toEqual([]);
    expect(validateWorkflowGraph(graph({ tool: '', args: [], outputKey: '' })).map(issue => issue.code))
      .toEqual(['tool_required', 'invalid_tool_args', 'invalid_tool_output']);
  });
});
