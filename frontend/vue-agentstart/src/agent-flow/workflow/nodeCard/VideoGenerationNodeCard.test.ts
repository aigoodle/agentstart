import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { useWorkflowStore } from '../../stores/workflow';
import ModelPickerPopover from '../../../model-provider-hub/components/ModelPickerPopover.vue';
import { describe, expect, it } from 'vitest';
import VideoGenerationNodeCard from './VideoGenerationNodeCard.vue';
import ConnectorNodeCard from './ConnectorNodeCard.vue';
import PromptEditor from '../../components/PromptEditor.vue';
import OutputItemCard from '../OutputItemCard.vue';
import { AgentStartClientKey } from '../../../client/vue';
import { pluginWorkflowNodes } from '../utils/plugin_nodes';

const outputSchema = JSON.stringify({ type: 'object', properties: {
  taskId: { type: 'string', title: '任务编号' }, status: { type: 'string', title: '状态' },
  videoUrl: { type: 'string', title: '视频地址' }, usage: { type: 'object', title: '用量' },
} });
const definition = { key: { provider: 'plugin', connectorId: 'media.video' }, name: '视频生成', actions: [{
  id: 'generate', name: '生成视频', timeout: 'PT40S', outputSchema,
  inputSchema: JSON.stringify({ type: 'object', properties: {
    model: { type: 'object', title: '视频模型（可选）' }, prompt: { type: 'string', title: '提示词' },
    parameters: { type: 'object', title: '模型参数' },
  } }), metadata: { executionMode: 'ASYNC', workflowNode: { title: '视频生成', taskTimeoutSeconds: 3600 },
    uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'VIDEO', modelTypes: ['VIDEO'] },
      prompt: { widget: 'prompt' }, parameters: { widget: 'hidden' } } } },
}] };

describe('video node configuration', () => {
  it('binds START choices on the plugin form without persisting two model sources', async () => {
    const pinia = createPinia();
    const form = reactive<any>({ provider: 'plugin', connectorId: 'media.video', actionId: 'generate',
      connectorMode: 'CONNECTOR_ACTION', inputs: { model: { modelId: 'fixed' }, prompt: 'keep', parameters: { size: '720p' } } });
    useWorkflowStore(pinia).setGraph({ nodes: [{ type: 'START', id: 's', data: {
      invocation: { version: 1 }, variables: [
        { name: 'kind', type: 'string', modelType: 'VIDEO', ui: { exposed: true, control: 'model' } },
        { name: 'length', type: 'number', ui: { exposed: true, control: 'number' } },
      ],
    } }] });
    const wrapper = mount(ConnectorNodeCard, { props: { nodeId: 'video', modelValue: form }, global: {
      plugins: [pinia], provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [definition], listInstallations: async () => [], listConnections: async () => [],
      } } }, stubs: { ModelPickerPopover: true, PromptEditor: true },
    } });
    try {
      await flushPromises();
      expect(wrapper.findComponent(ModelPickerPopover).exists()).toBe(true);
      await wrapper.get('.model-source select').setValue('kind');
      await wrapper.get('.duration select').setValue('{{#s.length#}}');
      expect(wrapper.findComponent(ModelPickerPopover).exists()).toBe(false);
      expect(form.modelSelector).toEqual(['s', 'kind']);
      expect(form.inputs).toEqual({ prompt: 'keep', parameters: { size: '720p', duration: '{{#s.length#}}' } });
      await wrapper.get('.model-source select').setValue('');
      expect(wrapper.findComponent(ModelPickerPopover).exists()).toBe(true);
      expect(form).not.toHaveProperty('modelSelector');
    } finally { wrapper.unmount(); }
  });
  it('uses the shared prompt editor, hides raw parameters, and exposes the completed async output', async () => {
    const [node] = pluginWorkflowNodes([definition]);
    expect(node).toMatchObject({ type: 'CONNECTOR', async: true, data: { taskTimeoutSeconds: 3600, timeoutMillis: 40000 } });
    const wrapper = mount(ConnectorNodeCard, { attachTo: document.body, props: { nodeId: 'video', modelValue: node.data }, global: {
      plugins: [createPinia()], provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [definition], listInstallations: async () => [], listConnections: async () => [],
      } } }, stubs: { ModelPickerPopover: true },
    } });
    await flushPromises();
    expect(wrapper.findComponent(PromptEditor).exists()).toBe(true);
    expect(wrapper.findComponent(PromptEditor).props('triggerOnTyping')).toBe(false);
    const titleId = wrapper.get('.wf-pe').attributes('aria-labelledby');
    expect(document.getElementById(titleId!)?.textContent).toContain('提示词');
    expect(wrapper.find('[aria-label="模型参数"]').exists()).toBe(false);
    expect(wrapper.findAll('textarea')).toHaveLength(0);
    const output = wrapper.get('.wf-output-field');
    for (const name of ['taskId', 'status', 'videoUrl', 'usage']) expect(output.text()).toContain(name);
    expect(wrapper.findComponent(OutputItemCard).props()).toMatchObject({ readonly: true, forceStructured: true });
    wrapper.unmount();
  });

  it('keeps legacy video nodes editable without installation checks or a raw model parameter form', () => {
    const wrapper = mount(VideoGenerationNodeCard, { attachTo: document.body, props: { nodeId: 'legacy', modelValue: { prompt: 'cat', output: [] } },
      global: { plugins: [createPinia()], stubs: { WorkflowModelPicker: true } },
    });
    expect(wrapper.findComponent(PromptEditor).props('triggerOnTyping')).toBe(false);
    const titleId = wrapper.get('.wf-pe').attributes('aria-labelledby');
    expect(document.getElementById(titleId!)?.textContent).toContain('提示词');
    expect(wrapper.find('textarea').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('安装');
    const output = wrapper.get('.wf-output-field');
    for (const name of ['success', 'taskId', 'status', 'videoUrl', 'usage']) expect(output.text()).toContain(name);
    wrapper.unmount();
  });
});
