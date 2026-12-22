import { mount, shallowMount, flushPromises } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { describe, expect, it, vi } from 'vitest';
import { nextTick, reactive } from 'vue';
import { useWorkflowStore } from '../stores/workflow';
import { fieldIssue, inputReferences, invocationIssues, type StartInputs } from './utils/invocation';
import { workflowDebugInputs, parseDebugValue } from '../components/workflow-debug-inputs';
import { validateWorkflowGraph } from './utils/graph_validator';
import { ShadcnSelect } from '../../ui/components/ShadcnSelect';
import InvocationSettings from './InvocationSettings.vue';
import ModelSource from './ModelSource.vue';
import VideoDuration from './VideoDuration.vue';
import FlowDesigner from './FlowDesigner.vue';
import { VueFlow } from '@vue-flow/core';
import AppDesignDrawer from '../../agent-studio/components/AppDesignDrawer.vue';

vi.mock('../../client/vue', () => ({ useAgentStartClient: () => ({ connectors: { list: async () => [] } }) }));
const model = { id: 'v1', name: 'videoModel', label: '视频模型', type: 'string', modelType: 'VIDEO',
  ui: { exposed: true, control: 'model', order: 1 }, defaultValue: 'hd' };
const duration = { id: 'v2', name: 'duration', label: '时长', type: 'number', min: 5, max: 10, defaultValue: 8,
  ui: { exposed: true, control: 'select', order: 2 }, options: [{ label: '5 秒', value: 5 }, { label: '8 秒', value: 8 }] };
const invocation = { version: 1, modelPolicies: { v1: [{ key: 'hd', label: '高清', ref: { modelId: 'internal' } }] } };
const sample = () => structuredClone({ nodes: [
  { id: 'custom', type: 'START', data: { variables: [model, duration], invocation, title: '保留' } },
  { id: 'consumer', type: 'VIDEO_GENERATION', data: { modelSelector: ['custom', 'videoModel'], prompt: '{{#custom.duration#}}' } },
  { id: 'end', type: 'END', data: { output: [{ variableSelector: ['custom', 'duration'] }] } },
], edges: [{ id: 'e1', source: 'custom', target: 'consumer' }, { id: 'e2', source: 'consumer', target: 'end' }] }) as any;

const modalStub = { template: '<div v-if="open"><slot/><button class="save" @click="$emit(\'ok\')">应用</button></div>', props: ['open'] };
const stubs = { AsModal: modalStub, WorkflowModelPicker: true };

