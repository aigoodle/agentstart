import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import ConnectorNodeCard from './ConnectorNodeCard.vue';
import OutputItemCard from '../OutputItemCard.vue';
import JsonSchemaForm from '../../../ui/components/JsonSchemaForm.vue';
import ModelPickerPopover from '../../../model-provider-hub/components/ModelPickerPopover.vue';

const definition = { key: { provider: 'plugin', connectorId: 'media.image' }, name: '图片生成', actions: [{
  id: 'generate', name: '生成图片', inputSchema: JSON.stringify({ type: 'object', properties: { model: { type: 'object', title: '图片模型（可选）' }, prompt: { type: 'string', title: '提示词' } } }),
  metadata: { uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'IMAGE' }, prompt: { widget: 'prompt' } } } },
  outputSchema: JSON.stringify({ type: 'object', properties: { imageUrl: { type: 'string', title: '图片地址' }, images: {
    type: 'array', title: '全部图片', items: { type: 'object', properties: { url: { type: 'string', title: '图片地址' } } },
  } } }),
}] };
describe('connector configuration outputs', () => {
  it('renders plugin inputs and reuses the LLM output-variable component with the declared output schema', async () => {
    const wrapper = mount(ConnectorNodeCard, { props: { nodeId: 'image', modelValue: {
      provider: 'plugin', connectorId: 'media.image', actionId: 'generate', connectorMode: 'CONNECTOR_ACTION', inputs: {},
    } }, global: {
      plugins: [createPinia()], provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [definition], listInstallations: async () => [], listConnections: async () => [],
      } } }, stubs: { ModelPickerPopover: true, PromptEditor: true },
    } });
    await flushPromises();
    const outputs = wrapper.get('.wf-output-field');
    expect(wrapper.text()).not.toContain('尚未安装');
    expect(outputs.text()).toContain('输出变量');
    expect(wrapper.text()).not.toContain('固定输出');
    expect(wrapper.findComponent(OutputItemCard).props()).toMatchObject({ readonly: true, showTitle: false, forceStructured: true });
    expect(wrapper.findComponent(JsonSchemaForm).props('schema')).toBe(definition.actions[0].inputSchema);
    expect(wrapper.findComponent(ModelPickerPopover).props('modelType')).toBe('IMAGE');
    expect(wrapper.text()).toContain('图片模型（可选）');
    expect(outputs.text()).toContain('imageUrl');
    expect(outputs.text()).toContain('全部图片');
    expect(outputs.findAll('.wf-out-type-pill').map(row => row.text())).toContain('array');
    expect(outputs.text()).toContain('metadata');
    expect(outputs.text()).not.toContain('messageId');
    expect(outputs.find('[title="编辑"]').exists()).toBe(false);
    expect(wrapper.findAll('.cnc-field label')).toHaveLength(0);
    wrapper.unmount();
  });
  it('clears a previous plugin installation binding when selecting a different plugin', async () => {
    const form = reactive({ provider: 'plugin', connectorId: 'media.image', actionId: 'generate',
      installationId: 'old-install', connectionId: 'old-connection', connectionSource: 'SELECTED',
      connectorMode: 'CONNECTOR_ACTION', inputs: { prompt: 'previous-plugin-input' },
    });
    const other = { ...definition, key: { provider: 'plugin', connectorId: 'other.plugin' } };
    const wrapper = mount(ConnectorNodeCard, { props: { nodeId: 'node', modelValue: form }, global: {
      plugins: [createPinia()], provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [definition, other], listInstallations: async () => [], listConnections: async () => [],
      } } }, stubs: { ModelPickerPopover: true, PromptEditor: true },
    } });
    await flushPromises();
    expect(form.installationId).toBeNull();
    form.connectorId = 'other.plugin';
    await flushPromises();
    expect(form.installationId).toBeNull();
    expect(form.connectionId).toBe('');
    expect(form.connectionSource).toBe('DEFAULT');
    expect(form.inputs).toEqual({});
    wrapper.unmount();
  });

});
