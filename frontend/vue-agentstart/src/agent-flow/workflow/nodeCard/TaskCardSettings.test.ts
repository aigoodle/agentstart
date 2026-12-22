import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import { createDraftCanvas, readDraftGraph } from '../utils/draftGraph';
import ConnectorNodeCard from './ConnectorNodeCard.vue';
import VideoGenerationNodeCard from './VideoGenerationNodeCard.vue';
import TaskCardSettings from './TaskCardSettings.vue';
import digitalHuman from '../../../../../../docs/digital-human-workflow.json';

const globalOptions = () => ({
  plugins: [createPinia()],
  provide: { [AgentStartClientKey as symbol]: {
    raw: async () => Response.json({ digitalHuman: { nativeSpeech: true, fixedVoice: false, minSeconds: 4, maxSeconds: 12 } }),
    connectors: {
    list: async () => [], listInstallations: async () => [], listConnections: async () => [],
  } } },
  stubs: { WorkflowModelPicker: true, PromptEditor: true, OutputItemCard: true },
});
const toggle = '[aria-label="启用创作任务卡"]';
const expand = '.task-card-settings .ui-collapsible-trigger';
const progress = 'input[aria-label="进行中提示"]';
const path = 'input[aria-label="结果路径"]';
const title = 'input[aria-label="卡片标题"]';

function open(data: Record<string, unknown>) {
  const graph = readDraftGraph(JSON.stringify({
    nodes: [{ id: 'create', type: 'CONNECTOR', data }], edges: [],
  }));
  const canvas = createDraftCanvas(graph, type => type);
  const nodes = reactive(canvas.nodes);
  const wrapper = mount(ConnectorNodeCard, {
    props: { modelValue: nodes[0].data, nodeId: 'create' }, global: globalOptions(),
  });
  return { wrapper, save: () => JSON.parse(JSON.stringify(canvas.serialize(nodes, [], {}))).nodes[0].data };
}

describe('workflow creation task cards', () => {
  it('round-trips the digital human connector without changing its configured outputs or narration', async () => {
    const original: Record<string, unknown> = digitalHuman.nodes.find(node => node.id === 'render')!.data;
    const { wrapper, save } = open(original);
    await flushPromises();
    expect(wrapper.text()).toContain('请切换到支持人物首帧和外部音轨的视频模型');
    await wrapper.get(expand).trigger('click');
    await wrapper.get(title).setValue('数字人口播');
    expect(save()).toEqual({ ...original, taskCard: { ...original.taskCard as object, title: '数字人口播' } });
    wrapper.unmount();
  });

  it('explains the AI model duration and speech prompt without changing the graph', async () => {
    const original = digitalHuman.nodes.find(node => node.id === 'aiShoot')!.data;
    const { wrapper, save } = open(original);
    await flushPromises();
    expect(wrapper.text()).toContain('单段 4–12 秒');
    expect(wrapper.text()).toContain('语气、重音和停顿');
    expect(save()).toEqual(original);
    wrapper.unmount();
  });

  it.each([
    ['media.image', 'generate', {}, '正在生成图片'],
    ['media.video', 'generate', { narration: {} }, '正在生成视频'],
    ['media.video', 'generate', { nativeSpeech: { text: '示例' } }, '正在生成数字人视频'],
    ['media.video', 'generate', { narration: { text: '示例' } }, '正在生成数字人视频'],
    ['media.compose', 'compose', {}, '正在合成视频'],
  ] as const)('enables %s by default without persisting overrides (%s, %j)', async (connectorId, actionId, parameters, hint) => {
    const { wrapper, save } = open({ provider: 'plugin', connectorId, actionId, inputs: { parameters } });
    await flushPromises();
    expect(wrapper.get(toggle).attributes('aria-checked')).toBe('true');
    await wrapper.get(expand).trigger('click');
    expect(wrapper.get(progress).attributes('placeholder')).toBe(hint);
    expect(save()).not.toHaveProperty('taskCard');
    expect(save()).not.toHaveProperty('connectorMode');
    wrapper.unmount();
  });

  it('edits a partial MCP config, saves typed paths, and retains settings through disable and reload', async () => {
    const inputs = { prompt: '{{#start.query#}}', parameters: { resolution: '720P' } };
    const imported = { title: '原始标题', extension: { group: 'demo' } };
    const { wrapper, save } = open({
      provider: 'plugin', connectorId: 'media.video', actionId: 'generate', inputs, taskCard: imported,
    });
    await flushPromises();
    await wrapper.get(expand).trigger('click');
    expect((wrapper.get(title).element as HTMLInputElement).value).toBe(imported.title);
    await wrapper.get('.task-card-settings select').setValue('digital-human');
    await wrapper.get(title).setValue('商品讲解');
    await wrapper.get(progress).setValue('正在合成口播');
    await wrapper.get(path).setValue('result.data.files');
    const checks = wrapper.findAll('.task-card-settings input[type=checkbox]');
    await checks[0].setValue(false);
    await checks[1].setValue(false);
    expect(wrapper.find(progress).exists()).toBe(false);
    expect(wrapper.find(path).exists()).toBe(false);
    expect(wrapper.text()).toContain('仅在任务失败时显示卡片');
    await wrapper.get(toggle).trigger('click');
    const saved = save();
    expect(saved.taskCard).toEqual({
      enabled: false, type: 'digital-human', title: '商品讲解', runningText: '正在合成口播',
      resultSelector: ['result', 'data', 'files'], showOnStart: false, showOnSuccess: false, extension: imported.extension,
    });
    expect(saved.inputs).toEqual(inputs);
    wrapper.unmount();
    const reloaded = open(saved);
    await flushPromises();
    expect(reloaded.wrapper.get(toggle).attributes('aria-checked')).toBe('false');
    await reloaded.wrapper.get(toggle).trigger('click');
    await reloaded.wrapper.get(expand).trigger('click');
    await reloaded.wrapper.findAll('.task-card-settings input[type=checkbox]')[1].setValue(true);
    expect((reloaded.wrapper.get(path).element as HTMLInputElement).value).toBe('result.data.files');
    await reloaded.wrapper.get(path).setValue('');
    expect(reloaded.save().taskCard).not.toHaveProperty('resultSelector');
    reloaded.wrapper.unmount();
  });

  it('allows legacy video nodes to opt out while leaving unrelated plugin nodes unchanged', async () => {
    const modelValue = reactive({ prompt: 'cat', output: [] });
    const legacy = mount(VideoGenerationNodeCard, { props: { modelValue }, global: globalOptions() });
    await legacy.get(toggle).trigger('click');
    expect(modelValue).toMatchObject({ prompt: 'cat', taskCard: { enabled: false } });
    legacy.unmount();
    const { wrapper, save } = open({ provider: 'plugin', connectorId: 'mail', actionId: 'send' });
    await flushPromises();
    expect(wrapper.findComponent(TaskCardSettings).exists()).toBe(false);
    expect(save()).not.toHaveProperty('taskCard');
    wrapper.unmount();
  });
});
