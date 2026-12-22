import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it } from 'vitest';
import { AgentStartClientKey } from '../../../client/vue';
import AgentNodeCard from './AgentNodeCard.vue';
import AgentResourceVariable from '../../components/AgentResourceVariable.vue';

describe('AgentNodeCard capability headers', () => {
  it('exposes the default AgentScope strategy and both next-node actions', async () => {
    const form = reactive({ runtimeType: 'AGENTSCOPE', tools: [], userPrompt: { text: 'Question' } });
    const wrapper = mount(AgentNodeCard, {
      props: { modelValue: form, nodeId: 'review' },
      global: {
        provide: { [AgentStartClientKey as symbol]: { agents: { listRuntimes: async () => [{ type: 'AGENTSCOPE' }] } } },
        stubs: { AgentCapabilities: true, AgentKnowledgeConfig: true, PromptEditor: true, WorkflowModelPicker: true, OutputItemCard: true },
      },
    });
    await flushPromises();
    expect(wrapper.text()).toContain('Agent 策略');
    for (const button of wrapper.findAll('.next button')) await button.trigger('click');
    expect(wrapper.emitted('appendAgent')).toEqual([
      [{ source: 'review', mode: 'PUBLISHED' }], [{ source: 'review', mode: 'AUTO' }],
    ]);
    wrapper.unmount();
  });
  it('renders title, selected count and choose button in one shared header for peer capabilities', async () => {
    const form = reactive({
      runtimeType: 'NATIVE', skillIds: [], tools: [], agentParameters: { mcpServers: [] },
      systemPrompt: { text: '' }, userPrompt: { text: '' }, memory: { windows: 6 },
    });
    const wrapper = mount(AgentNodeCard, {
      props: { modelValue: form, nodeId: 'agent-node' },
      global: {
        provide: { [AgentStartClientKey as symbol]: {
          agents: { listRuntimes: async () => [{ type: 'NATIVE' }] },
          skills: { list: async () => [] }, knowledge: { listDatasets: async () => [] },
        } },
        stubs: { AgentResourceVariable: true, ToolChooser: true, McpServerChooser: true, PromptEditor: true, WorkflowModelPicker: true, OutputItemCard: true, MemoryWindow: true, CatalogChooser: true },
      },
    });
    await flushPromises();
    const headers = wrapper.findAll('.selection-header');
    expect(headers.map(header => header.get('.selection-title').text())).toEqual(['工具', 'Skill', 'MCP Server', '知识库']);
    for (const header of headers) {
      expect(header.text()).toContain('已选择 0 个');
      expect(header.findAll('button')).toHaveLength(1);
    }
    const variables = wrapper.findAllComponents(AgentResourceVariable);
    expect(variables.map(variable => variable.props('noun'))).toEqual(['Skill', '知识库']);
    expect(variables.every(variable => variable.props('nodeId') === 'agent-node')).toBe(true);
    variables[0].vm.$emit('update:modelValue', '{{#start.skills#}}');
    variables[1].vm.$emit('update:modelValue', '{{#start.datasets#}}');
    await flushPromises();
    expect(form).toMatchObject({ skillIdsVariable: '{{#start.skills#}}', datasetIdsVariable: '{{#start.datasets#}}' });
    expect(wrapper.text()).toContain('最多检索问题');
    wrapper.unmount();
  });
});
