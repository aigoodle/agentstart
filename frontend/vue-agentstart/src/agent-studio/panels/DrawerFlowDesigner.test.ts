import { flushPromises, shallowMount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { VueFlow } from '@vue-flow/core';
import DrawerFlowDesigner from './DrawerFlowDesigner.vue';
import AppDesignDrawer from '../components/AppDesignDrawer.vue';
import type { AgentEntity } from '../types';
import { createDraftCanvas, readDraftGraph } from '../../agent-flow/workflow/utils/draftGraph';
import { useWorkflowStore } from '../../agent-flow/stores/workflow';
import workflow from '../../agent-flow/workflow/utils/workflow_utils';
import digitalHuman from '../../../../../docs/digital-human-workflow.json';

vi.mock('../../client/vue', () => ({
  useAgentStartClient: () => ({ connectors: { list: async () => [] } }),
}));

let wrapper: ReturnType<typeof shallowMount>;
afterEach(() => { wrapper?.unmount(); vi.useRealTimers(); });

async function open(json: string) {
  const pinia = createPinia();
  const register = vi.fn();
  wrapper = shallowMount(DrawerFlowDesigner, {
    props: { appMode: 'chatflow', initialGraphJson: json, registerDesigner: register },
    global: {
      plugins: [pinia],
      stubs: { FlowDesigner: false, VueFlow: false },
    },
  });
  await flushPromises();
  return { instance: () => register.mock.lastCall?.[0], store: useWorkflowStore(pinia) };
}

describe('workflow designer draft loading', () => {
  it('round-trips the actual MCP digital human draft through Vue Flow and preserves edits', async () => {
    const { instance, store } = await open(JSON.stringify(digitalHuman));
    expect(instance()).toBeTruthy();
    const snapshot = () => JSON.parse(JSON.stringify(instance().getFlowInfo()));
    expect(snapshot().nodes).toEqual(digitalHuman.nodes);
    expect(snapshot().edges).toEqual(digitalHuman.edges);
    expect(store.getStartNode().id).toBe('start');
    expect(store.getNodeById('resolve')).toMatchObject({ type: 'CODE', data: { code_language: 'jexl' } });
    expect(workflow.getVariableLabel(['start', 'voice'])).toContain('配音音色');
    const flow = wrapper.findComponent(VueFlow);
    // Selection/hover styles must not become persisted configuration.
    flow.vm.$emit('nodeMouseEnter', { node: store.getNodeById('check') });
    instance().patchNodeData('resolve', { code: 'planner.struct' });
    await flushPromises();
    const edited = snapshot();
    const expected = structuredClone(digitalHuman);
    expected.nodes.find(node => node.id === 'resolve')!.data.code = 'planner.struct';
    expect(edited.nodes).toEqual(expected.nodes);
    expect(edited.edges).toEqual(expected.edges);
  });

  it('emits the original draft on local save, and blocks saving or publishing after an invalid reload', async () => {
    wrapper = shallowMount(AppDesignDrawer, {
      props: {
        open: true,
        app: { id: 'draft', mode: 'chatflow', name: '数字人视频生成', published: false } as AgentEntity,
        initialGraphJson: JSON.stringify(digitalHuman),
      },
      global: {
        plugins: [createPinia()],
        renderStubDefaultSlot: true,
        stubs: {
          AsDrawer: { template: '<section><slot name="extra" /><slot /></section>' },
          Button: { template: '<button><slot /></button>' },
          DrawerFlowDesigner: false, FlowDesigner: false, VueFlow: false,
        },
      },
    });
    await flushPromises();
    expect(wrapper.get('.dr-info-tags').text()).toBe('草稿');
    const button = (text: string) => wrapper.findAll('button').find(item => item.text() === text)!;
    await button('保存').trigger('click');
    const payload = wrapper.emitted('save')![0]![0] as { graphJson: string };
    const saved = JSON.parse(payload.graphJson);
    expect(saved.nodes).toEqual(digitalHuman.nodes);
    expect(saved.edges).toEqual(digitalHuman.edges);
    await wrapper.setProps({ initialGraphJson: '{"nodes":[],"edges":[]}' });
    await flushPromises();
    expect(button('保存').attributes('disabled')).toBeDefined();
    expect(wrapper.get('.dr-publish-btn').attributes('disabled')).toBeDefined();
    expect(wrapper.emitted('save')).toHaveLength(1);
    expect(wrapper.emitted('publish')).toBeUndefined();
  });

  it('keeps a delayed draft even if the empty initial mount scheduled a seed', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    const { instance } = await open('');
    await wrapper.setProps({ initialGraphJson: JSON.stringify(digitalHuman) });
    await vi.advanceTimersByTimeAsync(50);
    expect(instance().getFlowInfo().nodes.map((n: any) => n.id)).toEqual(digitalHuman.nodes.map(n => n.id));
  });

  it('blocks saving malformed data and recovers on a valid reload', async () => {
    const { instance } = await open('{');
    expect(instance()).toBeNull();
    expect(wrapper.get('[role=alert]').text()).toContain('暂停保存');
    await wrapper.setProps({ initialGraphJson: JSON.stringify(digitalHuman) });
    expect(instance()).toBeTruthy();
    await wrapper.setProps({ initialGraphJson: '{"nodes":[],"edges":[]}' });
    expect(instance()).toBeNull();
  });

  it('renders unpositioned legacy branches without persisting a conflicting empty cases array', () => {
    const graph = readDraftGraph(JSON.stringify({
      metadata: { version: 5 },
      nodes: [
        { id: 'start', type: 'start', title: '输入', data: { variables: [{ name: 'query' }] } },
        { id: 'choose', type: 'condition', data: {
          logicalOperator: 'or', conditions: [{ variable: 'start.query', operator: 'not_empty' }],
        } },
        { id: 'end', type: 'end', data: { output: [{ name: 'text', variableSelector: ['start', 'query'] }] } },
      ],
      edges: [
        { source: 'start', target: 'choose' },
        { source: 'choose', target: 'end', sourceHandle: 'true' },
        { source: 'choose', target: 'end', sourceHandle: 'false' },
      ],
    }));
    const canvas = createDraftCanvas(graph, type => type);
    expect(canvas.nodes[0].data.label).toBe('输入');
    expect(canvas.nodes[0].position.x).toBeLessThan(canvas.nodes[1].position.x);
    expect(canvas.nodes[1]).toMatchObject({ type: 'IF_ELSE', data: { cases: [{
      id: 'true', logicalOperator: 'or', conditions: [{ variableSelector: ['start', 'query'] }],
    }] } });
    expect(canvas.serialize(canvas.nodes, canvas.edges, {})).toMatchObject(graph);
    expect(canvas.serialize(canvas.nodes, canvas.edges, {}).nodes[1].data).not.toHaveProperty('cases');
    expect(workflow.getOperator('not_empty')).toBe('不为空');
  });
});