describe('invocation field editor', () => {
  it('opens an existing START variable without publishing any others and edits real numeric options', async () => {
    const wrapper = mount(InvocationSettings, { global: { stubs } });
    const graph = { nodes: [{ type: 'START', id: 'start', data: { variables: [
      { type: 'number', name: 'duration', custom: 'preserved' }, { type: 'string', name: 'private' },
    ] } }] };
    wrapper.vm.show(graph);
    await nextTick();
    await wrapper.get('[aria-label="开放给用户"]').trigger('click');
    await wrapper.findComponent(ShadcnSelect).vm.$emit('update:modelValue', 'select');
    await nextTick();
    await wrapper.findAll('button').find(b => b.text() === '添加选项')!.trigger('click');
    await wrapper.get('input[aria-label="选项名称 1"]').setValue('8 秒');
    await wrapper.get('input[aria-label="选项值 1"]').setValue('8');
    await wrapper.findAll('.inv-edit select').at(-1)!.setValue('8');
    await wrapper.get('.save').trigger('click');
    expect(wrapper.emitted('apply')?.[0]?.[0]).toMatchObject({ invocation: { version: 1 },
      variables: [{ type: 'number', name: 'duration', custom: 'preserved', defaultValue: 8,
        options: [{ label: '8 秒', value: 8 }], ui: { exposed: true, control: 'select' } }, { type: 'string', name: 'private' }] });
    expect(graph.nodes[0].data.variables[0]).not.toHaveProperty('ui');
    wrapper.unmount();
  });

  it('saves a clean model reference and enforces a default for an optional model', async () => {
    const wrapper = mount(InvocationSettings, { global: { stubs } });
    wrapper.vm.show(sample());
    await nextTick();
    wrapper.findComponent({ name: 'WorkflowModelPicker' }).vm.$emit('update:modelValue',
      { modelName: 'video', providerName: 'p', completionParams: { hidden: 42 } });
    await wrapper.get('[aria-label="模型选项键 1"]').setValue('new');
    await nextTick();
    expect((wrapper.findAll('.inv-edit select').at(-1)!.element as HTMLSelectElement).value).toBe('new');
    await wrapper.get('.save').trigger('click');
    const value = wrapper.emitted('apply')![0][0] as StartInputs;
    expect(value.invocation!.modelPolicies!.v1[0].ref).toEqual({ providerName: 'p', modelName: 'video' });
    expect(value.variables![0].defaultValue).toBe('new');
    expect(fieldIssue(value, Object.assign(value.variables![0], { defaultValue: undefined }))).toContain('默认项');
    wrapper.unmount();
  });

  it('renames selectors and exact template tokens and keeps freeform code for review', () => {
    const graph = sample();
    graph.nodes.push({ id: 'script', type: 'CODE', data: { code: 'custom.duration + 1' } });
    const result = inputReferences(graph, new Map([['videoModel','choice'], ['duration','seconds']]));
    expect(result[0].data).toEqual({ modelSelector: ['custom', 'choice'], prompt: '{{#custom.seconds#}}' });
    expect(result[1].data.output[0].variableSelector).toEqual(['custom', 'seconds']);
    expect(result[2]).toMatchObject({ manual: true, data: { code: 'custom.duration + 1' } });
    expect(graph.nodes[1].data.modelSelector).toEqual(['custom', 'videoModel']);
  });

  it('persists changes on the actual canvas and deletes stale model bindings on reset', async () => {
    const wrapper = shallowMount(FlowDesigner, { props: { appId: 'a', flowId: 'invocation-edit' },
      global: { plugins: [createPinia()], stubs: { VueFlow: false, InvocationSettings: false, Input: false, ...stubs } } });
    const graph = sample();
    graph.nodes[0].data.output = [{ name: 'videoModel', label: 'old label', extra: 'keep' }];
    graph.nodes.forEach((node: any) => node.position = { x: 0, y: 0 });
    wrapper.vm.reloadGraph(graph);
    await flushPromises();
    wrapper.vm.openInvocation('edit', 0);
    await nextTick();
    await wrapper.get('input[aria-label="变量名"]').setValue('chosenVideo');
    await wrapper.get('.save').trigger('click');
    await flushPromises();
    const changed = wrapper.vm.getFlowInfo() as any;
    expect(changed.nodes[0].data.variables[0].name).toBe('chosenVideo');
    expect(changed.nodes[0].data.title).toBe('保留');
    expect(changed.nodes[0].data.output[0]).toEqual({ name: 'chosenVideo', label: 'old label', extra: 'keep' });
    expect(changed.nodes[1].data.modelSelector).toEqual(['custom', 'chosenVideo']);
    expect(wrapper.findComponent(VueFlow).exists()).toBe(true);
    wrapper.vm.patchNodeData('consumer', { model: { modelId: 'fixed' } }, true);
    await flushPromises();
    expect((wrapper.vm.getFlowInfo() as any).nodes[1].data).not.toHaveProperty('modelSelector');
    wrapper.unmount();
  });

  it.each(['LLM', 'IMAGE', 'VIDEO'] as const)('filters eligible %s fields and clears both old sources when switching modes', async type => {
    const pinia = createPinia();
    const graph = sample();
    graph.nodes[0].data.variables[0].modelType = type;
    const form = reactive<any>({ model: { modelId: 'fixed' }, apiKeySelector: { variableSelector: ['sys', 'key'] },
      modelId: 'fixed', inputs: { model: { modelName: 'fixed' }, prompt: 'keep' } });
    useWorkflowStore(pinia).setGraph(graph);
    const wrapper = mount(ModelSource, { props: { modelValue: form, type, connector: true }, global: { plugins: [pinia] } });
    expect(wrapper.findAll('option').map(item => item.attributes('value'))).toEqual(['', 'videoModel']);
    await wrapper.get('select').setValue('videoModel');
    expect(form).toEqual({ modelSelector: ['custom', 'videoModel'], inputs: { prompt: 'keep' } });
    await wrapper.get('select').setValue('');
    expect(form).not.toHaveProperty('modelSelector');
    wrapper.unmount();
  });

  it('maps a numeric START input to video parameters while preserving other plugin settings', async () => {
    const pinia = createPinia();
    useWorkflowStore(pinia).setGraph(sample());
    const wrapper = mount(VideoDuration, { props: { modelValue: { parameters: { size: '720p' }, prompt: 'cat' } },
      global: { plugins: [pinia] } });
    await wrapper.get('select').setValue('{{#custom.duration#}}');
    expect(wrapper.emitted('update:modelValue')![0][0]).toEqual({ parameters: { size: '720p', duration: '{{#custom.duration#}}' }, prompt: 'cat' });
    wrapper.unmount();
  });

  it('blocks incompatible, unused or conflicting model references and validates debug values', () => {
    const graph = sample();
    expect(validateWorkflowGraph(graph)).toEqual([]);
    graph.nodes[1].data.model = { modelId: 'fixed' };
    expect(invocationIssues(graph)[0].code).toBe('conflicting_model');
    graph.nodes[1].type = 'LLM';
    expect(invocationIssues(graph).map(i => i.code)).toEqual(['invalid_model_selector', 'invalid_invocation_field']);
    const inputs = workflowDebugInputs(graph);
    expect(inputs[1].options).toEqual([{ label: '高清', value: 'hd' }]);
    expect(JSON.stringify(inputs)).not.toContain('internal');
    expect(parseDebugValue(inputs[2], 8)).toBe(8);
    expect(() => parseDebugValue(inputs[2], 7)).toThrow(/候选项/);
    expect(() => parseDebugValue(inputs[1], 'unknown')).toThrow(/候选项/);
  });
});

