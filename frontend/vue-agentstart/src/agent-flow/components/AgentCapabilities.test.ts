import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../client/vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import McpServerChooser from './McpServerChooser.vue';
import AgentCapabilities from './AgentCapabilities.vue';

describe('shared Agent capabilities', () => {
  it('keeps MCP tool enable states and removes tools when their server is removed', async () => {
    const list = vi.fn().mockResolvedValue([
      { name: 'mcp-search', mcpServerId: 'server-a' }, { name: 'foreign', mcpServerId: 'server-b' },
    ]);
    const form = reactive<any>({ tools: [{ name: 'regular', enabled: true }, { name: 'mcp-search', mcpServerId: 'server-a', enabled: false, presetParameters: { locale: 'zh-CN' } }] });
    const wrapper = mount(AgentCapabilities, {
      props: { modelValue: form },
      global: {
        provide: { [AgentStartClientKey as symbol]: { tools: { list } } },
        stubs: { ToolItemCard: true, SkillSelect: true, AgentKnowledgeConfig: true, McpServerChooser: true },
      },
    });
    wrapper.getComponent(McpServerChooser).vm.$emit('submit', [{ id: 'server-a', name: '业务 MCP', transport: 'HTTP', enabled: true }]);
    await flushPromises();
    expect(form.tools).toEqual([{ name: 'regular', enabled: true }, { name: 'mcp-search', mcpServerId: 'server-a', enabled: false, presetParameters: { locale: 'zh-CN' } }]);
    expect(form.agentParameters.mcpServers[0].id).toBe('server-a');
    wrapper.getComponent(CatalogSelection).vm.$emit('remove', 'server-a');
    await flushPromises();
    expect(form.tools).toEqual([{ name: 'regular', enabled: true }]);
    expect(form.agentParameters.mcpServers).toEqual([]);
    wrapper.unmount();
  });
});