describe('independent Agent settings', () => {
  it('only permits one public language model, without requiring a workflow consumer', async () => {
    const wrapper = mount(InvocationSettings, { props: { agent: true }, global: { stubs } });
    wrapper.vm.show({ invocation, variables: [{ ...model, modelType: 'LLM' }, { ...model, name: 'second', id: 'v2', modelType: 'LLM' }] });
    await nextTick();
    await wrapper.get('.save').trigger('click');
    expect(wrapper.get('[role=alert]').text()).toContain('一个语言模型');
    expect(wrapper.emitted('apply')).toBeUndefined();
    wrapper.vm.show({ invocation, variables: [{ ...model, modelType: 'LLM' }] });
    await nextTick();
    await wrapper.get('.save').trigger('click');
    expect(wrapper.emitted('apply')?.[0]?.[0]).toMatchObject({ invocation, variables: [{ modelType: 'LLM' }] });
    wrapper.unmount();
  });
  it('loads userInputFormJson, keeps private fields, updates prompt references, and saves the full form', async () => {
    const config = { invocation, variables: [{ ...model, modelType: 'LLM' }, duration, { name: 'internal', type: 'string' }] };
    const wrapper = shallowMount(AppDesignDrawer, {
      props: { open: true, app: { id: 'a', name: '助手', mode: 'agent', userInputFormJson: JSON.stringify(config),
        instructions: '生成 {{duration}} 秒视频' } as any, chatConfig: { src: '/chat/' } },
      global: { renderStubDefaultSlot: true, stubs: { AsDrawer: { template: '<section><slot name="extra" /><slot /></section>' },
        Button: { template: '<button><slot /></button>' } } },
    });
    expect(wrapper.text()).toContain('用户选择');
    expect(wrapper.findComponent({ name: 'ChatIframePanel' }).props('variables').map((v: any) => v.name)).toEqual(['internal']);
    wrapper.findComponent(InvocationSettings).vm.$emit('apply', { ...config, variables: [
      config.variables[0], { ...duration, name: 'seconds' }, config.variables[2],
    ] }, new Map([['duration','seconds']]));
    await nextTick();
    await wrapper.findAll('button').find(b => b.text() === '保存')!.trigger('click');
    const saved = wrapper.emitted('save')![0][0] as any;
    expect(saved.userInputForm.invocation).toEqual(invocation);
    expect(saved.userInputForm.variables[1]).toEqual({ ...duration, name: 'seconds' });
    expect(saved.instructions).toBe('生成 {{seconds}} 秒视频');
    wrapper.unmount();
  });
});
